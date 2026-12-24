package app.harpy.feature.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.MainActivity
import app.harpy.R
import app.harpy.SampleData
import app.harpy.data.HarpyData
import app.harpy.insert
import app.harpy.ui.Routes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "xhdpi")
class NextUpWidgetTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val day: LocalDate = LocalDate.of(2027, 3, 3)
    private val data = SampleData.create(day.toEpochDay())

    /** Draws the widget as the home screen would, [width] dp wide and no taller than it has to be, and returns the words it shows. */
    private fun show(data: HarpyData, rows: Int, width: Int, name: String, now: LocalDateTime = day.atTime(9, 0)): List<String> {
        val view = widgetViews(context, data, rows, now).apply(context, FrameLayout(context))
        val scale = context.resources.displayMetrics.density
        val w = (width * scale).toInt()
        val h = (heightFor(rows, context.resources.configuration.fontScale) * scale).toInt()
        view.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        File("build/screenshots").mkdirs()
        File("build/screenshots/$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fun words(v: View): List<TextView> = when {
            v.visibility != View.VISIBLE -> emptyList()
            v is TextView -> listOf(v)
            v is ViewGroup -> (0 until v.childCount).flatMap { words(v.getChildAt(it)) }
            else -> emptyList()
        }
        words(view).forEach { text ->
            var bottom = text.bottom
            var parent = text.parent
            while (parent is View && parent !== view) { bottom += parent.top; parent = parent.parent }
            assertTrue("\"${text.text}\" runs off the bottom", bottom <= h && text.layout.height <= text.height)
        }
        return words(view).map { it.text.toString() }
    }

    @Test fun nextBookingThenTheRest() {
        assertEquals(
            listOf("Thu 4 Mar", "Wedding, Priya Nair", "Leave 1:30 pm", "Play 3:00 pm, Sandalford Estate"),
            show(data, 0, 250, "widget-small"),
        )
        assertEquals(
            listOf("Isla's lesson", "Sat 6 Mar, 4:00 pm", "Funeral", "Fri 12 Mar, 11:00 am, enquiry", "Christmas in the atrium", "Fri 12 Mar, 6:30 pm"),
            show(data, 3, 330, "widget-large").drop(4),
        )
    }

    @Test fun movesOnOnceABookingIsOver() {
        val wedding = day.plusDays(1)
        assertEquals("Wedding, Priya Nair", show(data, 0, 250, "widget-during", wedding.atTime(17, 0))[1])
        assertEquals(listOf("Sat 6 Mar", "Isla's lesson", "Start 4:00 pm", "Finish 4:45 pm"), show(data, 0, 250, "widget-lesson", wedding.atTime(17, 31)))
    }

    @Test fun nothingBooked() {
        assertEquals(listOf("Harpy", "No bookings coming up", "Tap to add one"), show(HarpyData(), 0, 250, "widget-empty"))
    }

    @Test fun fitsWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        (COMPACT..3).forEach { show(data, it, 250, "widget-large-text$it") }
    }

    @Test fun redrawnWhenRecordsChange() {
        val phone = shadowOf(AppWidgetManager.getInstance(context))
        NextUpWidget.refresh(context)
        val id = phone.createWidget(NextUpWidget::class.java, R.layout.widget_loading)
        assertEquals(listOf(id), NextUpWidget.idsOf(context).toList())
        fun waitFor(title: String) = assertTrue(
            (1..200).any {
                Thread.sleep(20)
                shadowOf(Looper.getMainLooper()).idle()
                phone.getViewFor(id).findViewById<TextView>(R.id.title)?.text.toString() == title
            },
        )
        waitFor("No bookings coming up")
        runBlocking { (context as HarpyApp).db.insert(SampleData.create()) }
        NextUpWidget.refresh(context)
        waitFor("Wedding, Priya Nair")
    }

    @Test fun tapsOpenOnlyKnownPlaces() {
        fun opened(route: String) = shadowOf(MainActivity.openAt(context, route)).savedIntent.getStringExtra(MainActivity.EXTRA_ROUTE)
        assertEquals("booking/1", opened(Routes.booking(1)))
        assertFalse(MainActivity.openAt(context, Routes.booking(1)) == MainActivity.openAt(context, Routes.booking(2)))
        assertTrue(MainActivity.accepts(Routes.booking(1)) && MainActivity.accepts(Routes.editBooking()))
        assertFalse(MainActivity.accepts(Routes.SETTINGS) || MainActivity.accepts("editBooking/12"))
    }
}
