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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.harpy.ui.HarpShape
import app.harpy.ui.strings
import kotlin.math.roundToInt
import kotlin.math.sin

/** How far a finger slides to reach the next string. The strings are drawn closer than a fingertip can tell apart. */
private val SLIDE = 7.dp

/** Newly replaced strings are drawn at full strength and fade over three years. A string never logged is faint. */
private fun strength(replaced: Long?, today: Long): Float =
    if (replaced == null) 0.3f else (1f - (today - replaced).coerceAtLeast(0) / 1095f * 0.55f).coerceIn(0.45f, 1f)

/**
 * Every string on the harp, for the always-dark green cover. Tap one, or slide anywhere on the drawing
 * to move along from the chosen one.
 */
@Composable
fun HarpDrawing(
    strings: List<HarpString>, replaced: Map<HarpString, Long>, today: Long, chosen: HarpString?, description: String,
    onChoose: (HarpString) -> Unit, modifier: Modifier = Modifier,
) {
    val gilt = MaterialTheme.strings.gilt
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

    // The longest string stands beside the pillar, on the left, but the list starts with the shortest.
    val fromPillar = strings.asReversed()
    fun pick(i: Int) {
        val string = fromPillar.getOrNull(i) ?: return
        if (string == current) return
        touch.performHapticFeedback(HapticFeedbackType.SegmentTick)
        choose(string)
    }

    Canvas(
        modifier.fillMaxWidth().height(310.dp).semantics { contentDescription = description }
            .pointerInput(strings) { detectTapGestures { pick(HarpShape(size.toSize()).stringAt(it.x, strings.size)) } }
            .pointerInput(strings) {
                var at = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        at = (current?.let(fromPillar::indexOf)?.takeIf { it >= 0 } ?: HarpShape(size.toSize()).stringAt(it.x, strings.size)).toFloat()
                        pick(at.roundToInt())
                    },
                ) { change, by ->
                    change.consume()
                    // Stops at either end, so turning back is felt at once.
                    at = (at + by / SLIDE.toPx()).coerceIn(0f, strings.lastIndex.toFloat())
                    pick(at.roundToInt())
                }
            },
    ) {
        with(HarpShape(size)) {
            harp(gilt) {
                fromPillar.forEachIndexed { i, string ->
                    val color = when (string.letter) { 'C' -> red; 'F' -> blue; else -> gut }
                    val (top, end) = string(i, fromPillar.size)
                    val width = cm(0.42f + 0.4f * string.place / HarpString.LOWEST).coerceAtLeast(0.7.dp.toPx())
                    if (string != chosen) drawLine(color.copy(alpha = strength(replaced[string], today)), top, end, strokeWidth = width)
                }
                // Last, so its neighbours don't cover it.
                val i = fromPillar.indexOf(chosen)
                if (chosen != null && i >= 0) {
                    val color = when (chosen.letter) { 'C' -> red; 'F' -> blue; else -> gut }
                    val (top, end) = string(i, fromPillar.size)
                    drawLine(color.copy(alpha = 0.28f), top, end, strokeWidth = 10.dp.toPx())
                    val bend = 4.dp.toPx() * pluck.value * sin(pluck.value * 25f)
                    drawPath(Path().apply { moveTo(top.x, top.y); quadraticTo(top.x + bend * 2, (top.y + end.y) / 2, end.x, end.y) }, color, style = Stroke(2.5.dp.toPx()))
                }
            }
        }
    }
}
