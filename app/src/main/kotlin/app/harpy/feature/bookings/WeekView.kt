package app.harpy.feature.bookings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.domain.asTime
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.ui.DayDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.LimitTextSize
import app.harpy.ui.Routes
import app.harpy.ui.strings
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

/** 1 January 1900, a Monday and the first day the date picker offers. The last week is in 2200. */
private const val FIRST_MONDAY = -25_567L
internal const val WEEKS = 15_700
internal val Long.week: Int get() = Math.floorDiv(this - FIRST_MONDAY, 7L).toInt().coerceIn(0, WEEKS - 1)
internal fun mondayOf(week: Int): Long = FIRST_MONDAY + 7L * week

/** For tests: the drawn part of the week, which says nothing itself because the list under it does. */
internal const val WEEK_GRID = "weekGrid"
private val GRID_HEIGHT = 312.dp

/** The dates of the week on show, with ways to the ones either side and to any other. */
@Composable
fun HarpyScope.WeekTitle(pager: PagerState, onJump: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    var picking by rememberSaveable { mutableStateOf(false) }
    val monday = mondayOf(pager.currentPage)
    // From where the last tap was heading, so tapping twice quickly moves two weeks.
    fun turn(weeks: Int) = scope.launch { pager.animateScrollToPage((pager.targetPage + weeks).coerceIn(0, WEEKS - 1)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable(onClickLabel = "Go to another date", role = Role.Button) { picking = true }
                .heightIn(min = 48.dp).semantics { heading() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(weekName(monday, today), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleLarge)
            Icon(Icons.Filled.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = { turn(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous week") }
        IconButton(onClick = { turn(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next week") }
    }
    if (picking) DayDialog(if (today in monday..monday + 6) today else monday, onPick = { picking = false; onJump(it) }, onDismiss = { picking = false })
}

/** Seven days side by side. Swiping turns to the week before or after. */
@Composable
fun HarpyScope.Weeks(pager: PagerState, selected: Long, phoneEvents: List<PhoneEvent>, onDay: (Long) -> Unit) = HorizontalPager(pager) { page ->
    val monday = mondayOf(page)
    val days = remember(data.bookings, data.timeOff, phoneEvents, monday) {
        List(7) { i ->
            val day = monday + i
            WeekDay(day, stripsOn(day, data.bookings, phoneEvents), clashTimes(day, data.bookings, phoneEvents), phoneEvents.listedOn(day, day).any { it.allDay }, data.timeOff.on(day)?.name())
        }
    }
    // The hours down the side have little room, and every time is also in the list below.
    LimitTextSize(1.15f) {
        val hour = MaterialTheme.typography.labelSmall
        val measurer = rememberTextMeasurer()
        val gutter = with(LocalDensity.current) { remember(measurer, hour, density, fontScale) { measurer.measure("10 am", hour).size.width }.toDp() } + 6.dp
        Column {
            Row(Modifier.fillMaxWidth().padding(start = gutter)) {
                days.forEach { DayHeading(it, it.day == selected, Modifier.weight(1f)) { onDay(it.day) } }
            }
            WeekGrid(days, gutter, onDay)
        }
    }
}

private class WeekDay(val day: Long, val strips: List<Strip>, val clashes: List<IntRange>, val allDayEvents: Boolean, val off: String?)

@Composable
private fun HarpyScope.DayHeading(day: WeekDay, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val date = day.day.toDate()
    val bookings = day.strips.count { it.booking != null }
    val spoken = day.day.asFullDate(today) + when (bookings) { 0 -> ""; 1 -> ", 1 booking"; else -> ", $bookings bookings" } +
        (if (day.allDayEvents || day.strips.any { it.event != null }) ", other events" else "") + (if (day.clashes.isNotEmpty()) ", overlap" else "") + if (day.off != null) ", ${day.off}" else ""
    Column(
        modifier.clip(MaterialTheme.shapes.small).selectable(selected, role = Role.Button, onClick = onClick).clearAndSetSemantics { contentDescription = spoken }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, softWrap = false)
        val ring = when {
            selected -> Modifier.background(colors.primary, CircleShape)
            day.day == today -> Modifier.border(1.5.dp, colors.primary, CircleShape)
            else -> Modifier
        }
        Box(ring.size(34.dp), contentAlignment = Alignment.Center) {
            Text("${date.dayOfMonth}", style = MaterialTheme.typography.bodyLarge, color = if (selected) colors.onPrimary else colors.onSurface, softWrap = false)
        }
        Box(Modifier.size(5.dp).background(if (day.allDayEvents) colors.outline else Color.Transparent, CircleShape))
    }
}

/**
 * A harp string for each day, with its bookings on it as on a booking's own plan: thin while travelling,
 * thicker for setup, full while playing. Grey outlines are from the phone's other calendars, and a red
 * edge marks an overlap. Slanted lines are time off.
 */
@Composable
private fun HarpyScope.WeekGrid(days: List<WeekDay>, gutter: Dp, onDay: (Long) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val strings = MaterialTheme.strings
    val label = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val hours = remember(days) { hoursShown(days.flatMap { it.strips }) }
    val now = LocalTime.now().let { it.hour * 60 + it.minute }
    val shown by rememberUpdatedState(days)
    val pick by rememberUpdatedState(onDay)

    Canvas(
        Modifier.fillMaxWidth().height(GRID_HEIGHT).testTag(WEEK_GRID).pointerInput(hours, gutter) {
            detectTapGestures { tap ->
                val grid = Grid(Size(size.width.toFloat(), size.height.toFloat()), gutter.toPx(), hours, 8.dp.toPx())
                val i = grid.dayAt(tap.x) ?: return@detectTapGestures
                // Fingers are wider than a short lesson is tall.
                val near = 8.dp.toPx()
                val touched = shown[i].strips.filter { it.booking != null }.map { it to grid.box(i, it.lane, it.lanes, it.from, it.to) }
                    .filter { (_, box) -> tap.x in box.left..box.right && tap.y in box.top - near..box.bottom + near }
                    .minByOrNull { (_, box) -> kotlin.math.abs(box.center.y - tap.y) }
                if (touched != null) go(Routes.booking(touched.first.booking!!.id)) else pick(shown[i].day)
            }
        },
    ) {
        val grid = Grid(size, gutter.toPx(), hours, 8.dp.toPx())
        val step = listOf(1, 2, 3, 4, 6).first { it * grid.hour >= 26.dp.toPx() || it == 6 }
        for (hour in hours) if (Math.floorMod(hour, step) == 0) {
            val y = grid.y(hour * 60)
            drawLine(colors.outlineVariant.copy(alpha = 0.6f), Offset(grid.gutter, y), Offset(size.width, y), 1.dp.toPx())
            val text = measurer.measure(hour.asHour(), label)
            drawText(text, colors.onSurfaceVariant, Offset(grid.gutter - 6.dp.toPx() - text.size.width, y - text.size.height / 2f))
        }
        days.forEachIndexed { i, day ->
            val middle = grid.gutter + (i + 0.5f) * grid.day
            if (day.off != null) hatch(colors.outline, Rect(middle - grid.day / 2, 0f, middle + grid.day / 2, size.height))
            if (day.day == today) drawRoundRect(colors.primary.copy(alpha = 0.08f), Offset(middle - grid.day / 2, 0f), Size(grid.day, size.height), CornerRadius(8.dp.toPx()))
            drawLine(colors.outline.copy(alpha = 0.4f), Offset(middle, 0f), Offset(middle, size.height), 1.dp.toPx())
            day.strips.forEach { strip ->
                if (strip.event != null) {
                    val box = grid.box(i, strip.lane, strip.lanes, strip.from, strip.to).atLeast(4.dp.toPx())
                    val corner = CornerRadius(4.dp.toPx())
                    drawRoundRect(colors.surfaceContainerHigh, box.topLeft, box.size, corner)
                    drawRoundRect(colors.outline, box.topLeft, box.size, corner, style = Stroke(1.dp.toPx()))
                } else {
                    val booking = strip.booking!!
                    booking(booking, grid, i, strip, strings.of(booking.type), colors.background)
                    // The start time, where there is room for it.
                    val block = booking.timeBlock()
                    val midnight = booking.date * 24 * 60
                    val box = grid.box(i, strip.lane, strip.lanes, (block.start - midnight).toInt(), (block.end - midnight).toInt())
                    val text = measurer.measure(booking.startMinute.asTime().substringBefore(" "), label, softWrap = false)
                    if (text.size.width <= box.width && text.size.height <= box.height) {
                        val ink = if (booking.status == BookingStatus.ENQUIRY) strings.of(booking.type) else colors.background
                        drawText(text, ink, Offset(box.center.x - text.size.width / 2f, box.top))
                    }
                }
            }
            day.clashes.forEach { clash ->
                val box = grid.box(i, 0, 1, clash.first, clash.last).atLeast(6.dp.toPx())
                val edge = middle + grid.day / 2 - 1.5.dp.toPx()
                drawLine(colors.error, Offset(edge, box.top), Offset(edge, box.bottom), 3.dp.toPx(), StrokeCap.Round)
            }
            if (day.day == today && now in hours.first * 60..hours.last * 60) {
                val y = grid.y(now)
                drawLine(colors.primary, Offset(middle - grid.day / 2, y), Offset(middle + grid.day / 2, y), 2.dp.toPx())
                drawCircle(colors.primary, 4.dp.toPx(), Offset(middle - grid.day / 2, y))
            }
        }
    }
}

/** Slanted lines behind a day off. They meet the ones on the next day, so a holiday reads as one block. */
private fun DrawScope.hatch(color: Color, area: Rect) {
    val gap = 9.dp.toPx()
    drawRect(color.copy(alpha = 0.10f), area.topLeft, area.size)
    clipRect(area.left, area.top, area.right, area.bottom) {
        var x = kotlin.math.floor((area.left - area.height) / gap) * gap
        while (x < area.right) {
            drawLine(color.copy(alpha = 0.22f), Offset(x, area.bottom), Offset(x + area.height, area.top), 1.dp.toPx())
            x += gap
        }
    }
}

private fun DrawScope.booking(booking: Booking, grid: Grid, day: Int, strip: Strip, color: Color, ground: Color) {
    val block = booking.timeBlock()
    val midnight = booking.date * 24 * 60
    fun part(from: Long, to: Long) = grid.box(day, strip.lane, strip.lanes, (from - midnight).toInt(), (to - midnight).toInt())
    val whole = part(block.leave, block.home)
    val x = whole.center.x
    if (booking.travelMinutes > 0) drawLine(color, Offset(x, whole.top), Offset(x, whole.bottom), 3.dp.toPx())
    if (block.arrive < block.start) part(block.arrive, block.start).let {
        val wide = it.width * 0.45f
        drawRect(ground, Offset(x - wide / 2, it.top), Size(wide, it.height))
        drawRect(color.copy(alpha = 0.5f), Offset(x - wide / 2, it.top), Size(wide, it.height))
    }
    // A hair short, so lessons one after the other don't run together.
    val playing = part(block.start, block.end).let { it.copy(bottom = it.bottom - 1.5.dp.toPx()) }.atLeast(5.dp.toPx())
    val corner = CornerRadius(minOf(5.dp.toPx(), playing.width / 3))
    if (booking.status == BookingStatus.ENQUIRY) {
        // Only an outline until it is confirmed.
        val line = 2.dp.toPx()
        drawRoundRect(ground, playing.topLeft, playing.size, corner)
        drawRoundRect(color, playing.topLeft + Offset(line / 2, line / 2), Size(playing.width - line, playing.height - line), corner, style = Stroke(line))
    } else {
        drawRoundRect(color, playing.topLeft, playing.size, corner)
    }
}

/** Where things go on the week. [edge] keeps the first and last hours' labels inside. */
private class Grid(size: Size, val gutter: Float, private val hours: IntRange, private val edge: Float) {
    val day = (size.width - gutter) / 7
    val hour = (size.height - 2 * edge) / (hours.last - hours.first)
    private val top = 0f
    private val bottom = size.height

    fun y(minute: Int): Float = (edge + (minute / 60f - hours.first) * hour).coerceIn(top, bottom)

    fun dayAt(x: Float): Int? = ((x - gutter) / day).toInt().takeIf { x >= gutter && it in 0..6 }

    fun box(day: Int, lane: Int, lanes: Int, from: Int, to: Int): Rect {
        val margin = this.day * 0.1f
        val lanesWide = this.day - 2 * margin
        val left = gutter + day * this.day + margin + lanesWide * lane / lanes
        return Rect(left, y(from), left + lanesWide / lanes - if (lane < lanes - 1) margin / 2 else 0f, y(to))
    }
}

private fun Rect.atLeast(height: Float): Rect = if (this.height >= height) this else Rect(left, top, right, top + height)

private fun Int.asHour(): String = (this * 60).asTime().let { it.substringBefore(":") + " " + it.substringAfter(" ") }
