package app.harpy.feature.homehours

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import app.harpy.data.HomeHours
import app.harpy.data.HomeWork
import app.harpy.domain.asDuration
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.ui.Panel
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId

/** Work at home that started at [since] and is still going. */
data class Timing(val work: HomeWork, val since: Long) {
    /** Whole minutes so far. The first one counts from the start, so that nothing is ever saved with no time. */
    fun minutes(now: Long): Int = ((now - since) / MINUTE).coerceIn(1, MINUTES_A_DAY).toInt()

    /** Nobody works this long without stopping, so the timer was probably forgotten. */
    fun isForgotten(now: Long): Boolean = minutes(now) >= 8 * 60

    fun startDay(zone: ZoneId = ZoneId.systemDefault()): Long = Instant.ofEpochMilli(since).atZone(zone).toLocalDate().toEpochDay()

    /** The entry to check and save. Work that goes past midnight belongs to the day it started. */
    fun toHours(now: Long, zone: ZoneId = ZoneId.systemDefault()) = HomeHours(date = startDay(zone), minutes = minutes(now), work = work)

    fun startedText(today: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val start = Instant.ofEpochMilli(since).atZone(zone)
        val time = (start.hour * 60 + start.minute).asTime()
        return if (startDay(zone) == today) "Since $time" else "Since $time, ${startDay(zone).asShortDate(today)}"
    }

    companion object { const val MINUTE = 60_000L }
}

/** Remembers the running timer on this phone while Harpy is closed. It only becomes a record once it is saved. */
object HoursTimer {
    private fun store(context: Context) = context.getSharedPreferences("hours_timer", Context.MODE_PRIVATE)

    fun running(context: Context): Timing? = store(context).let { saved ->
        val since = saved.getLong("since", 0)
        if (since == 0L) null else Timing(HomeWork.entries.firstOrNull { it.name == saved.getString("work", null) } ?: HomeWork.PRACTICE, since)
    }

    fun start(context: Context, work: HomeWork, now: Long = System.currentTimeMillis()) = store(context).edit { putLong("since", now).putString("work", work.name) }
    fun clear(context: Context) = store(context).edit { clear() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimerPanel(timing: Timing?, today: Long, onStart: () -> Unit, onStop: () -> Unit, onDrop: () -> Unit) = Panel {
    if (timing == null) {
        Text("Working at home now?", style = MaterialTheme.typography.titleSmall)
        Text("Start the timer, then stop it when you finish. It keeps going while Harpy is closed.", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onStart) { Text("Start timer") }
        return@Panel
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timing) {
        while (true) { now = System.currentTimeMillis(); delay(Timing.MINUTE - Math.floorMod(now - timing.since, Timing.MINUTE)) }
    }
    Text(timing.startedText(today), style = MaterialTheme.typography.titleSmall)
    Text(
        if (now - timing.since < Timing.MINUTE) "Just started" else timing.minutes(now).asDuration(),
        style = MaterialTheme.typography.headlineSmall,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onStop) { Text("Stop and add") }
        TextButton(onClick = onDrop) { Text("Don't count it") }
    }
}
