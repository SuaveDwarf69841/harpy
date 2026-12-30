package app.harpy.feature.bookings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.feature.phonecalendar.clashingWith
import app.harpy.feature.phonecalendar.openInCalendar
import app.harpy.feature.phonecalendar.timesOn
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.Routes
import app.harpy.ui.listPadding
import app.harpy.ui.strings
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

/** A month's name, or a day with what is on it. */
private class Line(val month: YearMonth? = null, val day: Long = 0, val planned: List<Planned> = emptyList()) {
    val key: String get() = month?.toString() ?: "$day"
}

/** Every booking and event one after another, past and to come, opened at [start]. */
@Composable
fun HarpyScope.Schedule(padding: PaddingValues, start: Long, phoneEvents: List<PhoneEvent>, onShown: (Long) -> Unit) {
    val lines = remember(data.bookings, data.timeOff, phoneEvents, today) {
        scheduleOf(data.bookings, phoneEvents, data.timeOff, today).groupBy { it.first.month }.flatMap { (month, days) -> listOf(Line(month)) + days.map { Line(day = it.first, planned = it.second) } }
    }
    val list = rememberLazyListState(
        remember { lines.indexOfFirst { it.month == null && it.day >= start }.coerceAtLeast(0).let { if (lines.getOrNull(it - 1)?.month != null) it - 1 else it } },
    )
    val shown by rememberUpdatedState(lines)
    val tell by rememberUpdatedState(onShown)
    LaunchedEffect(list) { snapshotFlow { list.firstVisibleItemIndex }.collect { i -> shown.getOrNull(i)?.let { line -> tell(line.month?.first?.let { maxOf(it, shown.getOrNull(i + 1)?.day ?: it) } ?: line.day) } } }
    LazyColumn(Modifier.fillMaxSize(), list, listPadding(padding), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(lines, key = { it.key }) { line -> if (line.month != null) MonthBand(line.month) else ScheduleDay(line.day, line.planned, phoneEvents) }
        if (data.bookings.none { it.date >= today && it.isActive }) item(key = "none") {
            EmptyState("No bookings coming up", "Weddings, events and lessons you add will be listed here.", "Add booking") { go(Routes.editBooking()) }
        }
    }
}

/** Where a new month begins, with a few of the harp's strings across it. */
@Composable
private fun MonthBand(month: YearMonth) {
    val strings = MaterialTheme.strings
    Box(Modifier.fillMaxWidth().padding(top = 10.dp).clip(MaterialTheme.shapes.medium).background(strings.hero), contentAlignment = Alignment.CenterStart) {
        Canvas(Modifier.matchParentSize()) {
            val gap = 13.dp.toPx()
            repeat(11) { i ->
                val x = size.width - (i + 1) * gap
                val color = when (i % 7) { 2 -> strings.cString; 5 -> strings.fString; else -> strings.gilt }
                drawLine(color.copy(alpha = 0.55f - i * 0.04f), Offset(x, 0f), Offset(x - size.height * 0.16f, size.height), (1 + i * 0.12f).dp.toPx())
            }
        }
        Text(month.format(MONTH_YEAR), Modifier.padding(horizontal = 16.dp, vertical = 16.dp).semantics { heading() }, strings.onHero, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun HarpyScope.ScheduleDay(day: Long, planned: List<Planned>, phoneEvents: List<PhoneEvent>) {
    val colors = MaterialTheme.colorScheme
    val now = day == today
    val date = day.toDate()
    val spoken = day.asFullDate(today)
    Row(Modifier.fillMaxWidth()) {
        Column(
            Modifier.width(52.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.35f)).padding(end = 10.dp).clearAndSetSemantics { contentDescription = spoken; heading() },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), style = MaterialTheme.typography.labelSmall, color = if (now) colors.primary else colors.onSurfaceVariant, softWrap = false)
            Box((if (now) Modifier.background(colors.primary, CircleShape) else Modifier).sizeIn(minWidth = 34.dp, minHeight = 34.dp), contentAlignment = Alignment.Center) {
                Text("${date.dayOfMonth}", style = MaterialTheme.typography.titleMedium, color = if (now) colors.onPrimary else colors.onSurface, softWrap = false)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (planned.isEmpty()) Box(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(role = Role.Button) { go(Routes.editBooking(date = day)) }.heightIn(min = 52.dp).padding(horizontal = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) { Text("Nothing on. Tap to add a booking.", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
            planned.forEach { PlannedCard(it, day, phoneEvents) }
        }
    }
}

@Composable
private fun HarpyScope.PlannedCard(planned: Planned, day: Long, phoneEvents: List<PhoneEvent>) {
    val context = LocalContext.current
    when {
        planned.booking != null -> {
            val booking = planned.booking
            ScheduleCard(data.titleOf(booking), booking.lines(), paintOf(booking), struck = !booking.isActive) { go(Routes.booking(booking.id)) }
            val clashes = if (booking.isActive) data.bookings.clashesWith(booking).map { data.titleOf(it) } + phoneEvents.clashingWith(booking.timeBlock()).map { it.title } else emptyList()
            if (clashes.isNotEmpty()) Text(
                "Overlaps with ${clashes.joinToString(" and ")}", Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(overlapPaint().fill).padding(horizontal = 12.dp, vertical = 6.dp),
                overlapPaint().ink, style = MaterialTheme.typography.labelMedium,
            )
        }
        planned.event != null -> {
            val event = planned.event
            val days = if (event.isWholeDays && event.lastDay > event.firstDay) "Until ${event.lastDay.asFullDate(today)}" else event.timesOn(day)
            ScheduleCard(event.title, listOf(days, event.location.trim(), event.calendar), paintOf(event)) { context.openInCalendar(event) }
        }
        else -> planned.timeOff!!.let { ScheduleCard(it.name(), listOf(it.days()), timeOffPaint()) { go(Routes.TIME_OFF) } }
    }
}

private fun Booking.lines(): List<String> {
    val block = timeBlock()
    val around = when {
        !isActive -> ""
        travelMinutes > 0 -> "Leave ${clock(block.leave)}, home ${clock(block.home)}"
        setupMinutes > 0 -> "Set up from ${clock(block.arrive)}"
        else -> ""
    }
    return listOf(if (status == BookingStatus.CONFIRMED) "" else status.label, playingTimes(), venue.trim(), around)
}

@Composable
private fun ScheduleCard(title: String, lines: List<String>, paint: BlockPaint, struck: Boolean = false, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().painted(paint, MaterialTheme.shapes.small).clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.Center,
) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = paint.ink, textDecoration = if (struck) TextDecoration.LineThrough else null)
    lines.filter { it.isNotEmpty() }.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = paint.ink) }
}
