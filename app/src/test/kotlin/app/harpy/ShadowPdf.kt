package app.harpy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Resetter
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
        /**
         * FileProvider remembers where the first test kept its files, but every test has its own folder.
         * Not about PDFs, but a shadow is the one place Robolectric offers to clean up after every test.
         */
        @JvmStatic @Resetter
        fun forgetFileProviderFolders() {
            val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
            synchronized(cache) { cache.clear() }
        }

        private const val SCALE = 2
        private val pages = mutableListOf<Bitmap>()

        /** The page's canvas borrows these canvases' memory, so they must never be collected. */
        private val canvases = mutableListOf<Canvas>()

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
    @Implementation fun writeTo(out: OutputStream) = out.write("%PDF".toByteArray())
}
