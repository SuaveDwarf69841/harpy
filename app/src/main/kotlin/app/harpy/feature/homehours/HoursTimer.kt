package app.harpy.feature.homehours

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.harpy.data.HomeHours
import app.harpy.data.HomeWork
import app.harpy.domain.asDuration
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId

/** Work at home that started at [since] and is still going. */
data class Timing(val work: HomeWork, val since: Long) {
    /** Whole minutes so far. The first one counts from the start, so that nothing is ever saved with no time. */
    fun minutes(now: Long): Int = (elapsed(now) / MINUTE).coerceAtLeast(1).toInt()

    /** Milliseconds so far, for the stopwatch. An entry can't be longer than a day, so it stops there. */
    fun elapsed(now: Long): Long = (now - since).coerceIn(0, MINUTES_A_DAY * MINUTE)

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

/** The stopwatch with its buttons, and the form that checks what it counted. [onHome] is a smaller one for Home, which leads to the rest of the hours. */
@Composable
fun HarpyScope.HoursStopwatch(modifier: Modifier = Modifier, onHome: Boolean = false) {
    val context = LocalContext.current.applicationContext
    var timing by remember { mutableStateOf(HoursTimer.running(context)) }
    // When the timer was stopped, until what it counted is saved.
    var stoppedAt by rememberSaveable { mutableStateOf<Long?>(null) }
    fun forget() { HoursTimer.clear(context); timing = null; stoppedAt = null }

    val running = timing
    val buttons: @Composable (Alignment.Horizontal) -> Unit = {
        TimerButtons(
            running != null, it, onStart = { HoursTimer.start(context, data.usualWork()); timing = HoursTimer.running(context); stoppedAt = null },
            onStop = { stoppedAt = System.currentTimeMillis() }, onDrop = ::forget,
        )
    }
    Panel(modifier) { if (onHome) SmallTimer(running, buttons) else LargeTimer(running, today, buttons) }
    val stopped = stoppedAt
    if (running != null && stopped != null) {
        HoursDialog(null, running.toHours(stopped).copy(otherWork = data.usualOtherWork()), forgotten = running.isForgotten(stopped), onSaved = ::forget) { stoppedAt = null }
    }
}

@Composable
private fun LargeTimer(timing: Timing?, today: Long, buttons: @Composable (Alignment.Horizontal) -> Unit) =
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Watch(timing)
        if (timing == null) {
            Text("Working at home now?", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            Text("Start the timer, then stop it when you finish. It keeps going while Harpy is closed.", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        } else {
            Text(timing.startedText(today), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        }
        buttons(Alignment.CenterHorizontally)
    }

/** The watch beside its buttons, or above them once the phone's text is too large for that. */
@Composable
private fun HarpyScope.SmallTimer(timing: Timing?, buttons: @Composable (Alignment.Horizontal) -> Unit) = BoxWithConstraints {
    val textSize = LocalDensity.current.fontScale
    val counted = data.homeHours.filter { it.date == today }.sumOf { it.minutes }
    val about = timing?.startedText(today) ?: if (counted > 0) "${counted.asDuration()} today" else "Nothing yet today"
    // The words and buttons get the room they need, and the watch has what is left.
    val beside = maxWidth - 16.dp - (24.dp + 132.dp * textSize)
    if (beside >= 96.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Watch(timing, Modifier.width(minOf(beside, 128.dp)))
            Column(Modifier.weight(1f)) { ToHours(about); buttons(Alignment.Start) }
        }
    } else {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ToHours(about)
            Watch(timing, Modifier.width(160.dp * textSize))
            buttons(Alignment.CenterHorizontally)
        }
    }
}

@Composable
private fun HarpyScope.ToHours(about: String) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { go(Routes.HOME_HOURS) }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text("Hours at home", style = MaterialTheme.typography.titleMedium)
        Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimerButtons(running: Boolean, side: Alignment.Horizontal, onStart: () -> Unit, onStop: () -> Unit, onDrop: () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, side)) {
        if (running) {
            Button(onClick = onStop) { Text("Stop and add") }
            TextButton(onClick = onDrop) { Text("Don't count it") }
        } else {
            Button(onClick = onStart) { Text("Start timer") }
        }
    }

@Composable
private fun Watch(timing: Timing?, modifier: Modifier = Modifier) =
    if (timing == null) Stopwatch(0, running = false, spoken = "Stopwatch, not started", modifier) else RunningStopwatch(timing, modifier)

/** The stopwatch for [timing], stepping once a second. */
@Composable
internal fun RunningStopwatch(timing: Timing, modifier: Modifier = Modifier, clock: () -> Long = System::currentTimeMillis) {
    var now by remember(timing) { mutableLongStateOf(clock()) }
    val owner = LocalLifecycleOwner.current
    // Only while it can be seen, and straight away when Harpy is opened again.
    LaunchedEffect(timing, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { now = clock(); delay(1_000 - Math.floorMod(now - timing.since, 1_000L)) }
        }
    }
    val elapsed = timing.elapsed(now)
    Stopwatch(elapsed, running = true, spoken = if (elapsed < Timing.MINUTE) "Just started" else timing.minutes(now).asDuration(), modifier)
}
