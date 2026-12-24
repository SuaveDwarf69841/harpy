package app.harpy.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import app.harpy.MainActivity
import app.harpy.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ShortcutsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun eachOneOpensAScreenThatHarpyAccepts() {
        repeat(2) { Shortcuts.set(context) } // Done each time Harpy opens.
        val made = ShortcutManagerCompat.getDynamicShortcuts(context).sortedBy { it.rank }
        assertEquals(listOf("New booking", "New expense", "New invoice", "Time my practice"), made.map { "${it.shortLabel}" })
        made.forEach { shortcut ->
            val route = shortcut.intent.getStringExtra(MainActivity.EXTRA_ROUTE)
            assertTrue("$route", MainActivity.accepts(route!!))
            assertEquals(MainActivity::class.java.name, shortcut.intent.component?.className)
        }
    }

    @Test fun icons() {
        val icons = listOf(R.drawable.shortcut_booking, R.drawable.shortcut_expense, R.drawable.shortcut_invoice, R.drawable.shortcut_timer)
        val picture = Bitmap.createBitmap(icons.size * 220, 220, Bitmap.Config.ARGB_8888)
        icons.forEachIndexed { i, icon -> context.getDrawable(icon)!!.apply { setBounds(i * 220 + 10, 10, i * 220 + 210, 210) }.draw(Canvas(picture)) }
        File("build/screenshots").mkdirs()
        File("build/screenshots/shortcuts.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
