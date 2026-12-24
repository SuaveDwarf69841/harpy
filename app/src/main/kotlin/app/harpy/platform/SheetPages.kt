package app.harpy.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A page ready to draw. [region] is the part of the whole page it shows, from 0 to 1 each way. */
class SheetPage(val picture: Bitmap, val region: RectF)

/** Draws pages of sheet music. Keeps the last PDF open, because opening one is slow, so close this when done. */
class SheetPages(private val context: Context) : AutoCloseable {
    // Android can only draw one PDF page at a time.
    private val lock = ReentrantLock()
    private var openName: String? = null
    private var openPdf: PdfRenderer? = null
    @Volatile private var closed = false

    /**
     * The page scaled to fit inside [width] by [height] pixels. [trim] leaves out the blank margins
     * of a PDF, so the music is bigger. Null if the file is missing or damaged.
     */
    suspend fun load(name: String, page: Int, width: Int, height: Int, trim: Boolean): SheetPage? = withContext(Dispatchers.IO) {
        val result = lock.withLock {
            try {
                if (SheetFiles.isPdf(name)) drawPdf(name, page, width, height, trim) else drawPhoto(name, width, height)
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
        if (closed) close()
        result
    }

    private fun drawPhoto(name: String, width: Int, height: Int): SheetPage {
        val limit = sqrt(MOST_PIXELS.toDouble()).toInt() * 2
        val picture = SheetFiles.decodePhoto(ImageDecoder.createSource(SheetFiles.file(context, name)), minOf(width, limit), minOf(height, limit))
        return SheetPage(picture, RectF(0f, 0f, 1f, 1f))
    }

    private fun drawPdf(name: String, index: Int, width: Int, height: Int, trim: Boolean): SheetPage? {
        val pdf = pdf(name)
        if (index !in 0 until pdf.pageCount) return null
        return pdf.openPage(index).use { page ->
            val region = if (trim) inkRegion(page) else RectF(0f, 0f, 1f, 1f)
            SheetPage(draw(page, region, width, height), region)
        }
    }

    private fun pdf(name: String): PdfRenderer {
        openPdf?.let { if (openName == name) return it }
        shut()
        return SheetFiles.openPdf(SheetFiles.file(context, name)).also { openPdf = it; openName = name }
    }

    private fun draw(page: PdfRenderer.Page, region: RectF, width: Int, height: Int): Bitmap {
        val shownWidth = page.width * region.width()
        val shownHeight = page.height * region.height()
        val scale = minOf(width / shownWidth, height / shownHeight, sqrt(MOST_PIXELS / (shownWidth * shownHeight)))
        val bitmap = Bitmap.createBitmap(maxOf(1, (shownWidth * scale).toInt()), maxOf(1, (shownHeight * scale).toInt()), Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        // From the page's own units, 72 to the inch, to pixels.
        val matrix = Matrix().apply { setTranslate(-region.left * page.width, -region.top * page.height); postScale(scale, scale) }
        page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }

    /** Finds the margins on a small copy, which is quick and too coarse to notice specks of dust from a scanner. */
    private fun inkRegion(page: PdfRenderer.Page): RectF {
        val small = draw(page, RectF(0f, 0f, 1f, 1f), 200, 400)
        val pixels = IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
        return inkRegion(pixels, small.width, small.height).also { small.recycle() }
    }

    private fun shut() {
        openPdf?.close()
        openPdf = null
        openName = null
    }

    /** If a page is being drawn right now, whatever is drawing it closes up afterwards. */
    override fun close() {
        closed = true
        if (lock.tryLock()) try { shut() } finally { lock.unlock() }
    }

    private companion object { const val MOST_PIXELS = 7_000_000f }
}

/**
 * The part of a page with anything printed on it, with a little room left around it, as fractions of
 * the page. The whole page if it is blank.
 */
fun inkRegion(pixels: IntArray, width: Int, height: Int): RectF {
    var left = width
    var top = height
    var right = -1
    var bottom = -1
    for (y in 0 until height) for (x in 0 until width) {
        val pixel = pixels[y * width + x]
        // Thin staff lines come out as light grey on the small copy.
        if (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel) < 3 * 225) {
            left = minOf(left, x); right = maxOf(right, x); top = minOf(top, y); bottom = maxOf(bottom, y)
        }
    }
    if (right < 0) return RectF(0f, 0f, 1f, 1f)
    val room = width * 0.02f
    return RectF(
        ((left - room) / width).coerceAtLeast(0f), ((top - room) / height).coerceAtLeast(0f),
        ((right + 1 + room) / width).coerceAtMost(1f), ((bottom + 1 + room) / height).coerceAtMost(1f),
    )
}
