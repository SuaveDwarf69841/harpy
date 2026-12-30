package app.harpy.feature.bookings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.domain.asTime
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.feature.phonecalendar.clashingWith
import app.harpy.feature.phonecalendar.openInCalendar
import app.harpy.ui.HarpyScope
import app.harpy.ui.LimitTextSize
import app.harpy.ui.Routes
import app.harpy.ui.strings
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.floor

/** For tests: the hours of the day or days on show. */
internal const val HOURS = "hours"

/** Words on the hours grow this far and no further, because a column can't. Everything is also in the schedule at any size. */
private const val GRID_TEXT = 1.3f
/** A century either way. */
internal const val DAYS_EITHER_WAY = 36_525
private val CHIP = 20.dp
private const val MOST_BARS = 3

/** An empty hour that has been tapped, where another tap adds a booking. */
data class Slot(val day: Long, val minute: Int)

/**
 * One, three or seven days side by side, hour by hour, starting with the one that has [start] in it.
 * Swiping goes on to the next ones, and [onShown] is told the first day on show.
 */
@Composable
fun HarpyScope.DayColumns(count: Int, start: Long, phoneEvents: List<PhoneEvent>, slot: Slot?, onSlot: (Slot?) -> Unit, onShown: (Long) -> Unit, onDay: (Long) -> Unit) = LimitTextSize(GRID_TEXT) {
    val origin = rememberSaveable { if (count == 7) start.monday else start }
    val middle = DAYS_EITHER_WAY / count
    val pager = rememberPagerState(middle) { 2 * middle + 1 }
    fun first(page: Int) = origin + (page - middle).toLong() * count
    LaunchedEffect(pager.currentPage) { onShown(first(pager.currentPage)) }

    val density = LocalDensity.current
    val hour = when (count) { 1 -> 64.dp; 3 -> 58.dp; else -> 52.dp } * density.fontScale.coerceAtLeast(1f)
    val label = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val gutter = (with(density) { remember(measurer, label, density) { measurer.measure("12 pm", label).size.width }.toDp() } + 10.dp).let { if (count == 1) maxOf(it, 56.dp) else it }
    BoxWithConstraints {
        // The same hours stay on show while turning from one week to the next.
        val scroll = rememberScrollState(remember {
            val strips = (first(middle)..<first(middle) + count).flatMap { stripsOn(it, data.bookings, phoneEvents) }
            with(density) { ((firstHour(strips, (maxHeight - 100.dp) / hour) - 0.2f) * hour.toPx()).toInt().coerceAtLeast(0) }
        })
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 0) { page ->
            val from = first(page)
            val days = remember(data.bookings, phoneEvents, from) {
                val near = data.bookings.filter { it.date in from - 2..from + count + 1 }
                List(count) { i -> ColumnDay(from + i, stripsOn(from + i, near, phoneEvents), clashTimes(from + i, near, phoneEvents)) }
            }
            val bars = remember(data.timeOff, phoneEvents, from) { barsIn(from, count, data.timeOff, phoneEvents) }
            Column(Modifier.fillMaxSize()) {
                if (count == 1) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                    DayHead(days[0], bars, 0, Modifier.width(gutter)) { onDay(from) }
                    Column(Modifier.weight(1f).padding(top = 6.dp, end = 8.dp)) { WholeDays(days, bars, onDay); Overlaps(days[0].day, phoneEvents) }
                } else {
                    Row(Modifier.fillMaxWidth().padding(start = gutter)) { days.forEachIndexed { i, it -> DayHead(it, bars, i, Modifier.weight(1f)) { onDay(it.day) } } }
                    Box(Modifier.fillMaxWidth().padding(start = gutter, bottom = 6.dp)) { WholeDays(days, bars, onDay) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(1f).verticalScroll(scroll)) {
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).height(hour * 24).testTag(HOURS)) {
                        HourLabels(hour, Modifier.width(gutter).fillMaxHeight())
                        days.forEach { DayColumn(it, hour, count < 7, phoneEvents, slot?.takeIf { s -> s.day == it.day }, onSlot, Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

private class ColumnDay(val day: Long, val strips: List<Strip>, val clashes: List<IntRange>)

@Composable
private fun HourLabels(hour: Dp, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier) {
        for (h in 1..23) {
            val text = measurer.measure((h * 60).asTime().replace(":00", ""), style)
            drawText(text, color, Offset(size.width - 6.dp.toPx() - text.size.width, h * hour.toPx() - text.size.height / 2f))
        }
    }
}

/** The weekday and the date, with today's in a circle. Opens that day. */
@Composable
private fun HarpyScope.DayHead(column: ColumnDay, bars: List<Bar>, at: Int, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val now = column.day == today
    val date = column.day.toDate()
    val spoken = spokenDay(column.day, column.strips.mapNotNull { it.booking }, column.strips.any { it.event != null } || bars.any { it.event != null && at in it.from..it.to }, column.clashes.isNotEmpty(), bars.firstOrNull { it.timeOff != null && at in it.from..it.to }?.timeOff?.name())
    Column(
        modifier.clip(MaterialTheme.shapes.small).clickable(onClickLabel = "Show this day", role = Role.Button, onClick = onClick).clearAndSetSemantics { contentDescription = spoken }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), style = MaterialTheme.typography.labelSmall, color = if (now) colors.primary else colors.onSurfaceVariant, softWrap = false)
        Box((if (now) Modifier.background(colors.primary, CircleShape) else Modifier).size(36.dp), contentAlignment = Alignment.Center) {
            Text("${date.dayOfMonth}", style = MaterialTheme.typography.titleSmall, color = if (now) colors.onPrimary else colors.onSurface, softWrap = false)
        }
    }
}

/** What a day says to a screen reader: "Saturday 2 January, 2 bookings, other events, overlap, Summer holidays". */
internal fun HarpyScope.spokenDay(day: Long, bookings: List<Booking>, events: Boolean, clash: Boolean, off: String?): String =
    day.asFullDate(today) + when (bookings.size) { 0 -> ""; 1 -> ", 1 booking"; else -> ", ${bookings.size} bookings" } +
        (if (events) ", other events" else "") + (if (clash) ", overlap" else "") + if (off != null) ", $off" else ""

/** Time off and whole-day events as lines across the days they last, then which days have an overlap. */
@Composable
private fun HarpyScope.WholeDays(days: List<ColumnDay>, bars: List<Bar>, onDay: (Long) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val context = LocalContext.current
    val wide = maxWidth / days.size
    val alone = days.size == 1
    val chip = CHIP * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val shown = if (alone) bars else bars.filter { it.lane < MOST_BARS || bars.maxOf { b -> b.lane } == MOST_BARS }
    val lanes = (shown.maxOfOrNull { it.lane } ?: -1) + 1
    val hidden = days.indices.map { i -> bars.count { it !in shown && i in it.from..it.to } }
    val under = lanes + if (hidden.any { it > 0 }) 1 else 0
    @Composable fun line(lane: Int, from: Int, to: Int, text: String, spoken: String, paint: BlockPaint, before: Boolean = false, after: Boolean = false, onClick: () -> Unit) = Chip(
        text, paint, Modifier.offset(wide * from + 1.dp, (chip + 2.dp) * lane).width(wide * (to - from + 1) - 2.dp).height(chip).clip(RoundedCornerShape(4.dp)).clickable(role = Role.Button, onClick = onClick).clearAndSetSemantics { contentDescription = spoken },
        before, after,
    )
    // A sign does for it in a column too narrow for the word.
    val measurer = rememberTextMeasurer()
    val worded = with(LocalDensity.current) { measurer.measure("Overlap", blockText()).size.width.toDp() } + 9.dp < wide
    val clashing = if (alone) emptyList() else days.indices.filter { days[it].clashes.isNotEmpty() }
    Box(Modifier.fillMaxWidth().height((chip + 2.dp) * (under + if (clashing.isNotEmpty()) 1 else 0))) {
        shown.forEach { bar ->
            val name = bar.timeOff?.name() ?: bar.event!!.title
            val first = days.first().day + bar.from
            line(
                bar.lane, bar.from, bar.to, name, if (bar.timeOff != null) "$name, ${bar.timeOff.days()}" else bar.event!!.spoken(first),
                if (bar.timeOff != null) timeOffPaint() else paintOf(bar.event!!), bar.startsBefore, bar.endsAfter,
            ) { if (bar.timeOff != null) go(Routes.TIME_OFF) else context.openInCalendar(bar.event!!) }
        }
        hidden.forEachIndexed { i, more ->
            if (more > 0) line(lanes, i, i, "+$more", "$more more on ${days[i].day.asFullDate(today)}", BlockPaint(Color.Transparent, MaterialTheme.colorScheme.onSurfaceVariant)) { onDay(days[i].day) }
        }
        clashing.forEach { i ->
            line(under, i, i, if (worded) "Overlap" else "", "Bookings overlap on ${days[i].day.asFullDate(today)}", overlapPaint()) { onDay(days[i].day) }
            if (!worded) Icon(Icons.Outlined.WarningAmber, null, Modifier.offset(wide * i, (chip + 2.dp) * under).size(wide, chip).padding(2.dp), tint = overlapPaint().ink)
        }
    }
}

/** On a day by itself there is room to say what runs into what. */
@Composable
private fun HarpyScope.Overlaps(day: Long, phoneEvents: List<PhoneEvent>) {
    val said = mutableSetOf<Set<Long>>()
    val near = data.bookings.filter { it.date in day - 1..day + 1 && it.isActive }
    near.filter { it.date == day }.forEach { booking ->
        val others = near.clashesWith(booking).filter { said.add(setOf(booking.id, it.id)) }.map { data.titleOf(it) } + phoneEvents.clashingWith(booking.timeBlock()).map { it.title }
        others.forEach { other ->
            Text(
                "${data.titleOf(booking)} overlaps with $other",
                Modifier.padding(top = 2.dp).fillMaxWidth().clip(MaterialTheme.shapes.extraSmall).background(overlapPaint().fill).clickable(role = Role.Button) { go(Routes.booking(booking.id)) }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                overlapPaint().ink, style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/** A day's hours with everything on them. A tap on an empty half hour offers to add a booking there. */
@Composable
private fun HarpyScope.DayColumn(column: ColumnDay, hour: Dp, roomy: Boolean, phoneEvents: List<PhoneEvent>, slot: Slot?, onSlot: (Slot?) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val amber = MaterialTheme.strings.warning
    val off = data.timeOff.on(column.day) != null
    val pick by rememberUpdatedState(onSlot)
    BoxWithConstraints(
        modifier.fillMaxHeight()
            .drawBehind {
                if (off) hatch(colors.outline)
                if (column.day == today) drawRect(colors.primary.copy(alpha = 0.05f))
                val rule = 1.dp.toPx()
                for (h in 1..23) drawLine(colors.outlineVariant.copy(alpha = 0.7f), Offset(0f, h * hour.toPx()), Offset(size.width, h * hour.toPx()), rule)
                drawLine(colors.outlineVariant, Offset(0f, 0f), Offset(0f, size.height), rule)
            }
            .pointerInput(column.day, hour) { detectTapGestures { tap -> pick(Slot(column.day, (floor(tap.y / hour.toPx() * 2).toInt() * 30).coerceIn(0, 23 * 60 + 30))) } },
    ) {
        val wide = maxWidth - 3.dp
        column.strips.forEach { strip ->
            val place = Modifier.offset(1.dp + wide * (strip.lane.toFloat() / strip.lanes), hour * (strip.from / 60f)).width(wide / strip.lanes - 1.dp).height((hour * ((strip.to - strip.from) / 60f)).coerceAtLeast(MIN_BLOCK))
            if (strip.booking != null) BookingBlock(strip.booking, strip, column.day, hour, roomy, phoneEvents, place) else EventBlock(strip.event!!, column.day, roomy, strip.lanes == 1, place)
        }
        if (slot != null) NewHere(slot, hour)
        Canvas(Modifier.fillMaxSize()) {
            val x = size.width - 1.5.dp.toPx()
            column.clashes.forEach { drawLine(amber, Offset(x, it.first / 60f * hour.toPx() + 2.dp.toPx()), Offset(x, it.last / 60f * hour.toPx() - 2.dp.toPx()), 3.dp.toPx(), StrokeCap.Round) }
            if (column.day == today) {
                val y = LocalTime.now().let { it.hour * 60 + it.minute } / 60f * hour.toPx()
                drawLine(colors.onSurface, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                drawCircle(colors.onSurface, 5.dp.toPx(), Offset(0f, y))
            }
        }
    }
}

@Composable
private fun HarpyScope.NewHere(slot: Slot, hour: Dp) {
    val colors = MaterialTheme.colorScheme
    val spoken = "Add a booking at ${slot.minute.asTime()}, ${slot.day.asFullDate(today)}"
    Box(
        Modifier.padding(horizontal = 1.dp).offset(y = hour * (slot.minute / 60f)).fillMaxWidth().height(hour).clip(RoundedCornerShape(6.dp)).background(colors.secondaryContainer).border(1.5.dp, colors.primary, RoundedCornerShape(6.dp))
            .clickable(role = Role.Button) { go(Routes.editBooking(date = slot.day, start = slot.minute)) }.clearAndSetSemantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.Add, null, tint = colors.onSecondaryContainer) }
}

/** Slanted lines behind a day off. They meet the ones on the next day, so a holiday reads as one block. */
private fun DrawScope.hatch(color: Color) {
    val gap = 9.dp.toPx()
    drawRect(color.copy(alpha = 0.08f))
    clipRect {
        var x = floor(-size.height / gap) * gap
        while (x < size.width) {
            drawLine(color.copy(alpha = 0.16f), Offset(x, size.height), Offset(x + size.height, 0f), 1.dp.toPx())
            x += gap
        }
    }
}
