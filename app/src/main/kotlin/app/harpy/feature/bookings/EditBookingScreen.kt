package app.harpy.feature.bookings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.domain.asShortDate
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.feature.clients.ClientBasics
import app.harpy.feature.clients.ClientPicker
import app.harpy.feature.phonecalendar.clashingWith
import app.harpy.feature.phonecalendar.phoneEvents
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.KmField
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.TimeField
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft

/** [id] 0 is a new booking, optionally with the day or client already chosen. */
@Composable
fun HarpyScope.EditBookingScreen(id: Long, date: Long?, clientId: Long?) {
    if (id != 0L && data.booking(id) == null) return
    val original by rememberDraft { BookingForm(data.booking(id) ?: newBooking(data.settings, date ?: today, clientId)) }
    var form by rememberDraft { original }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val problem = if (tried) form.problem() else ""
    fun edit(change: Booking.() -> Booking) { form = form.copy(booking = form.booking.change()) }

    fun save() {
        tried = true
        if (form.problem().isNotEmpty() || saving) return
        saving = true
        val finished = form
        write(then = { saved: Long -> if (id == 0L) replaceWith(Routes.booking(saved)) else back() }) { save(finished) }
    }

    Screen(
        if (id == 0L) "New booking" else "Edit booking", rememberDiscardGuard(form != original, ::back),
        bottomBar = {
            Column {
                if (problem.isNotEmpty()) Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer) {
                    Text(problem, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
                }
                SaveBar(if (id != 0L) "Save" else if (form.everyWeeks > 0) "Add ${form.times} bookings" else "Add booking") { save() }
            }
        },
    ) { padding ->
        val booking = form.booking
        // Number fields keep their own text, so filling them from elsewhere means starting them again.
        var refill by rememberSaveable { mutableIntStateOf(0) }
        val focus = LocalFocusManager.current
        ScrollBody(padding) {
            ChoiceChips(booking.type, BookingType.entries, { it.label }, { type ->
                edit { if (id == 0L) withType(type, data.settings) else copy(type = type) }
                refill++
            })
            ClientSection(form, tried) { form = it }
            Field(
                "Name for this booking (optional)", booking.title, { edit { copy(title = it) } },
                help = if (booking.title.isBlank()) "Leave empty to call it “${defaultTitle(form)}”" else "",
            )
            ChoiceField("Status", booking.status, BookingStatus.entries, { it.label }, { edit { copy(status = it) } })

            SectionTitle("When") {
                Text(booking.date.weekday(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DateField("Date", booking.date, { edit { copy(date = it) } })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("Start", booking.startMinute, { edit { withStart(it) } }, Modifier.weight(1f))
                TimeField("Finish", booking.endMinute, { edit { copy(endMinute = it) } }, Modifier.weight(1f))
            }
            if (id == 0L) Repeat(form) { form = it }

            SectionTitle("Where")
            Field("Venue", booking.venue, { edit { copy(venue = it) } }, capitals = KeyboardCapitalization.Words)
            PastVenues(booking) { past -> edit { atVenueOf(past) }; refill++; focus.clearFocus() }
            Field("Address", booking.address, { edit { copy(address = it) } }, lines = 2, capitals = KeyboardCapitalization.Words)
            Field("Getting the harp in", booking.accessNotes, { edit { copy(accessNotes = it) } }, lines = 2, help = "Stairs, lifts, parking, and shade if you play outside")

            SectionTitle("Travel and setup")
            key(refill) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IntField("Travel, one way", booking.travelMinutes, { edit { copy(travelMinutes = it) } }, Modifier.weight(1f), 0..1440, "min")
                    IntField("Setup", booking.setupMinutes, { edit { copy(setupMinutes = it) } }, Modifier.weight(1f), 0..1440, "min")
                }
                KmField("Return trip", booking.returnKmTenths, { edit { copy(returnKmTenths = it) } }, help = "Used for travel fees and your trip log")
            }
            Panel {
                DayPlan(booking)
                val clashes = remember(form, data.bookings) {
                    if (booking.isActive) form.bookings().flatMap { data.bookings.clashesWith(it) }.distinct() else emptyList()
                }
                val blocks = form.bookings().map { it.timeBlock() }
                val phoneEvents = phoneEvents(Math.floorDiv(blocks.first().leave, DAY.toLong()), Math.floorDiv(blocks.last().home, DAY.toLong()))
                ClashText(clashes, if (booking.isActive) blocks.flatMap { phoneEvents.clashingWith(it) }.distinct() else emptyList())
            }

            SectionTitle("On the day")
            // Lessons rarely need these, but anything already written stays visible.
            val lesson = booking.type == BookingType.LESSON
            if (!lesson || booking.runningOrder.isNotBlank()) {
                Field("Running order", booking.runningOrder, { edit { copy(runningOrder = it) } }, lines = 4, help = "Such as 3:30 pm processional")
            }
            if (!lesson || booking.dressCode.isNotBlank()) Field("Dress code", booking.dressCode, { edit { copy(dressCode = it) } })
            Field("Notes", booking.notes, { edit { copy(notes = it) } }, lines = 3)

            if (id != 0L) TextButton(onClick = { deleting = true }) { Text("Delete booking", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (deleting) {
        ConfirmDialog(
            "Delete this booking?",
            "Its packing list and set list go too. Quotes, invoices and logged trips are kept. If it was called off, you can mark it as cancelled instead.",
            "Delete",
            onConfirm = { deleting = false; write(then = { _: Unit -> backTwice() }) { bookings().delete(original.booking) } },
            onDismiss = { deleting = false },
        )
    }
}

private fun HarpyScope.defaultTitle(form: BookingForm): String =
    form.newClient?.name?.trim()?.ifBlank { null }?.let { "${form.booking.type.label}, $it" } ?: data.titleOf(form.booking.copy(title = ""))

@Composable
private fun HarpyScope.ClientSection(form: BookingForm, tried: Boolean, onChange: (BookingForm) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val chosen = data.client(form.booking.clientId)
    SectionTitle("Client") {
        if (form.newClient != null) TextButton(onClick = { picking = true }) { Text("Choose another") }
    }
    if (form.newClient != null) {
        ClientBasics(form.newClient, { onChange(form.copy(newClient = it)) }, nameError = if (tried && form.newClient.name.isBlank()) "Add a name so you can find them again." else "")
    } else {
        ListRow(chosen?.name ?: "Choose a client", detail = if (chosen == null) "Or add a new one" else "Tap to change", onClick = { picking = true })
    }
    if (picking) {
        ClientPicker(
            data.clients,
            onPick = { onChange(form.copy(booking = form.booking.copy(clientId = it?.id), newClient = null)); picking = false },
            onNew = { onChange(form.copy(booking = form.booking.copy(clientId = null), newClient = Client(name = it))); picking = false },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun HarpyScope.Repeat(form: BookingForm, onChange: (BookingForm) -> Unit) {
    ChoiceField(
        "Repeats", form.everyWeeks, listOf(0, 1, 2, 4),
        { when (it) { 0 -> "Doesn't repeat"; 1 -> "Every week"; else -> "Every $it weeks" } }, { onChange(form.copy(everyWeeks = it)) },
    )
    if (form.everyWeeks == 0) return
    IntField("How many bookings", form.times, { onChange(form.copy(times = it)) }, range = 2..52)
    Text(
        "The last one is on ${form.bookings().last().date.asShortDate(today)}. Each is its own booking, so you can move or cancel one without changing the rest.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Offers venues played before, so the address, travel and access notes don't need typing again. */
@Composable
private fun HarpyScope.PastVenues(booking: Booking, onUse: (Booking) -> Unit) {
    val past = remember(booking.venue, data.bookings) { data.bookings.filter { it.id != booking.id }.pastVenues(booking.venue) }
        .filter { it.venue.trim() != booking.venue || (booking.address.isBlank() && it.address.isNotBlank()) }
    if (past.isEmpty()) return
    Column {
        Text("Played here before? Tap to fill in the address and travel.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        past.forEach { venue -> SuggestionChip(onClick = { onUse(venue) }, label = { Text(venue.venue) }) }
    }
}
