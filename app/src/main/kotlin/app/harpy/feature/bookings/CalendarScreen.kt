package app.harpy.feature.bookings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asTime
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.domain.upcoming
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.feature.phonecalendar.PhoneEventRow
import app.harpy.feature.phonecalendar.onDay
import app.harpy.feature.phonecalendar.phoneEvents
import app.harpy.ui.ChoiceChips
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.LimitTextSize
import app.harpy.ui.ListRow
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.listPadding
import app.harpy.ui.strings
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class CalendarView(val label: String) { MONTH("Month"), COMING_UP("Coming up"), PAST("Past") }

private val MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

private const val PAGES = 2200 * 12
private val Long.month: YearMonth get() = YearMonth.from(toDate())
private val YearMonth.page: Int get() = year * 12 + monthValue - 1
private fun monthOf(page: Int): YearMonth = YearMonth.of(page / 12, page % 12 + 1)

/** Month calendar and the bookings on the chosen day, or every booking as a list. */
@Composable
fun HarpyScope.CalendarScreen() {
    var view by rememberSaveable { mutableStateOf(CalendarView.MONTH) }
    var selected by rememberSaveable { mutableLongStateOf(today) }
    val month = selected.month
    // The months either side too, so a swipe has its marks ready.
    val phoneEvents = phoneEvents(daysShown(month.minusMonths(1)).first(), daysShown(month.plusMonths(1)).last())
    Screen(
        "Calendar",
        actions = { IconButton(onClick = { go(Routes.PHONE_CALENDAR) }) { Icon(Icons.Outlined.Sync, "Phone calendar") } },
        floatingAction = {
            ExtendedFloatingActionButton(
                onClick = { go(Routes.editBooking(date = if (view == CalendarView.MONTH) selected else null)) },
                icon = { Icon(Icons.Filled.Add, "Add booking") }, text = { Text("Add booking") },
            )
        },
    ) { padding ->
        if (view == CalendarView.MONTH) {
            ScrollBody(padding) {
                ViewChips(view) { view = it }
                MonthView(selected, phoneEvents) { selected = it }
                Day(selected, phoneEvents)
                Spacer(Modifier.height(64.dp))
            }
        } else {
            BookingList(padding, view) { view = it }
        }
    }
}

@Composable
private fun ViewChips(view: CalendarView, onChange: (CalendarView) -> Unit) = ChoiceChips(view, CalendarView.entries, { it.label }, onChange)

@Composable
private fun HarpyScope.MonthView(selected: Long, phoneEvents: List<PhoneEvent>, onSelect: (Long) -> Unit) {
    val pager = rememberPagerState(initialPage = selected.month.page) { PAGES }
    val scope = rememberCoroutineScope()
    val marks = remember(data.bookings) { data.bookings.filter { it.isActive }.groupBy { it.date } }
    val busy = remember(phoneEvents) { phoneEvents.filter { it.busy }.map { Math.floorDiv(it.start, DAY.toLong()) }.toSet() }

    // Swiping to another month moves the chosen day there too, so the list below always matches.
    LaunchedEffect(pager.settledPage) {
        val month = monthOf(pager.settledPage)
        if (selected.month != month) onSelect(if (today.month == month) today else month.atDay(1).toEpochDay())
    }
    fun show(day: Long) {
        onSelect(day)
        scope.launch { pager.animateScrollToPage(day.month.page) }
    }

    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                monthOf(pager.currentPage).format(MONTH_NAME), Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            if (selected != today) TextButton(onClick = { show(today) }) { Text("Today") }
            IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month")
            }
            IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
            }
        }
        LimitTextSize(1.2f) {
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
                listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
        }
        HorizontalPager(pager) { page ->
            val month = monthOf(page)
            Column {
                daysShown(month).chunked(7).forEach { week ->
                    Row {
                        week.forEach { day ->
                            DayCell(day, marks[day].orEmpty(), day in busy, day == selected, day.month == month, Modifier.weight(1f)) { show(day) }
                        }
                    }
                }
            }
        }
    }
}

