package app.harpy.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.domain.asTime
import app.harpy.domain.blockTime
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.bookings.DAY
import app.harpy.feature.bookings.asFullDate
import app.harpy.feature.expenses.sameDrive
import app.harpy.feature.followups.ReadyMessageDialog
import app.harpy.feature.followups.onMyWay
import app.harpy.feature.reminders.minuteNow
import app.harpy.platform.directionsTo
import app.harpy.ui.Harp
import app.harpy.ui.HarpyScope
import app.harpy.ui.HeroTypes
import app.harpy.ui.LARGE_TEXT
import app.harpy.ui.LimitTextSize
import app.harpy.ui.Routes
import app.harpy.ui.WIDE
import app.harpy.ui.bead
import app.harpy.ui.strings
import app.harpy.ui.tempo
import java.time.format.TextStyle
import java.util.Locale

private const val WEEK = 7

/** The green top of Home: what is next and when to leave, beside the harp, then the week ahead. */
@Composable
fun HarpyScope.Cover(upcoming: List<Booking>) {
    BoxWithConstraints(Modifier.fillMaxWidth().background(MaterialTheme.strings.hero)) {
        val wide = maxWidth >= WIDE
        val harp = when { wide -> 270.dp; maxWidth < 360.dp -> 150.dp; else -> 196.dp }
        val next = upcoming.firstOrNull()
        val side = if (wide) 24.dp else 16.dp
        Column(Modifier.padding(start = side, end = side, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(if (wide) 40.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Next(next)
                    if (wide) { if (next != null) Shortcuts(next); WeekAhead(upcoming) }
                }
                // Large text needs the whole width.
                if (LocalDensity.current.fontScale <= LARGE_TEXT) Harp(Modifier.height(harp))
            }
            if (!wide) { if (next != null) Shortcuts(next); WeekAhead(upcoming) }
        }
    }
}

@Composable
private fun HarpyScope.Next(booking: Booking?) {
    val ink = MaterialTheme.strings.onHero
    val quiet = MaterialTheme.strings.onHeroQuiet
    if (booking == null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("No bookings coming up", style = MaterialTheme.typography.headlineLarge, color = ink)
            Text("Add a wedding, event or lesson and it will show here.", style = MaterialTheme.typography.bodyLarge, color = quiet)
            Button(
                onClick = { go(Routes.editBooking()) }, Modifier.padding(top = 4.dp).heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = MaterialTheme.strings.hero),
            ) { Text("Add booking") }
        }
        return
    }
    val block = booking.timeBlock()
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { go(Routes.booking(booking.id)) }.semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(booking.date.asFullDate(today), style = MaterialTheme.typography.tempo, color = MaterialTheme.strings.gilt)
        Text(data.titleOf(booking), style = MaterialTheme.typography.headlineLarge, color = ink)
        val under = listOf(booking.venue, if (booking.status == BookingStatus.ENQUIRY) "Not confirmed yet" else "").filter { it.isNotBlank() }
        if (under.isNotEmpty()) Text(under.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = quiet)
        // After the first of a day of lessons at one place, the harpist is already there.
        val there = data.sameDrive(booking).any { it.timeBlock().start < block.start }
        // The one time that can't be missed comes first and largest.
        val (first, then) = when {
            there -> "Start ${block.start.blockTime()}" to "Finish ${block.end.blockTime()}"
            booking.travelMinutes > 0 -> "Leave ${block.leave.blockTime()}" to "Play ${block.start.blockTime()} to ${block.end.blockTime()}"
            booking.setupMinutes > 0 -> "Set up ${block.arrive.blockTime()}" to "Play ${block.start.blockTime()} to ${block.end.blockTime()}"
            else -> "Start ${block.start.blockTime()}" to "Finish ${block.end.blockTime()}"
        }
        Text(first, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.headlineMedium, color = ink)
        Text(then, style = MaterialTheme.typography.bodyLarge, color = quiet)
    }
}

/** What the harpist reaches for on the day, without opening the booking first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.Shortcuts(booking: Booking) {
    val context = LocalContext.current
    val place = listOf(booking.venue, booking.address).filter { it.isNotBlank() }.joinToString(", ")
    val packing = data.packingFor(booking.id)
    var telling by rememberSaveable { mutableStateOf(false) }
    val onMyWay = data.onMyWay(booking, today * DAY + minuteNow())
    if (telling && onMyWay != null) ReadyMessageDialog(booking, onMyWay) { telling = false }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (place.isNotBlank()) Shortcut("Directions") { context.directionsTo(place) }
        if (onMyWay != null) Shortcut("On my way") { telling = true }
        if (packing.isNotEmpty()) {
            val packed = packing.count { it.packed }
            Shortcut(if (packed == packing.size) "All packed" else "Packed $packed of ${packing.size}") { go(Routes.packing(booking.id)) }
        }
        Shortcut(if (booking.type == BookingType.LESSON) "Music" else "Set list") { go(Routes.setList(booking.id)) }
    }
}

@Composable
private fun Shortcut(label: String, onClick: () -> Unit) = AssistChip(
    onClick, label = { Text(label) }, shape = MaterialTheme.shapes.small,
    colors = AssistChipDefaults.assistChipColors(labelColor = MaterialTheme.strings.onHero),
    border = BorderStroke(1.dp, MaterialTheme.strings.onHeroQuiet.copy(alpha = 0.6f)),
)

/**
 * Seven days from today on one string, as an octave is seven notes, with a bead for each booking. A
 * hollow bead isn't confirmed yet. Touching a day opens its booking, or the calendar.
 */
@Composable
private fun HarpyScope.WeekAhead(upcoming: List<Booking>) = LimitTextSize(1.1f) {
    val ink = MaterialTheme.strings.onHero
    val quiet = MaterialTheme.strings.onHeroQuiet
    val hero = MaterialTheme.strings.hero
    val first = today
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val y = size.height - 16.dp.toPx()
            drawLine(quiet.copy(alpha = 0.45f), Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx())
        },
    ) {
        repeat(WEEK) { i ->
            val day = first + i
            val bookings = upcoming.filter { it.date == day }
            val done = i == 0 && data.bookings.any { it.date == day && it.isActive }
            val spoken = day.asFullDate(first) + ". " + if (bookings.isEmpty()) (if (done) "Nothing more today" else "Nothing booked") else bookings.joinToString(". ") { "${data.titleOf(it)}, ${it.startMinute.asTime()}" }
            val only = bookings.singleOrNull()
            Column(
                Modifier.weight(1f).clip(MaterialTheme.shapes.small)
                    .clickable(onClickLabel = if (only != null) "Open booking" else "Open calendar", role = Role.Button) { go(only?.let { Routes.booking(it.id) } ?: Routes.CALENDAR) }
                    .clearAndSetSemantics { contentDescription = spoken }.padding(top = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (i == 0) "Today" else day.toDate().dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), softWrap = false,
                    style = MaterialTheme.typography.labelMedium, color = if (i == 0) ink else quiet,
                )
                Text("${day.toDate().dayOfMonth}", style = MaterialTheme.typography.titleMedium, color = if (bookings.isEmpty() && i > 0) quiet else ink)
                Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                    val shown = bookings.take(3)
                    shown.forEachIndexed { n, it ->
                        val x = size.width / 2 + (n - (shown.size - 1) / 2f) * 14.dp.toPx()
                        bead(Offset(x, size.height / 2), HeroTypes.of(it.type), it.status == BookingStatus.ENQUIRY, hero, 5.5.dp)
                    }
                }
            }
        }
    }
}
