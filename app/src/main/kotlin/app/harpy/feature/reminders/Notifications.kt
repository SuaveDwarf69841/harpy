package app.harpy.feature.reminders

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import app.harpy.MainActivity
import app.harpy.R

/** Turns a [Notice] into a notification. The harpist can silence either channel in the phone's settings. */
internal object Notifications {
    const val DAILY = "reminders"
    const val LEAVE = "leave"
    const val EMAIL = "email"

    /** Without the permission, notifications count as off. */
    fun canPost(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Says nothing about a booking whose countdown is already showing, which is more use by then. */
    fun postDaily(context: Context, notices: List<Notice>) {
        channel(context, DAILY, "Daily reminder", "Bookings coming up, packing, late payments and harp care", NotificationManager.IMPORTANCE_DEFAULT)
        val countingDown = context.getSystemService(NotificationManager::class.java).activeNotifications.filter { it.notification.channelId == LEAVE }.map { it.tag }
        notices.filter { it.route !in countingDown }.forEach { notify(context, it.route, build(context, DAILY, it).setCategory(NotificationCompat.CATEGORY_REMINDER)) }
    }

    /** Counts down to [leaveAt] and goes away half an hour after it. Takes the place of the daily notice for the same booking. */
    fun postLeave(context: Context, notice: Notice, leaveAt: Long, now: Long = System.currentTimeMillis()) {
        channel(context, LEAVE, "Time to leave", "Shortly before you need to leave for a booking", NotificationManager.IMPORTANCE_HIGH)
        notify(
            context, notice.route,
            build(context, LEAVE, notice).setCategory(NotificationCompat.CATEGORY_EVENT).setWhen(leaveAt).setShowWhen(true)
                .setUsesChronometer(true).setChronometerCountDown(true).setTimeoutAfter(leaveAt - now + 30 * 60_000L),
        )
    }

    fun postMail(context: Context, notices: List<Notice>) {
        channel(context, EMAIL, "New email", "Emails that arrive while Harpy is closed", NotificationManager.IMPORTANCE_DEFAULT)
        notices.forEach { notify(context, it.route, build(context, EMAIL, it).setCategory(NotificationCompat.CATEGORY_EMAIL)) }
    }

    private fun channel(context: Context, id: String, name: String, about: String, importance: Int) =
        NotificationManagerCompat.from(context).createNotificationChannel(NotificationChannel(id, name, importance).apply { description = about })

    // Checked by canPost.
    @SuppressLint("MissingPermission")
    private fun notify(context: Context, tag: String, notification: NotificationCompat.Builder) {
        // The route is the tag, so a newer notice about the same thing replaces the older one.
        if (canPost(context)) NotificationManagerCompat.from(context).notify(tag, 1, notification.build())
    }

    private fun build(context: Context, channel: String, notice: Notice): NotificationCompat.Builder = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(0xFF17493F.toInt())
        .setContentTitle(notice.title)
        .setContentText(notice.lines.first())
        .setStyle(NotificationCompat.BigTextStyle().bigText(notice.lines.joinToString("\n")))
        .setAutoCancel(true)
        .setContentIntent(open(context, notice.route))
        .apply {
            notice.directionsTo?.let { place -> addAction(0, "Directions", start(context, Intent(Intent.ACTION_VIEW, "geo:0,0?q=${Uri.encode(place)}".toUri()))) }
            notice.packingRoute?.let { addAction(0, "Packing list", open(context, it)) }
        }

    /** The route is also the action, because Android treats intents that differ only in their extras as the same one. */
    private fun open(context: Context, route: String): PendingIntent =
        start(context, Intent(context, MainActivity::class.java).setAction(route).putExtra(MainActivity.EXTRA_ROUTE, route))

    private fun start(context: Context, intent: Intent): PendingIntent =
        PendingIntent.getActivity(context, 0, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
