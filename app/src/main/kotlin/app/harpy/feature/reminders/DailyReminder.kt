package app.harpy.feature.reminders

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.harpy.HarpyApp
import app.harpy.MainActivity
import app.harpy.R
import app.harpy.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

internal object ReminderSchedule {
    const val NAME = "daily-reminder"

    // One at a time, so quick changes in Settings are applied in the order they were made.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun sync(context: Context, settings: Settings) {
        // Always ready on a phone. Unit tests of other screens start the app without it.
        if (!WorkManager.isInitialized()) return
        scope.launch { apply(context, settings) }
    }

    /**
     * Leaves the schedule alone when the time hasn't changed. This matters: a due reminder starts the
     * app, which syncs, and moving the schedule to tomorrow at that point would lose today's reminder.
     */
    fun apply(context: Context, settings: Settings, now: ZonedDateTime = ZonedDateTime.now()) {
        val work = WorkManager.getInstance(context)
        if (!settings.remindersOn) {
            work.cancelUniqueWork(NAME).result.get()
            return
        }
        val current = work.getWorkInfosForUniqueWork(NAME).get().any { !it.state.isFinished && tag(settings.reminderMinute) in it.tags }
        if (!current) scheduleNext(context, settings.reminderMinute, now)
    }

    /** UPDATE never interrupts a check that is running, so the check can call this for its own next run. */
    fun scheduleNext(context: Context, minute: Int, now: ZonedDateTime = ZonedDateTime.now()) {
        val request = PeriodicWorkRequestBuilder<DailyReminderWorker>(1, TimeUnit.DAYS)
            .setNextScheduleTimeOverride(nextReminder(now, minute).toInstant().toEpochMilli())
            .addTag(tag(minute))
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request).result.get()
    }

    private fun tag(minute: Int) = "at-$minute"
}

/** The next time the clock shows [minute], which stays right when daylight saving starts or ends. */
internal fun nextReminder(now: ZonedDateTime, minute: Int): ZonedDateTime {
    fun on(day: Long) = now.toLocalDate().plusDays(day).atTime(minute / 60, minute % 60).atZone(now.zone)
    return on(0).takeIf { it.isAfter(now) } ?: on(1)
}

/** Runs once a day, looks at the records and posts whatever needs saying. */
class DailyReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val data = (applicationContext as HarpyApp).db.load()
        if (!data.settings.remindersOn) return Result.success()
        val now = ZonedDateTime.now()
        ReminderNotifications.post(applicationContext, data.dailyNotices(now.toLocalDate().toEpochDay(), now.hour * 60 + now.minute))
        ReminderSchedule.scheduleNext(applicationContext, data.settings.reminderMinute, now)
        return Result.success()
    }
}

internal object ReminderNotifications {
    const val CHANNEL = "reminders"

    // Checked by canPost: without the permission notifications count as off.
    @SuppressLint("MissingPermission")
    fun post(context: Context, notices: List<Notice>) {
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Daily reminder", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Bookings coming up, packing and late payments" },
        )
        if (!canPost(context)) return
        // The route is the tag, so a newer notice about the same thing replaces the older one.
        notices.forEach { manager.notify(it.route, 1, build(context, it)) }
    }

    fun canPost(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun build(context: Context, notice: Notice) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(0xFF1E4E86.toInt())
        .setContentTitle(notice.title)
        .setContentText(notice.lines.first())
        .setStyle(NotificationCompat.BigTextStyle().bigText(notice.lines.joinToString("\n")))
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setAutoCancel(true)
        .setContentIntent(open(context, notice.route))
        .apply { notice.packingRoute?.let { addAction(0, "Packing list", open(context, it)) } }
        .build()

    /** The route is also the action, because Android treats intents that differ only in their extras as the same one. */
    private fun open(context: Context, route: String): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).setAction(route).putExtra(MainActivity.EXTRA_ROUTE, route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
