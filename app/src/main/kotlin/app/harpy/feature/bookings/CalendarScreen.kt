package app.harpy.feature.bookings

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.BeachAccess
import androidx.compose.material.icons.outlined.CalendarViewDay
import androidx.compose.material.icons.outlined.CalendarViewMonth
import androidx.compose.material.icons.outlined.CalendarViewWeek
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.phoneEvents
import app.harpy.ui.DayDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.LimitTextSize
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.TitleAction

/** The ways of looking at the calendar, in the order Google Calendar lists them. [days] is how many are side by side. */
internal enum class CalendarView(val label: String, val icon: ImageVector, val days: Int) {
    SCHEDULE("Schedule", Icons.Outlined.ViewAgenda, 1),
    DAY("Day", Icons.Outlined.CalendarViewDay, 1),
    THREE_DAYS("3 days", Icons.Outlined.ViewColumn, 3),
    WEEK("Week", Icons.Outlined.CalendarViewWeek, 7),
    MONTH("Month", Icons.Outlined.CalendarViewMonth, 1),
}

private val SLOT_SAVER = listSaver<Slot?, Long>({ slot -> slot?.let { listOf(it.day, it.minute.toLong()) }.orEmpty() }, { if (it.isEmpty()) null else Slot(it[0], it[1].toInt()) })

private const val STORE = "calendar"
private const val VIEW = "view"

/**
 * Laid out like Google Calendar: coloured blocks that say what is on, a menu of views, and the month's
 * name to go to another date. It opens in the view that was used last, or on the week the first time.
 */
@Composable
fun HarpyScope.CalendarScreen() {
    val store = LocalContext.current.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    var view by rememberSaveable { mutableStateOf(CalendarView.entries.firstOrNull { it.name == store.getString(VIEW, null) } ?: CalendarView.WEEK) }
    // The day that every view opens around. Turning a page moves it.
    var day by rememberSaveable { mutableLongStateOf(today) }
    var last by rememberSaveable { mutableLongStateOf(today) }
    // A new number starts the view again at another day.
    var jumps by rememberSaveable { mutableIntStateOf(0) }
    var slot by rememberSaveable(stateSaver = SLOT_SAVER) { mutableStateOf<Slot?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }

    fun show(to: CalendarView, at: Long) {
        view = to
        day = at
        jumps++
        slot = null
        store.edit { putString(VIEW, to.name) }
    }
    fun shown(first: Long, end: Long) {
        day = when { today in first..end -> today; day in first..end -> day; else -> first }
        last = end
        if (slot?.day !in first..end) slot = null
    }
    val first = when (view) { CalendarView.WEEK -> day.monday; CalendarView.MONTH -> day.month.first; CalendarView.THREE_DAYS -> last - 2; else -> day }
    val end = when (view) { CalendarView.WEEK -> first + 6; CalendarView.MONTH -> day.month.last; CalendarView.THREE_DAYS -> last; else -> day }
    // Enough either side that a swipe has its events ready, and a year of them for the schedule.
    val events = if (view == CalendarView.SCHEDULE) phoneEvents(today - 60, today + 365) else phoneEvents(first.monday - 35, first.monday + 76)

    Screen(
        monthName(first, end, today), onTitle = TitleAction("Go to another date") { picking = true },
        actions = {
            IconButton(onClick = { show(view, today) }) { TodayIcon(today.toDate().dayOfMonth) }
            ViewMenu(view) { show(it, day) }
            MoreMenu()
        },
        floatingAction = {
            FloatingActionButton(onClick = { go(slot?.let { Routes.editBooking(date = it.day, start = it.minute) } ?: Routes.editBooking(date = day.takeIf { view == CalendarView.DAY })) }) { Icon(Icons.Filled.Add, "Add booking") }
        },
    ) { padding ->
        key(view, jumps) {
            if (view == CalendarView.SCHEDULE) Schedule(padding, day, events) { day = it } else Box(Modifier.fillMaxSize().padding(padding)) {
                if (view == CalendarView.MONTH) MonthPages(day, events, { shown(it.first, it.last) }) { show(CalendarView.DAY, it) }
                else DayColumns(view.days, day, events, slot, { slot = it }, { shown(it, it + view.days - 1) }) { if (view != CalendarView.DAY) show(CalendarView.DAY, it) }
            }
        }
    }
    if (picking) DayDialog(day, onPick = { picking = false; show(view, it) }, onDismiss = { picking = false })
}

/** A small calendar page with today's date on it. */
@Composable
private fun TodayIcon(date: Int) = LimitTextSize(1f) {
    Box(Modifier.size(22.dp).border(2.dp, LocalContentColor.current, RoundedCornerShape(5.dp)).clearAndSetSemantics { contentDescription = "Go to today" }, contentAlignment = Alignment.Center) {
        Text("$date", style = MaterialTheme.typography.labelSmall, softWrap = false)
    }
}

@Composable
private fun ViewMenu(view: CalendarView, onChange: (CalendarView) -> Unit) = Box {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }) { Icon(view.icon, "Change view from ${view.label}") }
    DropdownMenu(open, onDismissRequest = { open = false }) {
        CalendarView.entries.forEach {
            DropdownMenuItem(
                text = { Text(it.label, style = MaterialTheme.typography.bodyLarge) }, onClick = { open = false; onChange(it) }, Modifier.semantics { selected = it == view },
                leadingIcon = { Icon(it.icon, null) }, trailingIcon = { if (it == view) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.primary) },
            )
        }
    }
}

@Composable
private fun HarpyScope.MoreMenu() = Box {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "More") }
    DropdownMenu(open, onDismissRequest = { open = false }) {
        @Composable fun item(label: String, icon: ImageVector, route: String) =
            DropdownMenuItem(text = { Text(label, style = MaterialTheme.typography.bodyLarge) }, onClick = { open = false; go(route) }, leadingIcon = { Icon(icon, null) })
        item("Time off", Icons.Outlined.BeachAccess, Routes.TIME_OFF)
        item("Phone calendar", Icons.Outlined.Sync, Routes.PHONE_CALENDAR)
    }
}
