package app.harpy.feature.tax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** The two PDFs were written by the library that Android uses, as it was in 2020 and in 2025, with one stand-in on its first page and another on the next two. */
class PhotoPdfTest {
    @get:Rule val folder = TemporaryFolder()
    private val old = javaClass.getResource("/stand-ins-2020.pdf")!!.readBytes()
    private val pages = javaClass.getResource("/stand-ins-2025.pdf")!!.readBytes()

    /** The start of a JPEG, as far as its size. An APP0 block comes first, as it does from a camera. */
    private fun jpeg(name: String, width: Int, height: Int, colors: Int = 3, frame: Int = 0xC0): File {
        val bytes = listOf(0xFF, 0xD8, 0xFF, 0xE0, 0, 6, 1, 2, 3, 4, 0xFF, 0xFF, frame, 0, 8 + 3 * colors, 8, height shr 8, height and 255, width shr 8, width and 255, colors) + List(3 * colors) { 7 } + listOf(0xFF, 0xD9)
        return folder.newFile(name).apply { writeBytes(ByteArray(bytes.size) { bytes[it].toByte() }) }
    }

    @Test fun readsTheSizeOfAPhoto() {
        val photo = readJpeg(jpeg("a.jpg", 1_500, 2_000))!!
        assertEquals(listOf(1_500, 2_000, 3), listOf(photo.width, photo.height, photo.colors))
        assertEquals(1, readJpeg(jpeg("grey.jpg", 10, 20, colors = 1, frame = 0xC2))!!.colors)
        assertNull("a PDF would show these with the wrong colors", readJpeg(jpeg("print.jpg", 10, 20, colors = 4)))
        assertNull(readJpeg(jpeg("lossless.jpg", 10, 20, frame = 0xC3)))
        assertNull(readJpeg(File(folder.root, "missing.jpg")))
        assertNull(readJpeg(folder.newFile("empty.jpg")))
        assertNull(readJpeg(folder.newFile("text.jpg").apply { writeText("not a photo at all") }))
        assertNull(readJpeg(folder.newFile("cut.jpg").apply { writeBytes(jpeg("whole.jpg", 10, 20).readBytes().copyOf(9)) }))
    }

    @Test fun putsEachPhotoWhereItsStandInWas() = listOf(old, pages).forEachIndexed { i, pages ->
        val photos = listOf(jpeg("a$i.jpg", 1_500, 2_000), jpeg("b$i.jpg", 700, 2_900, colors = 1)).map { readJpeg(it)!! }
        val pdf = ByteArrayOutputStream().also { TaxPdf.withPhotos(pages, photos)!!.writeTo(it) }.toByteArray()
        val text = String(pdf, Charsets.ISO_8859_1)
        assertEquals("nothing already in the file moves", String(pages, Charsets.ISO_8859_1), text.take(pages.size))

        // Reads it back the way a PDF reader does, from the end.
        val table = Regex("startxref\\s+(\\d+)\\s+%%EOF\\s*$").find(text)!!.groupValues[1].toInt()
        val end = text.substring(table)
        assertTrue(end, end.startsWith("xref\n") && Regex("/Prev (\\d+)").find(end)!!.groupValues[1].toInt().let { text.startsWith("xref", it) } && "/Root" in end && "/Size" in end)
        val entries = Regex("(\\d+) 1\n(\\d{10}) 00000 n \n").findAll(end).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
        assertEquals(2, entries.size)
        entries.zip(photos).forEach { (entry, photo) ->
            val image = text.substring(entry.second)
            val stream = image.substringAfter(">> stream\n")
            assertTrue(image, image.startsWith("${entry.first} 0 obj\n"))
            assertTrue("/Width ${photo.width}\n" in image.substringBefore("stream") && "/Height ${photo.height}\n" in image.substringBefore("stream"))
            assertEquals(String(photo.file.readBytes(), Charsets.ISO_8859_1), stream.take(photo.length.toInt()))
            assertTrue(stream.drop(photo.length.toInt()).startsWith("\nendstream\nendobj\n"))
        }
    }

    @Test fun refusesAnythingItDoesNotKnow() {
        val photo = readJpeg(jpeg("a.jpg", 1_500, 2_000))!!
        assertNotNull(TaxPdf.withPhotos(pages, listOf(photo)))
        assertNull("a receipt would be missing", TaxPdf.withPhotos(pages, listOf(photo, photo, photo)))
        assertNull(TaxPdf.withPhotos("%PDF".toByteArray(), listOf(photo)))
        assertNull(TaxPdf.withPhotos(ByteArray(0), listOf(photo)))
        assertNull("cut short", TaxPdf.withPhotos(pages.copyOf(pages.size / 2), listOf(photo)))
        assertNull("no table", TaxPdf.withPhotos(String(pages, Charsets.ISO_8859_1).replace("xref\n0", "table\n").toByteArray(Charsets.ISO_8859_1), listOf(photo)))
        assertNotNull("with no photos there is nothing to put in", TaxPdf.withPhotos("%PDF".toByteArray(), emptyList()))
    }

    @Test fun aPhotoThatChangesHalfwayStopsTheExport() {
        val file = jpeg("a.jpg", 1_500, 2_000)
        val pdf = TaxPdf.withPhotos(pages, listOf(readJpeg(file)!!))!!
        file.appendText("more")
        assertThrows(IOException::class.java) { pdf.writeTo(ByteArrayOutputStream()) }
    }
}
