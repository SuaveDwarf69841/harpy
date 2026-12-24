package app.harpy

import android.os.Looper
import androidx.core.view.WindowCompat
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class OpeningTest {
    /** The opening screen, the welcome and Home are all dark green at the top, even in the light theme. */
    @Test fun theClockStaysPaleFromOpeningToWelcome() {
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            val window = controller.setup().get().window
            repeat(40) {
                assertFalse("dark icons on dark green", WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars)
                Thread.sleep(20)
                shadowOf(Looper.getMainLooper()).idle()
            }
        }
    }
}
