package app.harpy.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where sheet music lives. Sheet.file holds a file name inside this folder: a PDF, or a photo of one page. */
object SheetFiles {
    /** Enough for a page of music to fill a large tablet sharply. */
    private const val LONGEST_SIDE = 2800
    private const val JPEG_QUALITY = 85

    sealed interface Import
    data class Added(val file: String, val pages: Int) : Import
    enum class Failed(val message: String) : Import {
        LOCKED("This PDF needs a password. Save a copy without one, then add that."),
        UNREADABLE("This file can't be opened. Choose a PDF or a photo."),
    }

    fun dir(context: Context): File = File(context.filesDir, "sheets").apply { mkdirs() }
    fun file(context: Context, name: String): File = File(dir(context), name)
    fun newPhotoName(): String = "sheet-${UUID.randomUUID()}.jpg"
    fun isPdf(name: String): Boolean = name.endsWith(".pdf")

    /** Keeps a copy of the PDF or picture at [source], so it still opens when the original is gone. */
    suspend fun import(context: Context, source: Uri): Import = withContext(Dispatchers.IO) {
        try {
            if (startsLikePdf(context, source)) importPdf(context, source) else importPhoto(context, source)
        } catch (_: IOException) {
            Failed.UNREADABLE
        } catch (_: SecurityException) {
            Failed.UNREADABLE
        }
    }

    private fun startsLikePdf(context: Context, source: Uri): Boolean {
        val start = ByteArray(1024)
        val length = context.contentResolver.openInputStream(source)?.use { it.read(start) } ?: throw IOException("Nothing at $source")
        // The marker can come after a few stray bytes.
        return length > 0 && "%PDF" in String(start, 0, length, Charsets.ISO_8859_1)
    }

    private fun importPdf(context: Context, source: Uri): Import {
        val target = file(context, "sheet-${UUID.randomUUID()}.pdf")
        var pages = 0
        try {
            context.contentResolver.openInputStream(source)?.use { from -> target.outputStream().use { from.copyTo(it) } }
            pages = openPdf(target).use { it.pageCount }
        } catch (_: SecurityException) {
            // How Android says that a PDF is locked with a password.
            return Failed.LOCKED
        } finally {
            if (pages == 0) target.delete()
        }
        return if (pages > 0) Added(target.name, pages) else Failed.UNREADABLE
    }

    private fun importPhoto(context: Context, source: Uri): Import {
        val target = file(context, newPhotoName())
        var written = false
        try {
            val picture = decodePhoto(ImageDecoder.createSource(context.contentResolver, source), LONGEST_SIDE, LONGEST_SIDE)
            written = target.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        } finally {
            if (!written) target.delete()
        }
        return if (written) Added(target.name, 1) else Failed.UNREADABLE
    }

    /** Deletes these files with everything pencilled on them. */
    suspend fun delete(context: Context, names: List<String>): Unit = withContext(Dispatchers.IO) {
        dir(context).listFiles().orEmpty().filter { file -> names.any { file.name == it || file.name.startsWith("$it.") } }.forEach { it.delete() }
    }

    /**
     * Marks are kept in files like "sheet.pdf.0.7.marks", for page 0. Each save takes the next number
     * and then removes the one before, because a backup may be reading the folder: no file here ever
     * changes once it has its name.
     */
    private fun marksFiles(context: Context, name: String, page: Int): List<Pair<Int, File>> =
        dir(context).listFiles().orEmpty().mapNotNull { file ->
            val number = file.name.removeSurrounding("$name.$page.", ".marks").takeIf { it != file.name }?.toIntOrNull()
            number?.let { it to file }
        }.sortedByDescending { it.first }

    /** What was pencilled on a page, as the text given to [saveMarks]. Empty if nothing was. */
    suspend fun loadMarks(context: Context, name: String, page: Int): String = withContext(Dispatchers.IO) {
        try { marksFiles(context, name, page).firstOrNull()?.second?.readText().orEmpty() } catch (_: IOException) { "" }
    }

    suspend fun saveMarks(context: Context, name: String, page: Int, marks: String): Unit = savingMarks.withLock {
        withContext(Dispatchers.IO) {
            val old = marksFiles(context, name, page)
            if (marks.isNotEmpty()) {
                // Given its real name only once it is whole, so a flat battery can't leave half a file.
                val fresh = file(context, "$name.$page.new")
                fresh.writeText(marks)
                fresh.renameTo(file(context, "$name.$page.${(old.firstOrNull()?.first ?: 0) + 1}.marks"))
            }
            old.forEach { (_, file) -> file.delete() }
        }
    }

    /** Strokes come faster than files are written. One at a time and in order, so the last one is what stays. */
    private val savingMarks = Mutex()

    /** Closing the renderer closes the file too. */
    internal fun openPdf(file: File): PdfRenderer {
        val input = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return try {
            PdfRenderer(input)
        } catch (e: IOException) {
            input.close()
            throw e
        } catch (e: SecurityException) {
            input.close()
            throw e
        }
    }

    /** The picture the right way up, made smaller if need be to fit inside [width] by [height]. */
    internal fun decodePhoto(source: ImageDecoder.Source, width: Int, height: Int): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = minOf(width.toFloat() / info.size.width, height.toFloat() / info.size.height)
        if (scale < 1) decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        decoder.setPostProcessor { canvas -> canvas.drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER); PixelFormat.OPAQUE }
    }
}