/** A day with one short string for each booking, in the booking's colour, and a dot for anything in the phone's other calendars. */
@Composable
private fun HarpyScope.DayCell(day: Long, bookings: List<Booking>, busy: Boolean, selected: Boolean, inMonth: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val count = when (bookings.size) { 0 -> ""; 1 -> ", 1 booking"; else -> ", ${bookings.size} bookings" }
    Column(
        modifier.padding(1.dp).heightIn(min = 48.dp).clip(shape)
            .background(if (selected) colors.primary else Color.Transparent)
            .then(if (day == today && !selected) Modifier.border(1.5.dp, colors.primary, shape) else Modifier)
            .selectable(selected, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = day.asFullDate(today) + count + if (busy) ", other events" else "" }
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            day.toDate().dayOfMonth.toString(), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyLarge,
            color = when { selected -> colors.onPrimary; inMonth -> colors.onSurface; else -> colors.outline },
        )
        Row(Modifier.height(11.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            bookings.take(5).forEach { booking ->
                val color = if (selected) colors.onPrimary else MaterialTheme.strings.of(booking.type)
                // An enquiry is only an outline until it is confirmed.
                val mark = if (booking.status == BookingStatus.ENQUIRY) Modifier.border(1.dp, color, RoundedCornerShape(2.dp)) else Modifier.background(color, RoundedCornerShape(2.dp))
                Box(Modifier.width(4.dp).height(11.dp).then(mark))
            }
            if (busy) Box(Modifier.size(4.dp).background(if (selected) colors.onPrimary else colors.outline, CircleShape))
        }
    }
}

@Composable
private fun HarpyScope.Day(day: Long, phoneEvents: List<PhoneEvent>) {
    val bookings = remember(data.bookings, day) { data.bookings.onDay(day) }
    SectionTitle(day.asFullDate(today))
    val others = phoneEvents.onDay(day)
    if (bookings.isEmpty() && others.isEmpty()) {
        Text("Nothing booked.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val blocks = bookings.filter { it.isActive }.map { it.timeBlock() }
    val span = if (blocks.isEmpty()) 0L..1L else blocks.minOf { it.leave }..blocks.maxOf { it.home }
    val (allDay, timed) = others.partition { it.allDay }
    allDay.forEach { PhoneEventRow(it, day) }
    // Bookings and other events in the order the day runs, with cancelled bookings last.
    val (active, cancelled) = bookings.partition { it.isActive }
    (active.map { it.timeBlock().start to it } + timed.map { it.start to it }).sortedBy { it.first }.forEach { (_, item) ->
        if (item is Booking) BookingCard(item, day, span, phoneEvents) else PhoneEventRow(item as PhoneEvent, day)
    }
    cancelled.forEach { BookingCard(it, day, span, phoneEvents) }
}

@Composable
private fun HarpyScope.BookingList(padding: PaddingValues, view: CalendarView, onView: (CalendarView) -> Unit) {
    val groups = remember(data.bookings, view, today) {
        val ahead = data.bookings.upcoming(today)
        val shown = if (view == CalendarView.COMING_UP) ahead else (data.bookings - ahead.toSet()).sortedByDescending { it.timeBlock().start }
        shown.groupBy { it.date.month }.toList()
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ViewChips(view, onView) }
        if (groups.isEmpty()) item {
            if (view == CalendarView.COMING_UP) {
                EmptyState("No bookings coming up", "Weddings, events and lessons you add will be listed here.", "Add booking") { go(Routes.editBooking()) }
            } else {
                EmptyState("No past bookings", "Bookings move here once their day has gone, or when you cancel them.")
            }
        }
        groups.forEach { (month, bookings) ->
            item(key = month.toString()) { SectionTitle(month.format(MONTH_NAME)) }
            items(bookings, key = { it.id }) { booking ->
                ListRow(
                    data.titleOf(booking), detail = booking.venue,
                    trailing = booking.date.asRelativeDate(today),
                    trailingDetail = if (booking.status == BookingStatus.CONFIRMED) booking.startMinute.asTime() else booking.status.label,
                    trailingDetailColor = if (booking.status == BookingStatus.ENQUIRY) MaterialTheme.strings.warning else Color.Unspecified,
                    string = if (booking.isActive) MaterialTheme.strings.of(booking.type) else MaterialTheme.colorScheme.outline,
                    open = booking.status == BookingStatus.ENQUIRY,
                    onClick = { go(Routes.booking(booking.id)) },
                )
            }
        }
    }
}
