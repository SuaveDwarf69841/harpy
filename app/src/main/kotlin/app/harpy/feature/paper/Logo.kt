package app.harpy.feature.paper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The business logo, in a folder of its own. Branding.logoFile holds a file name inside it. */
object Logo {
    /** Sharp when printed about 7 cm wide. */
    private const val LONGEST_SIDE = 900

    private fun dir(context: Context): File = File(context.filesDir, "brand").apply { mkdirs() }

    /** Keeps a PNG copy of the picture at [source], clear background and all. Returns its file name, or null if it can't be read. */
    suspend fun import(context: Context, source: Uri): String? = withContext(Dispatchers.IO) {
        val target = File(dir(context), "logo-${UUID.randomUUID()}.png")
        try {
            val picture = decode(ImageDecoder.createSource(context.contentResolver, source))
            if (target.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }) target.name else null
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    suspend fun load(context: Context, name: String?): Bitmap? = withContext(Dispatchers.IO) {
        try {
            name?.let { decode(ImageDecoder.createSource(File(dir(context), it))) }
        } catch (_: IOException) {
            null
        }
    }

    /** Clears away logos that were tried and not kept. */
    suspend fun keepOnly(context: Context, name: String?): Unit = withContext(Dispatchers.IO) {
        dir(context).listFiles()?.filter { it.name != name }?.forEach { it.delete() }
    }

    private fun decode(source: ImageDecoder.Source): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        // A PDF can't be given a hardware bitmap.
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = LONGEST_SIDE.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1) decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
    }
}

/** The saved logo, or null while it loads and when there isn't one. */
@Composable
fun rememberLogo(name: String?): Bitmap? {
    val context = LocalContext.current.applicationContext
    val logo by produceState<Bitmap?>(null, name) { value = Logo.load(context, name) }
    return logo.takeIf { name != null }
}

/** Up to two strong colours from the logo, dark enough for white text to be read on them. */
fun coloursOf(logo: Bitmap): List<Int> {
    val little = Bitmap.createScaledBitmap(logo, 48, 48, true)
    val pixels = IntArray(48 * 48).also { little.getPixels(it, 0, 48, 0, 0, 48, 48) }
    val hsv = FloatArray(3)
    // Sort the pixels into 24 hues, letting vivid ones count for more, and leave out greys and clear areas.
    val hues = pixels.filter { Color.alpha(it) > 128 }.mapNotNull { pixel ->
        Color.colorToHSV(pixel, hsv)
        if (hsv[1] < 0.25f || hsv[2] < 0.15f) null else Triple((hsv[0] / 15).toInt() % 24, hsv[1], pixel)
    }.groupBy { it.first }
    return hues.values.sortedByDescending { group -> group.sumOf { it.second.toDouble() } }.take(2).map { group ->
        fun mean(channel: (Int) -> Int) = group.sumOf { channel(it.third) } / group.size
        readable(Color.rgb(mean(Color::red), mean(Color::green), mean(Color::blue)))
    }
}

/** [colour], darkened just enough for white text on it to pass the usual 4.5 to 1 contrast. */
fun readable(colour: Int): Int {
    var strength = 1f
    while (contrastWithWhite(mix(colour, Color.BLACK, strength)) < 4.5 && strength > 0) strength -= 0.03f
    return mix(colour, Color.BLACK, strength)
}

fun contrastWithWhite(colour: Int): Double {
    fun light(channel: Int) = (channel / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    val luminance = 0.2126 * light(Color.red(colour)) + 0.7152 * light(Color.green(colour)) + 0.0722 * light(Color.blue(colour))
    return 1.05 / (luminance + 0.05)
}
