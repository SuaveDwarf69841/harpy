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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.Gig
import app.harpy.data.GigGear
import app.harpy.data.HarpyData
import app.harpy.domain.asLongDate
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.platform.shareText
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle

/** The sound gear for a gig, checked against what its musicians need. */
@Composable
fun HarpyScope.SoundScreen(gigId: Long) {
    val gig = data.gig(gigId) ?: return
    val booking = data.booking(gig.bookingId) ?: return
    val context = LocalContext.current
    val list = data.gearFor(gigId)
    val missing = data.gearMissing(gigId)
    /** The gear whose form is open. 0 is something new. */
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    Screen(
        "Sound gear", ::back,
        actions = {
            if (list.isNotEmpty() || data.playersAt(gigId).isNotEmpty()) IconButton(onClick = { context.shareText(data.techSpecs(gig, booking), "Tech specs for ${data.titleOf(booking)}") }) { Icon(Icons.Outlined.Share, "Share tech specs") }
        },
        floatingAction = { ExtendedFloatingActionButton(onClick = { editing = 0 }, icon = { Icon(Icons.Filled.Add, "Add sound gear") }, text = { Text("Add sound gear") }) },
    ) { padding ->
        ScrollBody(padding) {
            Text("${data.titleOf(booking)}, ${booking.date.asShortDate(today)}", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (missing.isNotEmpty()) Panel {
                Text("The musicians still need", style = MaterialTheme.typography.titleSmall)
                missing.forEach { Text("${gearText(it.item, it.quantity)}, for ${it.whose.joinToString(" and ")}", style = MaterialTheme.typography.bodyLarge) }
                TextButton(onClick = { write<Unit> { gigs().saveGear(gigId, list.withNeeds(gigId, missing)) } }, Modifier.align(Alignment.End)) { Text("Add to my list") }
            }
            if (list.isEmpty()) EmptyState("Nothing on the list yet", "Add the sound gear you need to have there, and tick each thing off once you know where it's coming from.")
            else SectionTitle("What you need there")
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { list.forEach { GearRow(it) { editing = it.id } } }
            val brought = data.playersAt(gigId).mapNotNull { player -> data.musician(player.musicianId)?.let { it to data.gearOf(it.id).filter { gear -> gear.brings } } }.filter { it.second.isNotEmpty() }
            if (brought.isNotEmpty()) {
                SectionTitle("What the musicians bring")
                Panel { brought.forEach { (musician, gear) -> Text("${musician.name}: ${gear.joinToString(", ") { gearText(it.item, it.quantity) }}", style = MaterialTheme.typography.bodyLarge) } }
            }
            if (data.playersAt(gigId).isEmpty()) TextButton(onClick = { go(Routes.gigMusicians(gigId)) }) { Text("Add the musicians, to see what they need") }
            Spacer(Modifier.height(64.dp))
        }
    }
    editing?.let { id ->
        val stored = list.firstOrNull { it.id == id }
        if (id != 0L && stored == null) return@let
        var source by rememberSaveable(id) { mutableStateOf(stored?.source.orEmpty()) }
        GearDialog(
            if (stored == null) "Add sound gear" else "Change sound gear", stored?.item.orEmpty(), stored?.quantity ?: 1, onClose = { editing = null },
            onDelete = if (stored == null) null else ({ delete("Sound gear, ${stored.item}") { gigs().delete(stored) }; editing = null }),
            more = { Field("Where it's coming from", source, { source = it }, help = "Such as your own, hired, or the sound guy") },
        ) { item, quantity -> write<Unit> { gigs().saveGear(gigId, listOf((stored ?: GigGear()).copy(item = item, quantity = quantity, source = source.trim()))) } }
    }
}

@Composable
private fun HarpyScope.GearRow(gear: GigGear, onOpen: () -> Unit) = Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(gear.ready, { write<Unit> { gigs().setReady(gear.id, it) } }, Modifier.semantics { contentDescription = "Ready: ${gear.item}" })
        Column(Modifier.weight(1f).clickable(onClickLabel = "Change", onClick = onOpen).heightIn(min = 52.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
            Text(gearText(gear.item, gear.quantity), style = MaterialTheme.typography.bodyLarge)
            Text(gear.source.ifBlank { "Where is it coming from?" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The tech specs as a message for whoever does the sound. */
fun HarpyData.techSpecs(gig: Gig, booking: Booking): String {
    val players = playersAt(gig.id).mapNotNull { player -> musician(player.musicianId) }.sortedBy { it.name.lowercase() }
    return listOfNotNull(
        "Tech specs for ${titleOf(booking)}\n" + listOf(booking.date.asLongDate(), "Music from ${booking.startMinute.asTime()} to ${booking.endMinute.asTime()}", booking.venue).filter { it.isNotBlank() }.joinToString("\n"),
        gearFor(gig.id).takeIf { it.isNotEmpty() }?.joinToString("\n", "Sound gear\n") { gearText(it.item, it.quantity) + if (it.source.isBlank()) "" else " (${it.source.trim()})" },
        players.takeIf { it.isNotEmpty() }?.joinToString("\n", "Musicians\n") { musician ->
            val gear = gearOf(musician.id)
            listOf(
                listOf(musician.name, musician.instruments).filter { it.isNotBlank() }.joinToString(", "),
                gear.filter { !it.brings }.joinToString(", ") { gearText(it.item, it.quantity) }.let { if (it.isEmpty()) "" else "  Needs: $it" },
                gear.filter { it.brings }.joinToString(", ") { gearText(it.item, it.quantity) }.let { if (it.isEmpty()) "" else "  Brings: $it" },
            ).filter { it.isNotEmpty() }.joinToString("\n")
        },
    ).joinToString("\n\n")
}
