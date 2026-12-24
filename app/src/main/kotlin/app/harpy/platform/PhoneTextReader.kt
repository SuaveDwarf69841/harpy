package app.harpy.platform

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Google's text recognition, with its model packed inside the app. It never needs the internet, and
 * the manifest takes away the parts of its library that would send usage statistics.
 */
object PhoneTextReader : TextReader {
    override suspend fun read(picture: Bitmap): List<TextPiece> = try {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val found = suspendCancellableCoroutine { waiting ->
            recognizer.process(InputImage.fromBitmap(picture, 0)).addOnCompleteListener {
                waiting.resume(if (it.isSuccessful) it.result else null)
                recognizer.close()
            }
        }
        straighten(found?.textBlocks.orEmpty().flatMap { it.lines })
    } catch (_: RuntimeException) {
        emptyList()
    } catch (_: LinkageError) {
        // This phone's processor has no copy of the library. Reading a receipt is only a shortcut.
        emptyList()
    }

    /** Turns every line about the corner of the picture by the tilt that most of the lines share. */
    private fun straighten(lines: List<Text.Line>): List<TextPiece> {
        if (lines.isEmpty()) return emptyList()
        val tilt = Math.toRadians(-lines.map { it.angle }.sorted()[lines.size / 2].toDouble())
        return lines.mapNotNull { line ->
            val corners = line.cornerPoints?.takeIf { it.size == 4 } ?: return@mapNotNull null
            val x = (corners[0].x + corners[3].x) / 2.0
            val y = (corners[0].y + corners[1].y + corners[2].y + corners[3].y) / 4.0
            TextPiece(
                line.text, left = (x * cos(tilt) - y * sin(tilt)).toFloat(), middle = (x * sin(tilt) + y * cos(tilt)).toFloat(),
                height = hypot((corners[3].x - corners[0].x).toDouble(), (corners[3].y - corners[0].y).toDouble()).toFloat(),
            )
        }
    }
}
