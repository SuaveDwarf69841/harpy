package app.harpy.feature.gigs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.harpy.data.GigMusician
import app.harpy.data.HarpyData
import app.harpy.data.Musician
import app.harpy.data.MusicianGear
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.platform.dial
import app.harpy.platform.email
import app.harpy.platform.textMessage
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.FirstFew
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.OtherField
import app.harpy.ui.Panel
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.TickRow
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import kotlinx.serialization.Serializable

/** Who is at a gig, by name. */
private fun HarpyData.playersWithNames(gigId: Long): List<Pair<GigMusician, Musician>> =
    playersAt(gigId).mapNotNull { player -> musician(player.musicianId)?.let { player to it } }.sortedBy { it.second.name.lowercase() }

/** "3 confirmed, 1 requested". */
fun HarpyData.playersSummary(gigId: Long): String {
    val players = playersAt(gigId)
    val confirmed = players.count { it.booked }
    val requested = players.size - confirmed
    return listOfNotNull(if (confirmed > 0) "$confirmed confirmed" else null, if (requested > 0) "$requested requested" else null).joinToString(", ").ifEmpty { "Nobody yet" }
}

/** Everyone who plays at the harpist's gigs. */
@Composable
fun HarpyScope.MusiciansScreen() = Screen(
    "Musicians", ::back,
    floatingAction = { ExtendedFloatingActionButton(onClick = { go(Routes.editMusician()) }, icon = { Icon(Icons.Filled.Add, "Add musician") }, text = { Text("Add musician") }) },
) { padding ->
    ScrollBody(padding) {
        if (data.musicians.isEmpty()) EmptyState("No musicians yet", "Add the people who play at your gigs, with what they play, the sound gear they bring and what they need from you.")
        data.musicians.forEach { ListRow(it.name, detail = it.instruments, onClick = { go(Routes.musician(it.id)) }) }
        Spacer(Modifier.height(64.dp))
    }
}

@Composable
private fun MusicianContact(musician: Musician) {
    val context = LocalContext.current
    val ways = buildList {
        if (musician.phone.isNotBlank()) {
            add(QuickAction("Call", Icons.Outlined.Call) { context.dial(musician.phone) })
            add(QuickAction("Text", Icons.AutoMirrored.Outlined.Message) { context.textMessage(musician.phone) })
        }
        if (musician.email.isNotBlank()) add(QuickAction("Email", Icons.Outlined.Email) { context.email(musician.email) })
    }
    if (ways.isNotEmpty()) QuickActions(ways)
}

