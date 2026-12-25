package app.harpy.feature.tax

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream

/*
 * Android writes every picture in a PDF without the compression that photos need, which would make
 * a receipt about ten times bigger. So a page with a photo is drawn with a stand-in: a blank picture,
 * one pixel high and as wide as standInWidth says. The JPEGs then go on the end of the file in place
 * of the stand-ins, exactly as they were saved. Adding changes on the end is a normal part of PDF.
 */

/** A photo that a PDF can hold as it is. [colors] is 3, or 1 when it is black and white. */
class Jpeg(val file: File, val length: Long, val width: Int, val height: Int, val colors: Int)

/** No two photos share a width, so each stand-in can be told apart. */
internal fun standInWidth(photo: Int): Int = photo + 2

/** Null when [file] is missing, damaged, or something other than an ordinary JPEG. */
fun readJpeg(file: File): Jpeg? = try {
    DataInputStream(file.inputStream().buffered()).use { it.readJpeg(file) }
} catch (_: IOException) {
    null
}

private fun DataInputStream.readJpeg(file: File): Jpeg? {
    if (readUnsignedShort() != 0xFFD8) return null
    while (true) {
        if (readUnsignedByte() != 0xFF) return null
        var marker = readUnsignedByte()
        while (marker == 0xFF) marker = readUnsignedByte()
        val length = readUnsignedShort() - 2
        if (length < 0 || marker == 0xD9 || marker == 0xDA) return null
        // C0 to C2 are the kinds every PDF reader takes. The other kinds are rare.
        if (marker in 0xC0..0xC2) {
            val bits = readUnsignedByte()
            val height = readUnsignedShort()
            val width = readUnsignedShort()
            val colors = readUnsignedByte()
            return Jpeg(file, file.length(), width, height, colors).takeIf { bits == 8 && width > 0 && height > 0 && (colors == 1 || colors == 3) }
        }
        skipFully(length)
    }
}

private fun DataInputStream.skipFully(count: Int) {
    var left = count
    while (left > 0) {
        val skipped = skipBytes(left)
        if (skipped <= 0) throw EOFException()
        left -= skipped
    }
}

/** A finished PDF. The photos are only read as it is written, because a year of them wouldn't fit in memory. */
class TaxPdf private constructor(private val pages: ByteArray, private val photos: Map<Int, Jpeg>, private val trailer: String, private val oldTable: Int) {

    constructor(pages: ByteArray) : this(pages, emptyMap(), "", 0)

    fun writeTo(out: OutputStream) {
        out.write(pages)
        if (photos.isEmpty()) return
        var position = pages.size.toLong()
        fun text(value: String) = value.toByteArray(Charsets.ISO_8859_1).let { out.write(it); position += it.size }
        val table = StringBuilder("xref\n")
        photos.toSortedMap().forEach { (number, photo) ->
            text("\n")
            // A line of the table is 20 characters, and the last two are a space and a new line.
            table.append("$number 1\n${"$position".padStart(10, '0')} 00000 n \n")
            val color = if (photo.colors == 1) "/DeviceGray" else "/DeviceRGB"
            text("$number 0 obj\n<</Type /XObject\n/Subtype /Image\n/Width ${photo.width}\n/Height ${photo.height}\n/ColorSpace $color\n/BitsPerComponent 8\n/Filter /DCTDecode\n/Length ${photo.length}>> stream\n")
            val copied = photo.file.inputStream().use { it.copyTo(out) }
            if (copied != photo.length) throw IOException("${photo.file.name} changed while it was being copied")
            position += copied
            text("\nendstream\nendobj")
        }
        text("\n")
        val start = position
        text("${table}trailer\n<<$trailer\n/Prev $oldTable>>\nstartxref\n$start\n%%EOF\n")
    }

    companion object {
        private val IMAGE = Regex("/Subtype\\s*/Image\\b")
        private val WIDTH = Regex("/Width (\\d+)")
        private val HEIGHT = Regex("/Height (\\d+)")
        private val END = Regex("startxref\\s+(\\d+)\\s+%%EOF\\s*$")
        private val TRAILER = Regex("trailer\\s*<<(.*?)>>\\s*startxref", RegexOption.DOT_MATCHES_ALL)

        /** An object's description is at its start, and an image's is far shorter than this. */
        private const val HEADER = 500

        /**
         * Puts [photos] in place of their stand-ins. Null when the PDF isn't laid out the way it is
         * expected to be, so that a newer Android can't lead to a file with receipts missing.
         */
        fun withPhotos(pages: ByteArray, photos: List<Jpeg>): TaxPdf? {
            if (photos.isEmpty()) return TaxPdf(pages)
            // One character for each byte, so a place in the text is the same place in the file.
            val text = String(pages, Charsets.ISO_8859_1)
            val oldTable = END.find(text, maxOf(0, text.length - 100))?.groupValues?.get(1)?.toIntOrNull() ?: return null
            val trailer = TRAILER.find(text, oldTable.coerceIn(0, text.length))?.groupValues?.get(1)?.takeIf { "/Prev" !in it } ?: return null
            val places = objects(text, oldTable) ?: return null
            val swaps = mutableMapOf<Int, Jpeg>()
            val found = mutableSetOf<Int>()
            places.forEach { (number, place) ->
                val header = text.substring(place, minOf(place + HEADER, text.length)).substringBefore("stream").substringBefore("endobj")
                if (!header.startsWith("$number 0 obj")) return null
                if (!IMAGE.containsMatchIn(header) || HEIGHT.find(header)?.groupValues?.get(1) != "1") return@forEach
                val photo = (WIDTH.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 0) - standInWidth(0)
                swaps[number] = photos.getOrNull(photo) ?: return@forEach
                found += photo
            }
            return if (found.size == photos.size) TaxPdf(pages, swaps, trailer, oldTable) else null
        }

        /** Where each object starts, from the table at the end of the file. */
        private fun objects(text: String, table: Int): Map<Int, Int>? {
            if (!text.startsWith("xref", table)) return null
            val lines = text.substring(table, text.indexOf("trailer", table)).lines().drop(1).map { it.trim() }.filter { it.isNotEmpty() }
            val found = mutableMapOf<Int, Int>()
            var next = 0
            lines.forEach { line ->
                val parts = line.split(' ')
                when {
                    parts.size == 2 -> next = parts[0].toIntOrNull() ?: return null
                    parts.size == 3 -> { if (parts[2] == "n") found[next] = parts[0].toIntOrNull()?.takeIf { it < text.length } ?: return null; next++ }
                    else -> return null
                }
            }
            return found
        }
    }
}
