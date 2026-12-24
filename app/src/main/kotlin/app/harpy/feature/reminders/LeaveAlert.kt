package app.harpy.feature.reminders

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.harpy.HarpyApp
import app.harpy.data.HarpyData
import app.harpy.domain.asDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

val LEAVE_ALERT_CHOICES = listOf(0, 15, 30, 60, 90, 120)

fun leaveAlertLabel(minutes: Int): String = if (minutes == 0) "Off" else "${minutes.asDuration()} before"

/**
 * The "time to leave" alert. Only the next one is ever set: when it goes off it sets the one after.
 * This uses an alarm and not WorkManager like the daily check, because an hour late is no use.
 */
internal object LeaveAlerts {
    const val ACTION = "app.harpy.LEAVE_ALERT"

    /** Harpy has the exact alarm permission as a calendar app. If a phone refuses it anyway, the alert can be up to an hour late. */
    @SuppressLint("MissingPermission")
    fun schedule(context: Context, data: HarpyData, now: Long = minutesNow()) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val alert = PendingIntent.getBroadcast(
            context, 0, Intent(context, LeaveAlertReceiver::class.java).setAction(ACTION), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val at = data.nextLeaveAlert(now)?.toMillis() ?: return alarms.cancel(alert)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alert)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alert)
    }

    fun post(context: Context, data: HarpyData, now: Long = minutesNow()) {
        data.leaveNotices(now).forEach { (leave, notice) -> Notifications.postLeave(context, notice, leave.toMillis()) }
    }

    /** The clock on the wall, in the same units as a TimeBlock. */
    fun minutesNow(): Long = Math.floorDiv(LocalDateTime.now().toEpochSecond(ZoneOffset.UTC), 60L)

    private fun Long.toMillis(): Long = LocalDateTime.ofEpochSecond(this * 60, 0, ZoneOffset.UTC).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

/** Gets the alert itself, and the moments when Android has dropped it or the clock has moved. */
class LeaveAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val finished = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                handle(context.applicationContext as HarpyApp, intent.action)
            } finally {
                finished.finish()
            }
        }
    }

    internal suspend fun handle(app: HarpyApp, action: String?) {
        val data = app.db.load()
        // A phone that was off when the alert was due still gets it, and an update to Harpy clears the one that was showing.
        if (action in setOf(LeaveAlerts.ACTION, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) LeaveAlerts.post(app, data)
        LeaveAlerts.schedule(app, data)
    }
}
