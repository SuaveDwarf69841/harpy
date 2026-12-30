package app.harpy.feature.bookings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.harpy.domain.isActive
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.ui.HarpyScope
import app.harpy.ui.LimitTextSize
import app.harpy.ui.strings
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

private const val MONTHS_EITHER_WAY = 1200
private val NUMBER = 26.dp
private val LINE = 18.dp

/** A month at a time, with the name of everything on each day as far as there is room. Touching a day opens it. */
@Composable
fun HarpyScope.MonthPages(start: Long, phoneEvents: List<PhoneEvent>, onShown: (YearMonth) -> Unit, onDay: (Long) -> Unit) = LimitTextSize(1.2f) {
    val origin = rememberSaveable { start.month.first }.month
    val pager = rememberPagerState(MONTHS_EITHER_WAY) { 2 * MONTHS_EITHER_WAY + 1 }
    fun month(page: Int) = origin.plusMonths((page - MONTHS_EITHER_WAY).toLong())
    LaunchedEffect(pager.currentPage) { onShown(month(pager.currentPage)) }
    Column {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            DayOfWeek.entries.forEach {
                Text(
                    it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), Modifier.weight(1f).semantics { heading() }, MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, softWrap = false,
                )
            }
        }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 0) { page ->
            val month = month(page)
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                for (monday in month.first.monday..month.last step 7) MonthWeek(monday, month, phoneEvents, Modifier.weight(1f), onDay)
            }
        }
    }
}

@Composable
private fun HarpyScope.MonthWeek(monday: Long, month: YearMonth, phoneEvents: List<PhoneEvent>, modifier: Modifier, onDay: (Long) -> Unit) {
    val rule = MaterialTheme.colorScheme.outlineVariant
    val line = LINE * LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(modifier.fillMaxWidth().drawBehind { drawLine(rule, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }) {
        val room = ((maxHeight - NUMBER - 6.dp) / (line + 2.dp)).toInt().coerceAtLeast(1)
        val bars = remember(data.timeOff, phoneEvents, monday) { barsIn(monday, 7, data.timeOff, phoneEvents) }
        val days = remember(data.bookings, phoneEvents, bars, room) {
            val near = data.bookings.filter { it.date in monday - 1..monday + 7 }
            List(7) { i -> monthDay(monday + i, i, bars, near, phoneEvents, room) to clashTimes(monday + i, near, phoneEvents).isNotEmpty() }
        }
        Row(Modifier.fillMaxSize()) {
            days.forEachIndexed { i, (day, clash) -> MonthCell(monday + i, i, day, clash, bars, line, dim = (monday + i).month != month, phoneEvents, Modifier.weight(1f).fillMaxHeight()) { onDay(monday + i) } }
        }
        // The days draw their part of what lasts several of them, and its name runs across them all.
        val wide = maxWidth / 7
        bars.forEach { bar ->
            val cells = (bar.from..bar.to).takeWhile { bar in days[it].first.lines.map { line -> line?.bar } }
            if (cells.isNotEmpty()) Text(
                bar.timeOff?.name() ?: bar.event!!.title, Modifier.offset(wide * bar.from, NUMBER + 4.dp + (line + 2.dp) * bar.lane).width(wide * cells.size).height(line).wrapContentHeight().padding(horizontal = 4.dp).alpha(if ((monday + bar.from).month != month) 0.55f else 1f).clearAndSetSemantics {},
                if (bar.timeOff != null) timeOffPaint().ink else paintOf(bar.event!!).ink, style = blockText().copy(fontWeight = FontWeight.Medium), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
            )
        }
    }
}

@Composable
private fun HarpyScope.MonthCell(day: Long, column: Int, content: MonthDay, clash: Boolean, bars: List<Bar>, line: Dp, dim: Boolean, phoneEvents: List<PhoneEvent>, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val now = day == today
    val off = data.timeOff.on(day)?.name()
    val events = bars.any { it.event != null && column in it.from..it.to } || phoneEvents.any { !it.isWholeDays && it.firstDay == day }
    val spoken = spokenDay(day, data.bookings.filter { it.date == day && it.isActive }, events, clash, off)
    Box(
        modifier.drawBehind { if (column > 0) drawLine(colors.outlineVariant.copy(alpha = 0.6f), Offset.Zero, Offset(0f, size.height), 1.dp.toPx()) }
            .clickable(onClickLabel = "Show this day", role = Role.Button, onClick = onClick).clearAndSetSemantics { contentDescription = spoken }.alpha(if (dim) 0.55f else 1f),
    ) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = 2.dp).size(NUMBER).then(if (now) Modifier.background(colors.primary, CircleShape) else Modifier), contentAlignment = Alignment.Center) {
            Text("${day.toDate().dayOfMonth}", style = MaterialTheme.typography.labelMedium, color = if (now) colors.onPrimary else if (clash) MaterialTheme.strings.warning else colors.onSurface, softWrap = false)
        }
        @Composable fun at(row: Int) = Modifier.offset(y = NUMBER + 4.dp + (line + 2.dp) * row).fillMaxWidth().height(line)
        content.lines.forEachIndexed { row, it ->
            when {
                it == null -> {}
                it.booking != null -> Chip(data.briefTitle(it.booking), paintOf(it.booking), at(row).padding(horizontal = 1.dp))
                it.event != null -> Chip(it.event.title, paintOf(it.event), at(row).padding(horizontal = 1.dp))
                it.bar != null -> {
                    val before = it.bar.startsBefore || column > it.bar.from
                    val after = it.bar.endsAfter || column < it.bar.to
                    Chip(
                        "", if (it.bar.timeOff != null) timeOffPaint() else paintOf(it.bar.event!!),
                        at(row).padding(start = if (before) 0.dp else 1.dp, end = if (after) 0.dp else 1.dp), before, after,
                    )
                }
            }
        }
        if (content.more > 0) Text("+${content.more}", at(content.lines.size).padding(horizontal = 4.dp), colors.onSurfaceVariant, style = blockText(), softWrap = false)
    }
}
