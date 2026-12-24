package app.harpy.feature.reminders

import android.content.Context
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.Settings
import kotlinx.coroutines.flow.conflate
import java.time.LocalTime

/** Something the harpist should deal with. Home lists these, and the daily notification draws on the same rules. */
data class Attention(val title: String, val detail: String, val route: String, val urgent: Boolean = false)

object Reminders {
    /** Called on app start and whenever settings are saved. Schedules or cancels the daily check. */
    fun sync(context: Context, settings: Settings) = ReminderSchedule.sync(context.applicationContext, settings)

    /**
     * Keeps the "time to leave" alert right as bookings and settings change. Never returns, so call
     * it last. The database reports a first change straight away, which sets the alert on app start.
     */
    suspend fun watch(context: Context, db: HarpyDb) {
        db.invalidationTracker.createFlow("bookings", "settings").conflate().collect { LeaveAlerts.schedule(context.applicationContext, db.load()) }
    }

    /** Most pressing first. The rules are in [needsAttention]; this only adds the time of day. */
    fun attention(data: HarpyData, today: Long): List<Attention> = data.needsAttention(today, minuteNow())
}

internal fun minuteNow(): Int = LocalTime.now().let { it.hour * 60 + it.minute }