/** One musician: how to reach them, their sound gear, and the gigs they play at. */
@Composable
fun HarpyScope.MusicianScreen(id: Long) {
    val musician = data.musician(id) ?: return
    Screen(musician.name, ::back, actions = { IconButton(onClick = { go(Routes.editMusician(id)) }) { Icon(Icons.Outlined.Edit, "Edit musician") } }) { padding ->
        ScrollBody(padding) {
            if (musician.instruments.isNotBlank() || musician.notes.isNotBlank()) Panel {
                LabelledText("Plays", musician.instruments)
                LabelledText("Notes", musician.notes)
            }
            SectionTitle("Contact details")
            if (musician.phone.isBlank() && musician.email.isBlank()) {
                Text("No phone number or email yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { go(Routes.editMusician(id)) }) { Text("Add contact details") }
            } else {
                MusicianContact(musician)
                Panel {
                    LabelledText("Phone", musician.phone)
                    LabelledText("Email", musician.email)
                }
            }
            val gear = data.gearOf(id)
            SectionTitle("Sound gear")
            if (gear.isEmpty()) Text("Nothing listed yet. Add what they bring and what they need from you with the pencil above.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Panel {
                LabelledText("They need from you", gear.filter { !it.brings }.asGearText().ifEmpty { "Nothing" })
                LabelledText("They bring", gear.filter { it.brings }.asGearText().ifEmpty { "Nothing" })
            }
            val gigs = data.gigMusicians.filter { it.musicianId == id }.mapNotNull { player -> data.gig(player.gigId)?.let { gig -> data.booking(gig.bookingId)?.let { Triple(player, gig, it) } } }.sortedByDescending { it.third.date }
            if (gigs.isNotEmpty()) {
                SectionTitle("Gigs")
                FirstFew(gigs, "Show all ${gigs.size} gigs") { (player, gig, booking) ->
                    ListRow(data.titleOf(booking), detail = if (player.booked) "" else "Requested, not confirmed yet", trailing = booking.date.asRelativeDate(today), onClick = { go(Routes.gig(gig.id)) })
                }
            }
        }
    }
}

/** A musician as they are filled in, with their gear. */
@Serializable
private data class MusicianForm(val musician: Musician, val gear: List<MusicianGear>)

/** [gigId] is a gig to put a new musician on. */
@Composable
fun HarpyScope.EditMusicianScreen(id: Long, gigId: Long?) {
    if (id != 0L && data.musician(id) == null) return
    val original by rememberDraft { MusicianForm(data.musician(id) ?: Musician(), data.gearOf(id)) }
    var form by rememberDraft { original }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val musician = form.musician
    fun edit(change: Musician) { form = form.copy(musician = change) }

    fun save() {
        tried = true
        if (musician.name.isBlank() || saving) return
        saving = true
        val edited = catchUp(original.musician, musician, data.musician(id)).let { it.copy(name = it.name.trim(), instruments = it.instruments.trim(), phone = it.phone.trim(), email = it.email.trim(), notes = it.notes.trim()) }
        // A list has no parts to catch up on, so the gear is left alone unless it was changed here.
        val gear = if (form.gear == original.gear) data.gearOf(id) else form.gear
        write(then = { saved: Long -> if (id != 0L || gigId != null) back() else replaceWith(Routes.musician(saved)) }) {
            gigs().save(edited, gear).also { if (id == 0L && gigId != null) gigs().savePlayers(listOf(GigMusician(gigId, it))) }
        }
    }

    Screen(if (id == 0L) "Add musician" else "Edit musician", rememberDiscardGuard(form != original, ::back), bottomBar = { SaveBar { save() } }) { padding ->
        ScrollBody(padding) {
            Field("Name", musician.name, { edit(musician.copy(name = it)) }, capitals = KeyboardCapitalization.Words, error = if (tried && musician.name.isBlank()) "Add their name." else "")
            Field("What they play", musician.instruments, { edit(musician.copy(instruments = it)) }, help = "Such as fiddle and vocals")
            SectionTitle("Contact details")
            Field("Phone", musician.phone, { edit(musician.copy(phone = it)) }, keyboard = KeyboardType.Phone)
            Field("Email", musician.email, { edit(musician.copy(email = it)) }, keyboard = KeyboardType.Email)
            GearSection("Sound gear they need from you", "Harpy checks this against your list for each gig they play at.", form.gear, brings = false) { form = form.copy(gear = it) }
            GearSection("Sound gear they bring", "", form.gear, brings = true) { form = form.copy(gear = it) }
            SectionTitle("Notes")
            Field("Notes", musician.notes, { edit(musician.copy(notes = it)) }, lines = 3)
            if (id != 0L) TextButton(onClick = { deleting = true }) { Text("Delete musician", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (deleting) ConfirmDialog(
        "Delete ${original.musician.name}?", "They also come off every gig they were on. $DELETED_NOTE", "Delete", onDismiss = { deleting = false },
        onConfirm = { deleting = false; data.musician(id)?.let { delete("Musician, ${it.name}", then = ::backTwice) { gigs().delete(it) } } },
    )
}

@Composable
private fun HarpyScope.GearSection(title: String, help: String, gear: List<MusicianGear>, brings: Boolean, onChange: (List<MusicianGear>) -> Unit) {
    var adding by rememberSaveable(brings) { mutableStateOf(false) }
    SectionTitle(title)
    if (help.isNotEmpty()) Text(help, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    gear.forEachIndexed { i, item ->
        if (item.brings == brings) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(gearText(item.item, item.quantity), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            IconButton(onClick = { onChange(gear.filterIndexed { at, _ -> at != i }) }) { Icon(Icons.Filled.Close, "Remove ${item.item}") }
        }
    }
    TextButton(onClick = { adding = true }) { Text(if (brings) "Add something they bring" else "Add something they need") }
    if (adding) GearDialog("Add sound gear", "", 1, onClose = { adding = false }) { item, quantity ->
        val same = gear.indexOfFirst { it.brings == brings && it.item.sameGear(item) }
        onChange(if (same < 0) gear + MusicianGear(item = item, quantity = quantity, brings = brings) else gear.mapIndexed { i, its -> if (i == same) its.copy(quantity = its.quantity + quantity) else its })
    }
}

private const val OTHER_GEAR = "Something else"

/** Chooses a piece of sound gear from a menu, or takes the harpist's own words for it, and how many. */
@Composable
internal fun HarpyScope.GearDialog(
    title: String, item: String, quantity: Int, onClose: () -> Unit, onDelete: (() -> Unit)? = null, more: @Composable () -> Unit = {}, onSave: (item: String, quantity: Int) -> Unit,
) {
    val menu = remember(data.musicianGear, data.gigGear) { SOUND_GEAR + data.ownGear() + OTHER_GEAR }
    var chosen by rememberSaveable { mutableStateOf(if (item.isEmpty()) "" else SOUND_GEAR.firstOrNull { it.sameGear(item) } ?: menu.firstOrNull { it == item } ?: OTHER_GEAR) }
    var typed by rememberSaveable { mutableStateOf(if (chosen == OTHER_GEAR) item else "") }
    var many by rememberSaveable { mutableStateOf(quantity) }
    val name = if (chosen == OTHER_GEAR) typed.trim() else chosen
    FormDialog(title, canSave = name.isNotEmpty(), save = if (item.isEmpty()) "Add" else "Save", onSave = { onSave(name, many); onClose() }, onClose = onClose, onDelete = onDelete) {
        ChoiceField("Sound gear", chosen, menu, { it.ifEmpty { "Choose from the list" } }, { chosen = it })
        if (chosen == OTHER_GEAR) Field("What is it", typed, { typed = it })
        IntField("How many", many, { many = it }, range = 1..99)
        more()
    }
}

/** Who plays at a gig, and whether they have said yes. */
@Composable
fun HarpyScope.GigMusiciansScreen(gigId: Long) {
    val gig = data.gig(gigId) ?: return
    val booking = data.booking(gig.bookingId) ?: return
    val players = data.playersWithNames(gigId)
    val others = data.musicians.filter { musician -> players.none { it.second.id == musician.id } }
    Screen(
        "Musicians", ::back,
        floatingAction = { ExtendedFloatingActionButton(onClick = { go(Routes.editMusician(gigId = gigId)) }, icon = { Icon(Icons.Filled.Add, "New musician") }, text = { Text("New musician") }) },
    ) { padding ->
        ScrollBody(padding) {
            Text("${data.titleOf(booking)}, ${booking.date.asShortDate(today)}", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (players.isEmpty()) EmptyState("Nobody is playing yet", if (others.isEmpty()) "Add the musicians you want at this gig. Harpy keeps their details for next time." else "Choose from your musicians below, or add someone new.")
            players.forEach { (player, musician) -> PlayerPanel(player, musician) }
            if (others.isNotEmpty()) {
                SectionTitle("Your other musicians")
                others.forEach { ListRow(it.name, detail = listOf(it.instruments, "Tap to add them to this gig").filter { text -> text.isNotBlank() }.joinToString("\n"), onClick = { write<Unit> { gigs().savePlayers(listOf(GigMusician(gigId, it.id))) } }) }
            }
            Spacer(Modifier.height(64.dp))
        }
    }
}

/** Whether a musician has only been asked, or has said yes. */
@Composable
private fun HarpyScope.Answer(player: GigMusician) =
    ChoiceChips(player.booked, listOf(false, true), { if (it) "Confirmed" else "Requested" }, { write<Unit> { gigs().savePlayers(listOf(player.copy(booked = it))) } })

/** Under "Book the musicians" on the to-do list: everyone who has been asked, what they said, and the way to their profiles. */
@Composable
internal fun HarpyScope.PlayersToBook(gigId: Long, modifier: Modifier = Modifier) {
    val players = data.playersWithNames(gigId)
    val others = data.musicians.filter { musician -> players.none { it.second.id == musician.id } }
    var choosing by rememberSaveable(gigId) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        players.forEach { (player, musician) ->
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Open their profile") { go(Routes.musician(musician.id)) }.heightIn(min = 48.dp).padding(vertical = 4.dp), verticalArrangement = Arrangement.Center) {
                Text(musician.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                if (musician.instruments.isNotBlank()) Text(musician.instruments, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Answer(player)
        }
        TextButton(onClick = { if (others.isEmpty()) go(Routes.editMusician(gigId = gigId)) else choosing = true }) { Text(if (players.isEmpty()) "Choose musicians" else "Add another musician") }
    }
    if (choosing) ChooseMusicians(gigId, others) { choosing = false }
}

/** Ticks the musicians to ask, out of the [others] who aren't on the gig yet. */
@Composable
private fun HarpyScope.ChooseMusicians(gigId: Long, others: List<Musician>, onClose: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    FormDialog(
        "Choose musicians", save = "Add", canSave = chosen.isNotEmpty(), onClose = onClose,
        onSave = { write<Unit> { gigs().savePlayers(chosen.map { GigMusician(gigId, it) }) }; onClose() },
    ) {
        Text("They start as requested. Change them to confirmed once they say yes.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        others.forEach { TickRow(it.name, it.instruments, it.id in chosen) { on -> chosen = if (on) chosen + it.id else chosen - it.id } }
        TextButton(onClick = { onClose(); go(Routes.editMusician(gigId = gigId)) }) { Text("New musician") }
    }
}

@Composable
private fun HarpyScope.PlayerPanel(player: GigMusician, musician: Musician) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(musician.name, style = MaterialTheme.typography.titleMedium)
            if (musician.instruments.isNotBlank()) Text(musician.instruments, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = { delete("Musician at a gig, ${musician.name}") { gigs().delete(player) } }) { Icon(Icons.Filled.Close, "Take ${musician.name} off this gig") }
    }
    Answer(player)
    LabelledText("Contact details", listOf(musician.phone, musician.email).filter { it.isNotBlank() }.joinToString("\n"))
    LabelledText("Needs from you", data.gearOf(musician.id).filter { !it.brings }.asGearText())
    LabelledText("Brings", data.gearOf(musician.id).filter { it.brings }.asGearText())
    if (player.demosSentOn != null) Text("Demos sent ${player.demosSentOn.asRelativeDate(today).let { if (it.startsWith("To") || it == "Yesterday") it.lowercase() else it }}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = { go(Routes.musician(musician.id)) }, Modifier.align(Alignment.End)) { Text("Their details") }
}
