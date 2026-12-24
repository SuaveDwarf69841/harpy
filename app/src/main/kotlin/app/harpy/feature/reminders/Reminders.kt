package app.harpy.feature.reminders

import android.content.Context
import app.harpy.data.HarpyData
import app.harpy.data.Settings

/** Something the harpist should deal with. Home lists these, and the daily notification uses them too. */
data class Attention(val title: String, val detail: String, val route: String, val urgent: Boolean = false)

object Reminders {
    /** Called on app start and whenever settings are saved. Schedules or cancels the daily check. */
    fun sync(context: Context, settings: Settings) {
        // Built by the reminders feature.
    }

    /** Pure, so it can be tested without a phone. Most pressing first. */
    fun attention(data: HarpyData, today: Long): List<Attention> = emptyList()
}
