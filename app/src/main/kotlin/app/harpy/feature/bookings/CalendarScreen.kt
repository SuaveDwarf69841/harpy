package app.harpy.feature.bookings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.BeachAccess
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
import androidx.compose.runtime.key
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
import app.harpy.feature.phonecalendar.phoneEvents
import app.harpy.ui.ChoiceChips
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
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

private enum class CalendarView(val label: String) { WEEK("Week"), COMING_UP("Coming up"), PAST("Past") }

private val MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val Long.month: YearMonth get() = YearMonth.from(toDate())

/** One week drawn hour by hour with everything in it listed below, or every booking as a list. */
@Composable
fun HarpyScope.CalendarScreen() {
    var view by rememberSaveable { mutableStateOf(CalendarView.WEEK) }
    var selected by rememberSaveable { mutableLongStateOf(today) }
    val pager = rememberPagerState(initialPage = selected.week) { WEEKS }
    val scope = rememberCoroutineScope()
    val monday = selected.monday
    // The weeks either side too, so a swipe has its events ready.
    val phoneEvents = phoneEvents(monday - 7, monday + 13)

    // Turning to another week moves the chosen day there too, so the list below always matches.
    LaunchedEffect(pager.settledPage) {
        val shown = mondayOf(pager.settledPage)
        if (monday != shown) selected = if (today.monday == shown) today else shown
    }
    fun jump(day: Long) {
        selected = day
        scope.launch { if (kotlin.math.abs(day.week - pager.currentPage) > 3) pager.scrollToPage(day.week) else pager.animateScrollToPage(day.week) }
    }

    Screen(
        "Calendar",
        actions = {
            if (view == CalendarView.WEEK && mondayOf(pager.currentPage) != today.monday) TextButton(onClick = { jump(today) }) { Text("Today") }
            IconButton(onClick = { go(Routes.TIME_OFF) }) { Icon(Icons.Outlined.BeachAccess, "Time off") }
            IconButton(onClick = { go(Routes.PHONE_CALENDAR) }) { Icon(Icons.Outlined.Sync, "Phone calendar") }
        },
        floatingAction = {
            ExtendedFloatingActionButton(
                onClick = { go(Routes.editBooking(date = if (view == CalendarView.WEEK) selected else null)) },
                icon = { Icon(Icons.Filled.Add, "Add booking") }, text = { Text("Add booking") },
            )
        },
    ) { padding ->
        if (view == CalendarView.WEEK) {
            var goTo by remember { mutableStateOf<Long?>(null) }
            ScrollBody(padding) {
                ViewChips(view) { view = it }
                Column {
                    WeekTitle(pager, ::jump)
                    Weeks(pager, selected, phoneEvents) { selected = it; goTo = it }
                }
                WeekList(selected, phoneEvents, goTo) { goTo = null }
                Spacer(Modifier.height(64.dp))
            }
        } else {
            BookingList(padding, view) { view = it }
        }
    }
}

@Composable
private fun ViewChips(view: CalendarView, onChange: (CalendarView) -> Unit) = ChoiceChips(view, CalendarView.entries, { it.label }, onChange)

/** The week day by day. This week starts from today, unless an earlier day is asked for. Scrolls to [goTo] when a day is touched. */
@Composable
private fun HarpyScope.WeekList(selected: Long, phoneEvents: List<PhoneEvent>, goTo: Long?, onThere: () -> Unit) {
    val monday = selected.monday
    var all by rememberSaveable(monday) { mutableStateOf(false) }
    fun isEmpty(day: Long, first: Long) = data.bookings.listedOn(day, first).isEmpty() && phoneEvents.listedOn(day, first).isEmpty()
    val first = if (today.monday == monday && selected >= today && !all) today else monday
    val before = (monday until first).any { !isEmpty(it, monday) }
    if (before) TextButton(onClick = { all = true }) { Text("Show earlier this week") }
    if ((first..monday + 6).all { isEmpty(it, first) }) {
        val off = (first..monday + 6).map { data.timeOff.on(it) }
        if (off.all { it != null }) EmptyState(if (before) "Off for the rest of the week" else "You're off this week", off.first()!!.let { "${it.name()}, ${it.days()}." })
        else EmptyState(if (before) "Nothing more this week" else "Nothing on this week", "Touch a day above to choose it, then add a booking.")
        return
    }
    for (day in first..monday + 6) key(day) {
        val place = remember { BringIntoViewRequester() }
        LaunchedEffect(goTo) {
            if (goTo == day) {
                place.bringIntoView()
                onThere()
            }
        }
        Column(Modifier.bringIntoViewRequester(place), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (isEmpty(day, first)) FreeDay(day) else Day(day, first, phoneEvents)
        }
    }
}

@Composable
private fun HarpyScope.FreeDay(day: Long) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClickLabel = "Add a booking", role = Role.Button) { go(Routes.editBooking(date = day)) }
        .heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Text(day.asFullDate(today), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = quiet)
    val off = data.timeOff.on(day)?.name()
    Text(off ?: "Nothing on", if (off == null) Modifier else Modifier.weight(0.7f), style = MaterialTheme.typography.bodyMedium, color = quiet, textAlign = TextAlign.End)
}

@Composable
private fun HarpyScope.Day(day: Long, first: Long, phoneEvents: List<PhoneEvent>) {
    val bookings = data.bookings.listedOn(day, first)
    SectionTitle(day.asFullDate(today))
    data.timeOff.on(day)?.let { Text(it.name(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    val blocks = bookings.filter { it.isActive }.map { it.timeBlock() }
    val span = if (blocks.isEmpty()) 0L..1L else blocks.minOf { it.leave }..blocks.maxOf { it.home }
    val (allDay, timed) = phoneEvents.listedOn(day, first).partition { it.allDay }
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
