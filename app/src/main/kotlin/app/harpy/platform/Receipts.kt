package app.harpy.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where receipt photos live. Expense.receiptFile holds a file name inside this folder. */
object Receipts {
    /** Long enough to read the small print on a till receipt, small enough to email a year of them. */
    private const val LONGEST_SIDE = 2000
    private const val JPEG_QUALITY = 80

    fun dir(context: Context): File = File(context.filesDir, "receipts").apply { mkdirs() }
    fun file(context: Context, name: String): File = File(dir(context), name)

    fun newName(): String = "receipt-${UUID.randomUUID()}.jpg"

    /** Keeps an upright, smaller JPEG copy of the picture at [source]. Returns its file name, or null if it can't be read. */
    suspend fun import(context: Context, source: Uri): String? = withContext(Dispatchers.IO) {
        val target = file(context, newName())
        try {
            val picture = decode(ImageDecoder.createSource(context.contentResolver, source), LONGEST_SIDE)
            val written = target.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            if (written) target.name else null.also { target.delete() }
        } catch (_: IOException) {
            target.delete()
            null
        } catch (_: SecurityException) {
            target.delete()
            null
        }
    }

    /** The saved picture, scaled so neither side is longer than [longestSide]. Null if the file is missing or damaged. */
    suspend fun load(context: Context, name: String, longestSide: Int): Bitmap? = withContext(Dispatchers.IO) {
        try {
            decode(ImageDecoder.createSource(file(context, name)), longestSide)
        } catch (_: IOException) {
            null
        }
    }

    suspend fun delete(context: Context, name: String): Unit = withContext(Dispatchers.IO) { file(context, name).delete() }

    /** ImageDecoder turns the picture the right way up by itself. */
    private fun decode(source: ImageDecoder.Source, longestSide: Int): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        // Hardware bitmaps can't be compressed again.
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = longestSide.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1) decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        // JPEG has no transparency, and would turn a clear background black.
        decoder.setPostProcessor { canvas -> canvas.drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER); PixelFormat.OPAQUE }
    }
}
