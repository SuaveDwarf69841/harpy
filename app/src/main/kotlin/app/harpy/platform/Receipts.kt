package app.harpy.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.Size
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Where receipt photos live. Expense.receiptFile holds a file name inside this folder. A PDF is kept
 * as a picture of its pages, so every receipt can be shown and exported the same way. One that was
 * added on the website is still a PDF, and [load] draws it.
 */
object Receipts {
    /** Long enough to read the small print on a till receipt, small enough to email a year of them. */
    private const val LONGEST_SIDE = 2000
    private const val JPEG_QUALITY = 80

    /** The first pages of an invoice hold the price. Very tall pictures can't be shown on every phone. */
    private const val PDF_PAGES = 3
    private const val PDF_PAGE_WIDTH = 1400

    fun dir(context: Context): File = File(context.filesDir, "receipts").apply { mkdirs() }
    fun file(context: Context, name: String): File = File(dir(context), name)

    fun newName(): String = "receipt-${UUID.randomUUID()}.jpg"

    /** Keeps an upright JPEG copy of the picture or PDF at [source]. Returns its file name, or null if it can't be read. */
    suspend fun import(context: Context, source: Uri): String? = withContext(Dispatchers.IO) {
        val target = file(context, newName())
        try {
            val picture = if (isPdf(context, source)) pagesOf(context, source, PDF_PAGE_WIDTH) else decode(ImageDecoder.createSource(context.contentResolver, source)) { LONGEST_SIDE.toFloat() / maxOf(it.width, it.height) }
            val written = target.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            if (written) target.name else null.also { target.delete() }
        } catch (_: IOException) {
            target.delete()
            null
        } catch (_: RuntimeException) {
            // Another app hands over the file, and its own failures arrive here as anything at all. A PDF with a password does too.
            target.delete()
            null
        }
    }

    /** The saved picture, with its shorter side scaled down to [shortestSide]. Null if the file is missing or damaged. */
    suspend fun load(context: Context, name: String, shortestSide: Int): Bitmap? = withContext(Dispatchers.IO) {
        try {
            // The website keeps a PDF as it is.
            if (name.endsWith(".pdf")) pagesOf(file(context, name), minOf(shortestSide, PDF_PAGE_WIDTH))
            else decode(ImageDecoder.createSource(file(context, name))) { shortestSide.toFloat() / minOf(it.width, it.height) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            // A PDF with a password.
            null
        }
    }

    suspend fun delete(context: Context, name: String): Unit = withContext(Dispatchers.IO) { file(context, name).delete() }

    /** ImageDecoder turns the picture the right way up by itself. */
    private fun decode(source: ImageDecoder.Source, scaleFor: (Size) -> Float): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        // Hardware bitmaps can't be compressed again.
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = scaleFor(info.size)
        if (scale < 1) decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        // JPEG has no transparency, and would turn a clear background black.
        decoder.setPostProcessor { canvas -> canvas.drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER); PixelFormat.OPAQUE }
    }

    /** Looks at the file itself, because some apps don't say what they are sharing. */
    private fun isPdf(context: Context, source: Uri): Boolean =
        context.contentResolver.openInputStream(source)?.use { input -> PDF_START.all { it.code == input.read() } } ?: false

    private fun pagesOf(context: Context, source: Uri, width: Int): Bitmap {
        // The renderer needs a real file, and what another app shares may only be a stream.
        val copy = File.createTempFile("receipt", ".pdf", context.cacheDir)
        try {
            context.contentResolver.openInputStream(source)?.use { input -> copy.outputStream().use(input::copyTo) }
            return pagesOf(copy, width)
        } finally {
            copy.delete()
        }
    }

    /** The first pages, one under the other. */
    private fun pagesOf(file: File, width: Int): Bitmap = SheetFiles.openPdf(file).use { pdf ->
        val pages = (0 until minOf(pdf.pageCount, PDF_PAGES)).map { i ->
            pdf.openPage(i).use { page ->
                val height = (width.toLong() * page.height / page.width).coerceIn(1, width * 2L).toInt()
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                }
            }
        }
        if (pages.isEmpty()) throw IOException("This PDF has no pages")
        pages.singleOrNull() ?: Bitmap.createBitmap(width, pages.sumOf { it.height }, Bitmap.Config.ARGB_8888).also { all ->
            val canvas = Canvas(all)
            var top = 0f
            pages.forEach { page -> canvas.drawBitmap(page, 0f, top, null); top += page.height }
        }
    }

    private const val PDF_START = "%PDF"
}
