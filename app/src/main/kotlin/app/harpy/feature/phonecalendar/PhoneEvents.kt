package app.harpy.feature.phonecalendar

import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.harpy.HarpyApp
import app.harpy.domain.TimeBlock
import app.harpy.domain.blockTime
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val DAY = 24 * 60L

/** Events that would get in the way of this block. All-day ones, such as birthdays, never do. */
fun List<PhoneEvent>.clashingWith(block: TimeBlock): List<PhoneEvent> = filter { it.busy && it.start < block.home && it.end > block.leave }

fun List<PhoneEvent>.onDay(day: Long): List<PhoneEvent> = filter { it.start < (day + 1) * DAY && it.end > day * DAY }

/** "All day", or the times, saying so when it runs over from another day. */
fun PhoneEvent.timesOn(day: Long): String {
    if (allDay) return "All day"
    val from = if (start < day * DAY) "until" else start.blockTime() + " to"
    return if (end > (day + 1) * DAY) "From ${start.blockTime()}".takeIf { start >= day * DAY } ?: "All day" else "$from ${end.blockTime()}".replaceFirstChar { it.uppercase() }
}

@Composable
fun calendarCopy(): CalendarCopy = (LocalContext.current.applicationContext as HarpyApp).calendarCopy

/** Events from the phone's other calendars, kept fresh while on screen. Empty unless the harpist has asked to see them. */
@Composable
fun HarpyScope.phoneEvents(firstDay: Long, lastDay: Long): List<PhoneEvent> {
    val copy = calendarCopy()
    val link by copy.store.link.collectAsState()
    if (!link.reading) return emptyList()

    var changes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        changes++
        onPauseOrDispose { }
    }
    val resolver = LocalContext.current.contentResolver
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { changes++ }
        }
        // Without the permission there is nothing to watch, and Android would refuse.
        if (copy.calendars.canRead) resolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    val key = data.settings.calendarKey
    val events by produceState(emptyList<PhoneEvent>(), firstDay, lastDay, link.hidden, changes) {
        value = withContext(Dispatchers.IO) { runCatching { copy.calendars.events(firstDay, lastDay, link.hidden, key) }.getOrDefault(emptyList()) }
    }
    return events
}

/** On a grey string, so it never looks like a booking, or a red one when it is a [clash]. Opens in the phone's calendar app. */
@Composable
fun PhoneEventRow(event: PhoneEvent, day: Long, clash: Boolean = false) {
    val context = LocalContext.current
    ListRow(
        if (clash) "Overlaps with ${event.title}" else event.title, detail = "${event.timesOn(day)}, ${event.calendar}",
        string = if (clash) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
        onClick = { context.openInCalendar(event) },
    )
}

private fun Context.openInCalendar(event: PhoneEvent) {
    val view = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.eventId))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.beginMillis).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.endMillis)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        startActivity(view)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No calendar app on this phone can open that", Toast.LENGTH_LONG).show()
    }
}
