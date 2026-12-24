package app.harpy.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asTime
import app.harpy.domain.blockTime
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.bookings.asFullDate
import app.harpy.platform.directionsTo
import app.harpy.ui.Harp
import app.harpy.ui.HarpBead
import app.harpy.ui.HarpyScope
import app.harpy.ui.LimitTextSize
import app.harpy.ui.Routes
import app.harpy.ui.WIDE
import app.harpy.ui.onHeroTypes
import app.harpy.ui.stringShare
import app.harpy.ui.strings
import app.harpy.ui.tempo
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Four weeks is four octaves. */
private const val DAYS = 28
private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** The green top of Home: what is next and when to leave, then the coming weeks as a harp. */
@Composable
fun HarpyScope.Cover(upcoming: List<Booking>) {
    BoxWithConstraints(Modifier.fillMaxWidth().background(MaterialTheme.strings.hero)) {
        if (maxWidth >= WIDE) {
            Row(
                Modifier.padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { Next(upcoming.firstOrNull()) }
                Weeks(upcoming, Modifier.weight(1f))
            }
        } else {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Next(upcoming.firstOrNull())
                Weeks(upcoming, Modifier.fillMaxWidth())
            }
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
            Text("Add a wedding, event or lesson and it will show here and on the harp.", style = MaterialTheme.typography.bodyLarge, color = quiet)
            Button(
                onClick = { go(Routes.editBooking()) }, Modifier.padding(top = 4.dp).heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = MaterialTheme.strings.hero),
            ) { Text("Add booking") }
        }
        return
    }
    val block = booking.timeBlock()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { go(Routes.booking(booking.id)) }.semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(booking.date.asFullDate(today), style = MaterialTheme.typography.tempo, color = MaterialTheme.strings.gilt)
            Text(data.titleOf(booking), style = MaterialTheme.typography.headlineLarge, color = ink)
            val under = listOf(booking.venue, if (booking.status == BookingStatus.ENQUIRY) "Not confirmed yet" else "").filter { it.isNotBlank() }
            if (under.isNotEmpty()) Text(under.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = quiet)
            // The one time that can't be missed comes first and largest.
            val (first, then) = when {
                booking.travelMinutes > 0 -> "Leave ${block.leave.blockTime()}" to "Play ${block.start.blockTime()} to ${block.end.blockTime()}"
                booking.setupMinutes > 0 -> "Set up ${block.arrive.blockTime()}" to "Play ${block.start.blockTime()} to ${block.end.blockTime()}"
                else -> "Start ${block.start.blockTime()}" to "Finish ${block.end.blockTime()}"
            }
            Text(first, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.headlineMedium, color = ink)
            Text(then, style = MaterialTheme.typography.bodyLarge, color = quiet)
        }
        Shortcuts(booking)
    }
}

/** What the harpist reaches for on the day, without opening the booking first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.Shortcuts(booking: Booking) {
    val context = LocalContext.current
    val place = listOf(booking.venue, booking.address).filter { it.isNotBlank() }.joinToString(", ")
    val packing = data.packingFor(booking.id)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (place.isNotBlank()) Shortcut("Directions") { context.directionsTo(place) }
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
 * The next four weeks, a string for each day from today at the pillar. Mondays are red and Thursdays
 * blue, as C and F are. A booking hangs on its day, higher for a morning and lower for an evening.
 */
@Composable
private fun HarpyScope.Weeks(upcoming: List<Booking>, modifier: Modifier) {
    val first = today
    val byDay = remember(upcoming, first) { upcoming.filter { it.date < first + DAYS }.groupBy { (it.date - first).toInt() } }
    val types = MaterialTheme.strings.onHeroTypes
    val beads = remember(byDay, types) {
        List(DAYS) { day -> byDay[day].orEmpty().map { HarpBead(types.of(it.type), (it.startMinute - 7 * 60) / (15f * 60), it.status == BookingStatus.ENQUIRY) } }
    }
    var chosen by rememberSaveable(first) { mutableStateOf<Int?>(null) }
    val count = byDay.values.sumOf { it.size }
    val spoken = "The next four weeks. " + if (count == 0) "Nothing booked." else {
        byDay.toSortedMap().values.flatten().joinToString(". ") { "${it.date.asRelativeDate(first)}, ${data.titleOf(it)}" }
    }
    fun weekday(day: Int) = (first + day).toDate().dayOfWeek

    Column(modifier) {
        Harp(
            DAYS, isC = { weekday(it) == DayOfWeek.MONDAY }, isF = { weekday(it) == DayOfWeek.THURSDAY },
            Modifier.fillMaxWidth().height(168.dp).semantics { contentDescription = spoken }, beads, chosen, onPluck = { chosen = it },
        )
        WeekStarts(first)
        Caption(chosen?.let { first + it }, chosen?.let { byDay[it] }.orEmpty(), count)
    }
}

/** The date of each Monday, under its red string. */
@Composable
private fun WeekStarts(first: Long) = LimitTextSize(1.3f) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp).clearAndSetSemantics {}) {
        val width = maxWidth
        (0 until DAYS).filter { (first + it).toDate().dayOfWeek == DayOfWeek.MONDAY }.forEach { day ->
            val x = width * stringShare(day, DAYS)
            if (x < width - 40.dp) {
                Text(
                    (first + day).toDate().format(DAY_MONTH), Modifier.offset(x = (x - 14.dp).coerceAtLeast(0.dp)),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.strings.cString,
                )
            }
        }
    }
}

/** Says what the last string touched is. Opens the booking when there is one. */
@Composable
private fun HarpyScope.Caption(day: Long?, bookings: List<Booking>, count: Int) {
    val text = when {
        day == null -> when (count) { 0 -> "Nothing booked in the next four weeks"; 1 -> "1 booking in the next four weeks"; else -> "$count bookings in the next four weeks" }
        bookings.isEmpty() -> "Nothing booked"
        else -> bookings.joinToString("\n") { "${data.titleOf(it)}, ${it.startMinute.asTime()}" }
    }
    val open = bookings.singleOrNull()
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).then(if (open != null) Modifier.clickable { go(Routes.booking(open.id)) } else Modifier)
            .heightIn(min = 52.dp).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        if (day != null) Text(day.asFullDate(today), style = MaterialTheme.typography.tempo, color = MaterialTheme.strings.gilt)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = if (day == null) MaterialTheme.strings.onHeroQuiet else MaterialTheme.strings.onHero)
    }
}
