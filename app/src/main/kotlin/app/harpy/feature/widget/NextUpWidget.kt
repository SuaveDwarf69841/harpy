package app.harpy.feature.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import app.harpy.HarpyApp
import app.harpy.MainActivity
import app.harpy.R
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.HarpyData
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.domain.blockTime
import app.harpy.domain.notOver
import app.harpy.domain.timeBlock
import app.harpy.domain.upcoming
import app.harpy.ui.HeroTypes
import app.harpy.ui.Routes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime

/** The home screen widget: the next booking and when to leave, then as many more as there is room for. */
class NextUpWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = later(context, ids)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = later(context, intArrayOf(id))

    /** Reading the records takes longer than a broadcast may, so ask for more time. */
    private fun later(context: Context, ids: IntArray) {
        val waiting = goAsync()
        scope.launch {
            try {
                show(context, ids)
            } finally {
                waiting?.finish()
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val oneAtATime = Mutex()

        fun idsOf(context: Context): IntArray =
            AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, NextUpWidget::class.java)) ?: IntArray(0)

        /** Call when bookings or clients change. Does nothing when the widget isn't on the home screen. */
        fun refresh(context: Context) {
            val ids = idsOf(context)
            if (ids.isNotEmpty()) scope.launch { show(context, ids) }
        }

        /** Reads and draws in one turn, so an earlier reading can never be drawn over a later one. */
        private suspend fun show(context: Context, ids: IntArray) = oneAtATime.withLock {
            val data = (context.applicationContext as HarpyApp).db.load()
            val manager = AppWidgetManager.getInstance(context)
            ids.forEach { manager.updateAppWidget(it, fitted(context, data, manager.getAppWidgetOptions(it))) }
        }

        /** Android 12 and later choose by size as the widget is resized; before that, go by the size it has now. */
        private fun fitted(context: Context, data: HarpyData, options: Bundle): RemoteViews {
            val textSize = context.resources.configuration.fontScale
            if (Build.VERSION.SDK_INT >= 31) {
                return RemoteViews(ROWS.associate { SizeF(110f, if (it == COMPACT) 40f else heightFor(it, textSize)) to widgetViews(context, data, it) })
            }
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            return widgetViews(context, data, ROWS.lastOrNull { heightFor(it, textSize) <= height } ?: COMPACT)
        }
    }
}

/** No room even for the line about playing. */
internal const val COMPACT = -1
private val ROWS = COMPACT..5

/** The height in dp that the next booking and this many [rows] need. Text on the home screen follows the phone's text size, so this does too. */
internal fun heightFor(rows: Int, textSize: Float): Float = 32f + when (rows) {
    COMPACT -> 4f + 70f * textSize
    0 -> 4f + 118f * textSize
    else -> 12f + 92f * textSize + rows * (8f + 40f * textSize)
}

/** Days are always named by date. A widget can't promise to redraw at midnight, and a stale "Tomorrow" could cost a gig. */
internal fun widgetViews(context: Context, data: HarpyData, rows: Int, now: LocalDateTime = LocalDateTime.now()): RemoteViews {
    val today = now.toLocalDate().toEpochDay()
    val ahead = data.bookings.upcoming(today).notOver(today, now.hour * 60 + now.minute)
    val views = RemoteViews(context.packageName, R.layout.widget_next_up)
    views.removeAllViews(R.id.rows)
    // A long name may take two lines, but not at the cost of the booking below it.
    views.setInt(R.id.title, "setMaxLines", if (rows == 0) 2 else 1)
    views.setViewVisibility(R.id.detail, if (rows == COMPACT) View.GONE else View.VISIBLE)
    val next = ahead.firstOrNull()
    if (next == null) {
        views.setTextViewText(R.id.date, context.getString(R.string.app_name))
        views.setTextViewText(R.id.title, "No bookings coming up")
        views.setViewVisibility(R.id.leave, View.GONE)
        views.setTextViewText(R.id.detail, "Tap to add one")
        views.setOnClickPendingIntent(android.R.id.background, MainActivity.openAt(context, Routes.editBooking()))
        return views
    }
    val block = next.timeBlock()
    val play = "Play ${block.start.blockTime()}"
    views.setTextViewText(R.id.date, next.date.asShortDate(today))
    views.setTextViewText(R.id.title, data.titleOf(next))
    views.setViewVisibility(R.id.leave, View.VISIBLE)
    views.setTextViewText(
        R.id.leave,
        when {
            next.travelMinutes > 0 -> "Leave ${block.leave.blockTime()}"
            next.setupMinutes > 0 -> "Set up ${block.arrive.blockTime()}"
            else -> "Start ${block.start.blockTime()}"
        },
    )
    val onlyStart = next.travelMinutes + next.setupMinutes == 0
    views.setTextViewText(R.id.detail, listOf(if (onlyStart) "Finish ${block.end.blockTime()}" else play, next.venue).filter { it.isNotBlank() }.joinToString(", "))
    views.setOnClickPendingIntent(android.R.id.background, MainActivity.openAt(context, Routes.booking(next.id)))
    ahead.drop(1).take(maxOf(rows, 0)).forEach { views.addView(R.id.rows, row(context, data, it, today)) }
    return views
}

private fun row(context: Context, data: HarpyData, booking: Booking, today: Long) = RemoteViews(context.packageName, R.layout.widget_row).apply {
    setTextViewText(R.id.row_title, data.titleOf(booking))
    val enquiry = booking.status == BookingStatus.ENQUIRY
    setTextViewText(R.id.row_detail, "${booking.date.asShortDate(today)}, ${booking.startMinute.asTime()}" + if (enquiry) ", enquiry" else "")
    setImageViewResource(R.id.bead, if (enquiry) R.drawable.bead_open else R.drawable.bead)
    setInt(R.id.bead, "setColorFilter", HeroTypes.of(booking.type).toArgb())
    setOnClickPendingIntent(R.id.row, MainActivity.openAt(context, Routes.booking(booking.id)))
}
