package app.harpy.feature.expenses

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.harpy.platform.Receipts
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Writes a made-up till receipt to [file]. */
fun drawReceipt(file: File, width: Int, height: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG, background: Int = Color.WHITE) {
    val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(picture).apply { drawColor(background) }
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = width / 16f }
    listOf("HARP STRINGS DIRECT", "5th octave G, gut    62.50", "3rd octave C, gut    41.00", "Wire set, bass          81.00", "TOTAL            $184.50")
        .forEachIndexed { i, line -> canvas.drawText(line, width * 0.08f, width * 0.14f * (i + 1), ink) }
    file.outputStream().use { picture.compress(format, 95, it) }
}

@RunWith(RobolectricTestRunner::class)
class ReceiptsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun importKeepsASmallerJpegCopy() = runBlocking {
        val photo = File(context.cacheDir, "camera.jpg").also { drawReceipt(it, 3000, 4000) }
        val name = Receipts.import(context, Uri.fromFile(photo))!!
        val saved = Receipts.file(context, name)
        assertEquals(Receipts.dir(context), saved.parentFile)
        assertTrue("JPEG starts with FF D8", saved.readBytes().let { it[0] == 0xFF.toByte() && it[1] == 0xD8.toByte() })
        assertTrue("under 1 MB, was ${saved.length()}", saved.length() < 1_000_000)
        val picture = Receipts.load(context, name, 10_000)!!
        assertEquals(1500 to 2000, picture.width to picture.height)
        assertEquals(400, Receipts.load(context, name, 400)!!.height)
        Receipts.delete(context, name)
        assertNull(Receipts.load(context, name, 400))
    }

    @Test fun clearBackgroundsTurnWhite() = runBlocking {
        val screenshot = File(context.cacheDir, "clear.png").also { drawReceipt(it, 200, 300, Bitmap.CompressFormat.PNG, Color.TRANSPARENT) }
        val picture = Receipts.load(context, Receipts.import(context, Uri.fromFile(screenshot))!!, 300)
        assertNotNull(picture)
        assertTrue(Color.red(picture!!.getPixel(199, 299)) > 240)
    }

    @Test fun somethingThatIsNotAPictureLeavesNothingBehind() = runBlocking {
        val before = Receipts.dir(context).list()!!.size
        val text = File(context.cacheDir, "notes.txt").apply { writeText("not a photo") }
        assertNull(Receipts.import(context, Uri.fromFile(text)))
        assertNull(Receipts.import(context, Uri.fromFile(File(context.cacheDir, "gone.jpg"))))
        assertEquals(before, Receipts.dir(context).list()!!.size)
    }
}
