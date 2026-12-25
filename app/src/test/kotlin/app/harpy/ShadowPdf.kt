package app.harpy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.OutputStream

/**
 * Robolectric has no PDF engine, so this draws each page on a bitmap instead. The layout is the
 * real one and can be looked at, but the bytes written are only a stand-in for a PDF. Turned on for
 * every test in robolectric.properties.
 */
@Implements(PdfDocument::class)
class ShadowPdf {
    companion object {
        private const val SCALE = 2
        private const val STAND_IN = "%PDF"
        private val pages = mutableListOf<Bitmap>()

        /** The page's canvas borrows these canvases' memory, so they must never be collected. */
        private val canvases = mutableListOf<Canvas>()

        /** What the next documents are written as, for tests that need a real one. */
        var written: ByteArray = STAND_IN.toByteArray()

        /** The last document's page sizes, such as "595x842". */
        val sizes: List<String> get() = pages.map { "${it.width / SCALE}x${it.height / SCALE}" }

        /** Saves the last document's pages to app/build/screenshots and returns how many there were. */
        fun savePages(name: String): Int {
            File("build/screenshots").mkdirs()
            pages.forEachIndexed { i, page -> File("build/screenshots/$name-${i + 1}.png").outputStream().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            return pages.size
        }

        @JvmStatic @Implementation
        fun nativeStartPage(document: Long, width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int): Long {
            val page = Bitmap.createBitmap(width * SCALE, height * SCALE, Bitmap.Config.ARGB_8888).also { pages += it }
            val canvas = Canvas(page).also { canvases += it }
            canvas.drawColor(Color.WHITE)
            canvas.scale(SCALE.toFloat(), SCALE.toFloat())
            return ReflectionHelpers.callInstanceMethod(canvas, "getNativeCanvasWrapper")
        }
    }

    @Implementation fun nativeCreateDocument(): Long = 1L.also { pages.clear() }
    @Implementation fun nativeFinishPage(document: Long) = Unit
    @Implementation fun nativeClose(document: Long) = Unit
    @Implementation fun writeTo(out: OutputStream) = out.write(written)
}
