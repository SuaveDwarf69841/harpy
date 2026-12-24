package app.harpy.feature.harps

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.harpy.ui.strings

/*
 * The harp seen from the player's right: pillar and bass strings on the left, treble on the right.
 * Heights are fractions of the drawing, for t from 0 at the pillar to 1 at the shoulder.
 */

private fun neck(t: Float): Float {
    val u = 1 - t
    return 0.12f * u * u * u + 3 * 0.02f * u * u * t + 3 * 0.46f * u * t * t + 0.27f * t * t * t
}

private fun soundboard(t: Float): Float = 0.95f - 0.56f * t

private const val PILLAR = 0.05f
private const val SHOULDER = 0.95f
private const val FIRST_STRING = 0.05f
private const val LAST_STRING = 0.93f

/** Newly replaced strings are drawn at full strength and fade over three years. A string never logged is faint. */
private fun strength(replaced: Long?, today: Long): Float =
    if (replaced == null) 0.3f else (1f - (today - replaced).coerceAtLeast(0) / 1095f * 0.55f).coerceIn(0.45f, 1f)

/** Every string on the harp, for the always-dark green cover. Tap one or slide across them to choose it. */
@Composable
fun HarpDrawing(
    strings: List<HarpString>, replaced: Map<HarpString, Long>, today: Long, chosen: HarpString?, description: String,
    onChoose: (HarpString) -> Unit, modifier: Modifier = Modifier,
) {
    val frame = MaterialTheme.strings.gilt
    val red = MaterialTheme.strings.cString
    val blue = MaterialTheme.strings.fString
    val gut = MaterialTheme.strings.onHero
    val touch = LocalHapticFeedback.current
    val current by rememberUpdatedState(chosen)
    val choose by rememberUpdatedState(onChoose)

    // The chosen string shivers for a moment, as if plucked.
    val pluck = remember { Animatable(0f) }
    LaunchedEffect(chosen) {
        if (chosen == null) return@LaunchedEffect
        pluck.snapTo(1f)
        pluck.animateTo(0f, tween(450, easing = FastOutSlowInEasing))
    }

    fun position(index: Int): Float = if (strings.size < 2) 0.5f else FIRST_STRING + (LAST_STRING - FIRST_STRING) * (strings.size - 1 - index) / (strings.size - 1)
    fun at(x: Float, size: Size): HarpString {
        val t = (x / size.width - PILLAR) / (SHOULDER - PILLAR)
        return strings[strings.indices.minBy { kotlin.math.abs(position(it) - t) }]
    }
    fun pick(x: Float, size: Size) {
        val string = at(x, size)
        if (string == current) return
        touch.performHapticFeedback(HapticFeedbackType.SegmentTick)
        choose(string)
    }

    Canvas(
        modifier.fillMaxWidth().height(250.dp).semantics { contentDescription = description }
            .pointerInput(strings) { detectTapGestures { pick(it.x, Size(size.width.toFloat(), size.height.toFloat())) } }
            .pointerInput(strings) { detectHorizontalDragGestures { change, _ -> change.consume(); pick(change.position.x, Size(size.width.toFloat(), size.height.toFloat())) } },
    ) {
        fun x(t: Float) = size.width * (PILLAR + (SHOULDER - PILLAR) * t)
        strings.forEachIndexed { i, string ->
            val t = position(i)
            val color = when (string.letter) { 'C' -> red; 'F' -> blue; else -> gut }
            val top = Offset(x(t), size.height * neck(t))
            val end = Offset(x(t), size.height * soundboard(t))
            val width = (1.1f + 1.5f * i / HarpString.LOWEST).dp.toPx()
            if (string == chosen) {
                drawLine(color.copy(alpha = 0.22f), top, end, strokeWidth = 11.dp.toPx(), cap = StrokeCap.Round)
                val bend = 5.dp.toPx() * pluck.value * kotlin.math.sin(pluck.value * 25f)
                val middle = Offset((top.x + end.x) / 2 + bend * 2, (top.y + end.y) / 2)
                drawPath(Path().apply { moveTo(top.x, top.y); quadraticTo(middle.x, middle.y, end.x, end.y) }, color, style = Stroke(width * 1.7f))
            } else {
                drawLine(color.copy(alpha = strength(replaced[string], today)), top, end, strokeWidth = width)
            }
        }
        drawFrame(frame, ::x)
    }
}

private fun DrawScope.drawFrame(color: Color, x: (Float) -> Float) {
    val body = Path().apply {
        moveTo(x(0f), size.height * soundboard(0f))
        lineTo(x(1f), size.height * soundboard(1f))
    }
    val top = Path().apply {
        moveTo(x(0f), size.height * soundboard(0f))
        lineTo(x(0f), size.height * neck(0f))
        for (i in 1..40) lineTo(x(i / 40f), size.height * neck(i / 40f))
        lineTo(x(1f), size.height * soundboard(1f))
    }
    drawPath(body, color, style = Stroke(9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(top, color, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    // The base the pillar and body stand on.
    drawLine(color, Offset(x(0f), size.height * 0.965f), Offset(x(0.16f), size.height * 0.965f), strokeWidth = 9.dp.toPx(), cap = StrokeCap.Round)
}
