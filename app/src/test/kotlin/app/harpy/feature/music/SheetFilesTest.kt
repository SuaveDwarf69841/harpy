package app.harpy.feature.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.test.core.app.ApplicationProvider
import app.harpy.platform.SheetFiles
import app.harpy.platform.SheetPages
import app.harpy.platform.inkRegion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowPdfRenderer::class, ShadowPdfRenderer.Page::class])
class SheetFilesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val folder = SheetFiles.dir(context)

    @Before fun empty() = folder.listFiles()!!.forEach { it.delete() }

    private fun photo(width: Int, height: Int): Uri {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(Color.WHITE); drawCircle(width / 2f, height / 2f, width / 4f, Paint()) }
        return Uri.fromFile(File(context.cacheDir, "photo.jpg").apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) } })
    }

    @Test fun keepsItsOwnCopies() = runBlocking {
        val pdf = SheetFiles.import(context, fakePdf(context.cacheDir, "pages=3")) as SheetFiles.Added
        assertEquals(3, pdf.pages)
        val photo = SheetFiles.import(context, photo(3000, 4000)) as SheetFiles.Added
        assertEquals(1, photo.pages)
        assertEquals(setOf(pdf.file, photo.file), folder.list()!!.toSet())
        SheetPages(context).use { pages ->
            assertEquals("no bigger than is useful", 2100 to 2800, pages.load(photo.file, 0, 9000, 9000, true)!!.picture.let { it.width to it.height })
            assertNull(pages.load(pdf.file, 3, 500, 500, true))
            assertNull(pages.load("gone.pdf", 0, 500, 500, true))
            assertNull(pages.load("gone.jpg", 0, 500, 500, true))
        }
    }

    @Test fun badFilesSayWhyAndLeaveNothingBehind() = runBlocking {
        assertEquals(SheetFiles.Failed.LOCKED, SheetFiles.import(context, fakePdf(context.cacheDir, "locked")))
        assertEquals(SheetFiles.Failed.UNREADABLE, SheetFiles.import(context, fakePdf(context.cacheDir, "torn")))
        assertEquals(SheetFiles.Failed.UNREADABLE, SheetFiles.import(context, Uri.fromFile(File(context.cacheDir, "a.txt").apply { writeText("hello") })))
        assertEquals(SheetFiles.Failed.UNREADABLE, SheetFiles.import(context, Uri.fromFile(File(context.cacheDir, "gone.pdf"))))
        assertEquals(emptyList<String>(), folder.list()!!.toList())
    }

    @Test fun trimmingMakesTheMusicBiggerAndLosesNone() = runBlocking {
        val pdf = SheetFiles.import(context, fakePdf(context.cacheDir, "pages=2")) as SheetFiles.Added
        SheetPages(context).use { pages ->
            val whole = pages.load(pdf.file, 0, 1000, 100_000, trim = false)!!
            val trimmed = pages.load(pdf.file, 0, 1000, 100_000, trim = true)!!
            assertEquals(1000, whole.picture.width)
            assertEquals(1000, trimmed.picture.width)
            assertEquals(1000 * 842 / 595, whole.picture.height)
            val left = ShadowPdfRenderer.LEFT / ShadowPdfRenderer.WIDTH
            assertTrue("${trimmed.region}", trimmed.region.left in left - 0.04f..left && trimmed.region.right in 1 - left..1 - left + 0.04f)
            assertTrue("${trimmed.region}", trimmed.region.top > 0.05f && trimmed.region.bottom < 0.95f)
        }
    }

    @Test fun aBlankPageIsShownWhole() {
        assertEquals(RectF(0f, 0f, 1f, 1f), inkRegion(IntArray(100) { Color.WHITE }, 10, 10))
        val corner = inkRegion(IntArray(10_000) { if (it == 0) Color.BLACK else Color.WHITE }, 100, 100)
        assertEquals(RectF(0f, 0f, 0.03f, 0.03f), corner)
    }

    @Test fun marksComeBackAndGoWithTheirFile() = runBlocking {
        val pdf = SheetFiles.import(context, fakePdf(context.cacheDir, "pages=12")) as SheetFiles.Added
        val marks = listOf(Mark(Pen.RED, listOf(0.1f, 0.2f, 0.3f, 0.4f)))
        SheetFiles.saveMarks(context, pdf.file, 1, marks.asText())
        SheetFiles.saveMarks(context, pdf.file, 11, marks.asText())
        assertEquals(marks, readMarks(SheetFiles.loadMarks(context, pdf.file, 1)))
        assertEquals("", SheetFiles.loadMarks(context, pdf.file, 0))
        SheetFiles.saveMarks(context, pdf.file, 1, (marks + marks).asText())
        assertEquals(2, readMarks(SheetFiles.loadMarks(context, pdf.file, 1)).size)
        assertEquals("a new name each time, for the backup", setOf(pdf.file, "${pdf.file}.11.1.marks", "${pdf.file}.1.2.marks"), folder.list()!!.toSet())
        SheetFiles.saveMarks(context, pdf.file, 1, "")
        assertEquals(setOf(pdf.file, "${pdf.file}.11.1.marks"), folder.list()!!.toSet())
        assertEquals("damaged marks don't stop the music", emptyList<Mark>(), readMarks("[{\"pen\":"))
        SheetFiles.delete(context, listOf(pdf.file))
        assertEquals(emptyList<String>(), folder.list()!!.toList())
    }

    @Test fun marksStayOnTheirNote() {
        val whole = PageMap(Rect(0f, 0f, 1000f, 1400f), RectF(0f, 0f, 1f, 1f))
        val trimmed = PageMap(Rect(0f, -300f, 2000f, 2500f), RectF(0.1f, 0.2f, 0.9f, 0.9f))
        val note = whole.toPage(Offset(500f, 700f))
        assertEquals(Offset(0.5f, 0.5f), note)
        val there = trimmed.toScreen(note.x, note.y)
        assertEquals(note.x, trimmed.toPage(there).x, 0.0001f)
        assertEquals(note.y, trimmed.toPage(there).y, 0.0001f)
        val line = Mark(Pen.BLUE, listOf(0.2f, 0.5f, 0.8f, 0.5f))
        assertEquals("between its two points", emptyList<Mark>(), listOf(line).rubbedOut(Offset(500f, 710f), 20f, whole))
        assertEquals(listOf(line), listOf(line).rubbedOut(Offset(500f, 760f), 20f, whole))
        assertEquals("a dot can be rubbed out", emptyList<Mark>(), listOf(Mark(Pen.RED, listOf(0.5f, 0.5f))).rubbedOut(Offset(505f, 705f), 20f, whole))
    }

    @Test fun pagesFillTheStand() {
        fun Rect.rounded() = listOf(left, top, right, bottom).map { it.roundToInt() }
        assertEquals(listOf(0, 0, 1000, 1400), placeOnStand(500, 700, Size(1000f, 2000f), fillWidth = false, part = 0).rounded())
        assertEquals(listOf(250, 0, 750, 700), placeOnStand(1000, 1400, Size(1000f, 700f), fillWidth = false, part = 0).rounded())
        assertEquals("the last part ends at the foot", 700f, placeOnStand(1000, 1400, Size(1000f, 700f), fillWidth = true, part = 2).bottom, 0.5f)
    }
}
