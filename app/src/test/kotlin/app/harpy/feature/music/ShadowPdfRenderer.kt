package app.harpy.feature.music

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Robolectric can't read PDFs, so this makes up pages of music. The stand-in file is text, such as
 * "%PDF pages=3", or "%PDF locked". Each page is A4, with its number at the top and wide blank margins.
 */
@Implements(PdfRenderer::class)
class ShadowPdfRenderer {
    private var pages = 0

    @Suppress("TestFunctionName")
    @Implementation
    fun __constructor__(input: ParcelFileDescriptor) {
        val text = FileInputStream(input.fileDescriptor).use { it.readBytes().decodeToString() }
        if ("locked" in text) throw SecurityException("password required")
        pages = Regex("pages=(\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: throw IOException("not a PDF")
    }

    @Implementation fun getPageCount(): Int = pages
    @Implementation fun openPage(index: Int): PdfRenderer.Page = Shadow.newInstanceOf(PdfRenderer.Page::class.java).also { Shadow.extract<Page>(it).index = index }
    @Implementation fun close() = Unit
    @Implementation fun finalize() = Unit

    @Implements(PdfRenderer.Page::class)
    class Page {
        var index = 0
        @Implementation fun getWidth(): Int = WIDTH
        @Implementation fun getHeight(): Int = HEIGHT
        @Implementation fun close() = Unit
        @Implementation fun finalize() = Unit

        @Implementation fun render(target: Bitmap, clip: Rect?, transform: Matrix?, mode: Int) {
            val canvas = Canvas(target)
            // Without a transform, Android stretches the page over the whole picture.
            if (transform != null) canvas.concat(transform) else canvas.scale(target.width.toFloat() / WIDTH, target.height.toFloat() / HEIGHT)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 26f }
            canvas.drawText("Page ${index + 1}", LEFT, 100f, ink)
            for (staff in 0 until 9) {
                val top = 130f + staff * 72
                ink.strokeWidth = 0.8f
                for (line in 0 until 5) canvas.drawLine(LEFT, top + line * 6, WIDTH - LEFT, top + line * 6, ink)
                for (note in 0 until 16) {
                    val x = LEFT + 24 + note * 26
                    val y = top + 24 - ((note * 5 + staff * 3 + index) % 9) * 3
                    canvas.drawOval(x - 4, y - 3, x + 4, y + 3, ink)
                    canvas.drawLine(x + 3.6f, y, x + 3.6f, y - 20, ink)
                }
            }
        }
    }

    companion object {
        const val WIDTH = 595
        const val HEIGHT = 842
        const val LEFT = 70f
    }
}

fun fakePdf(folder: File, text: String): Uri = Uri.fromFile(File(folder, "music-${System.nanoTime()}.pdf").apply { writeText("%PDF $text") })
