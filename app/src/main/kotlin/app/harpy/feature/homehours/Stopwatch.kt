package app.harpy.feature.homehours

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.harpy.ui.strings
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** "01:25:07", as a stopwatch shows it. */
internal fun Long.asStopwatch(): String = (this / 1_000).let { String.format(Locale.ENGLISH, "%02d:%02d:%02d", it / 3_600, it / 60 % 60, it % 60) }

/**
 * A stopwatch that has counted [elapsed] milliseconds: the red hand goes round once a minute, the small
 * blue one once an hour, and the figures say it exactly. The face is the harp case's green in both themes,
 * so that the hands can be the C and F strings. [spoken] is what a screen reader says.
 *
 * Everything on it is drawn in proportion, so it grows with the phone's text until it fills the width.
 */
@Composable
internal fun Stopwatch(elapsed: Long, running: Boolean, spoken: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.strings
    val metal = MaterialTheme.colorScheme.outline
    val style = MaterialTheme.typography.labelMedium
    val words = rememberTextMeasurer(cacheSize = 16)
    Canvas(
        modifier.widthIn(max = 224.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)).aspectRatio(1 / HEIGHT)
            .clearAndSetSemantics { contentDescription = spoken },
    ) {
        val r = size.width / 2
        val middle = Offset(r, size.height - r)

        // The crown and the two buttons beside it, then the case that covers their stems.
        fun knob(turn: Float, width: Float, top: Float, stem: Float) = rotate(turn, middle) {
            drawRect(metal, Offset(middle.x - r * stem / 2, middle.y - r * (top - 0.04f)), Size(r * stem, r * 0.3f))
            drawRoundRect(metal, Offset(middle.x - r * width / 2, middle.y - r * top), Size(r * width, r * 0.11f), CornerRadius(r * 0.035f))
        }
        knob(0f, width = 0.34f, top = 2 * HEIGHT - 1, stem = 0.16f)
        knob(-38f, width = 0.2f, top = 1.14f, stem = 0.09f)
        knob(38f, width = 0.2f, top = 1.14f, stem = 0.09f)
        drawCircle(metal, r, middle)
        drawCircle(colors.hero, r * 0.93f, middle)

        repeat(60) { second ->
            val five = second % 5 == 0
            tick(middle, second * 6f, r * 0.88f, r * if (five) 0.79f else 0.84f, r * if (five) 0.022f else 0.01f, if (second == 0) colors.cString else if (five) colors.onHero else colors.onHeroQuiet)
        }
        val minutes = Offset(middle.x, middle.y - r * 0.33f)
        drawCircle(colors.onHeroQuiet.copy(alpha = 0.45f), r * 0.21f, minutes, style = Stroke(r * 0.01f))
        repeat(12) { tick(minutes, it * 30f, r * 0.19f, r * if (it % 3 == 0) 0.14f else 0.165f, r * 0.012f, colors.onHeroQuiet) }
        hand(minutes, elapsed / 60_000 % 60 * 6f, length = r * 0.15f, tail = 0f, width = r * 0.025f, colors.fString)

        hand(middle, elapsed / 1_000 % 60 * 6f, length = r * 0.82f, tail = r * 0.16f, width = r * 0.018f, colors.cString)

        // Over the hands, so that they can always be read.
        for (second in 5..60 step 5) write(words, "$second", style, r * 0.125f, around(middle, second * 6f, r * 0.68f), colors.onHero)
        write(words, elapsed.asStopwatch(), style, r * 0.27f, Offset(middle.x, middle.y + r * 0.35f), if (running) colors.onHero else colors.onHeroQuiet)
    }
}

/** How tall the watch is beside its width: the crown stands above the round case. */
private const val HEIGHT = 1.12f

/** The point [distance] from [middle], [degrees] clockwise from the top. */
private fun around(middle: Offset, degrees: Float, distance: Float): Offset {
    val angle = Math.toRadians(degrees.toDouble())
    return Offset(middle.x + distance * sin(angle).toFloat(), middle.y - distance * cos(angle).toFloat())
}

private fun DrawScope.tick(middle: Offset, degrees: Float, outer: Float, inner: Float, width: Float, color: Color) =
    drawLine(color, around(middle, degrees, outer), around(middle, degrees, inner), width)

private fun DrawScope.hand(middle: Offset, degrees: Float, length: Float, tail: Float, width: Float, color: Color) {
    drawLine(color, around(middle, degrees, -tail), around(middle, degrees, length), width, StrokeCap.Round)
    drawCircle(color, width * 1.9f, middle)
}

/** Text [height] pixels in size with its middle at [at]. */
private fun DrawScope.write(words: TextMeasurer, text: String, style: TextStyle, height: Float, at: Offset, color: Color) {
    val laid = words.measure(text, style.copy(fontSize = height.toSp(), lineHeight = height.toSp()), softWrap = false, maxLines = 1)
    drawText(laid, color, Offset(at.x - laid.size.width / 2f, at.y - laid.size.height / 2f))
}
