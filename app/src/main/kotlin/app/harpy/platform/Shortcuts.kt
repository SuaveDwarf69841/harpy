package app.harpy.platform

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.harpy.MainActivity
import app.harpy.R
import app.harpy.ui.Routes

/** What a long press on Harpy's icon offers. Most phones show four at most, with the first nearest the icon. */
object Shortcuts {
    private class Shortcut(val id: String, val label: String, @param:DrawableRes val icon: Int, val route: String)

    private val ALL = listOf(
        Shortcut("booking", "New booking", R.drawable.shortcut_booking, Routes.editBooking()),
        Shortcut("expense", "New expense", R.drawable.shortcut_expense, Routes.editExpense()),
        Shortcut("invoice", "New invoice", R.drawable.shortcut_invoice, Routes.editInvoice()),
        Shortcut("timer", "Time my practice", R.drawable.shortcut_timer, Routes.HOME_HOURS),
    )

    val ROUTES = ALL.map { it.route }

    /** Made here rather than in a file, because a file would need the app's id, which isn't the same in a test build. */
    fun set(context: Context) {
        ShortcutManagerCompat.setDynamicShortcuts(
            context,
            ALL.mapIndexed { i, shortcut ->
                ShortcutInfoCompat.Builder(context, shortcut.id).setShortLabel(shortcut.label).setRank(i)
                    .setIcon(IconCompat.createWithResource(context, shortcut.icon)).setIntent(MainActivity.intentFor(context, shortcut.route)).build()
            },
        )
    }
}
