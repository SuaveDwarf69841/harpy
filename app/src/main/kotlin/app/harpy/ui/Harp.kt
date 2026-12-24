package app.harpy.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Something hung on one of a [Harp]'s strings, [at] a height from 0, the top, to 1. */
@Immutable
class HarpBead(val color: Color, val at: Float, val open: Boolean = false)

/** The strings start [EDGE] of the way across, clear of the pillar, and take up [SPAN] of the width. */
private const val EDGE = 0.035f
private const val SPAN = 0.92f

/** How far across a harp its string [i] is, for putting something under it. */
fun stringShare(i: Int, strings: Int): Float = EDGE + SPAN * (i + 0.5f) / strings

/** The harp's outline as shares of the space it is drawn in. Neck and soundboard are cubics whose controls sit at thirds. */
private object Frame {
    val neck = floatArrayOf(0.08f, 0.44f, 0.02f, 0.16f)
    val board = floatArrayOf(0.94f, 0.90f, 0.74f, 0.44f)
    fun FloatArray.at(t: Float): Float {
        val u = 1 - t
        return u * u * u * this[0] + 3 * u * u * t * this[1] + 3 * u * t * t * this[2] + t * t * t * this[3]
    }
}

/**
 * A gilded harp with [strings] strings, red where [isC] and blue where [isF]. Drag a finger across and
 * the strings sound one after another, by touch; [onPluck] says which. Always drawn on the green cover.
 */
@Composable
fun Harp(
    strings: Int,
    isC: (Int) -> Boolean,
    isF: (Int) -> Boolean,
    modifier: Modifier = Modifier,
    beads: List<List<HarpBead>> = emptyList(),
    chosen: Int? = null,
    onPluck: ((Int) -> Unit)? = null,
) {
    val colors = MaterialTheme.strings
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val sway = remember(strings) { List(strings) { Animatable(0f) } }
    fun pluck(i: Int, strength: Float) = scope.launch {
        sway[i].snapTo(strength)
        sway[i].animateTo(0f, spring(dampingRatio = 0.09f, stiffness = Spring.StiffnessMedium, visibilityThreshold = 0.02f))
    }

    // One sweep across the strings the first time it is seen.
    var greeted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!greeted) {
            greeted = true
            repeat(strings) { i -> pluck(i, 0.6f); delay(18) }
        }
    }

    val touched by rememberUpdatedState(onPluck)
    val touch = if (onPluck == null) Modifier else Modifier.pointerInput(strings) {
        glissando(strings) { i ->
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            pluck(i, 1f)
            touched?.invoke(i)
        }
    }
    Canvas(modifier.then(touch)) {
        frame(colors.gilt, lerp(colors.gilt, colors.hero, 0.35f))
        repeat(strings) { i ->
            val x = size.width * stringShare(i, strings)
            val t = x / (size.width - 7.dp.toPx())
            val top = Offset(x, size.height * Frame.run { neck.at(t) })
            val end = Offset(x, size.height * Frame.run { board.at(t) })
            val own = beads.getOrNull(i).orEmpty()
            val color = when {
                i == chosen -> colors.onHero
                isC(i) -> colors.cString
                isF(i) -> colors.fString
                else -> colors.onHero.copy(alpha = if (own.isEmpty()) 0.34f else 0.8f)
            }
            // Bass strings are thicker, like the real thing.
            val thick = (if (i == chosen) 2.4f else 1.7f - 0.7f * i / strings).dp.toPx()
            val bend = sway[i].value * 5.dp.toPx()
            val path = Path().apply { moveTo(top.x, top.y); quadraticTo(x + bend * 2, (top.y + end.y) / 2, end.x, end.y) }
            drawPath(path, color, style = Stroke(thick))
            own.forEach { mark ->
                val u = 0.14f + 0.72f * mark.at.coerceIn(0f, 1f)
                bead(Offset(x + 4 * u * (1 - u) * bend, top.y + (end.y - top.y) * u), mark.color, mark.open, colors.hero, 5.5.dp)
            }
        }
    }
}

private fun DrawScope.frame(gilt: Color, shade: Color) {
    val h = size.height
    val shoulder = 7.dp.toPx()
    val w = size.width - shoulder
    fun band(edge: FloatArray, thickLeft: Float, thickRight: Float, down: Float) = Path().apply {
        moveTo(0f, h * edge[0])
        cubicTo(w / 3, h * edge[1], w * 2 / 3, h * edge[2], w, h * edge[3])
        lineTo(w, h * edge[3] + thickRight * down)
        cubicTo(
            w * 2 / 3, h * edge[2] + (thickLeft + 2 * thickRight) / 3 * down, w / 3, h * edge[1] + (2 * thickLeft + thickRight) / 3 * down,
            0f, h * edge[0] + thickLeft * down,
        )
        close()
    }
    val sheen = Brush.horizontalGradient(listOf(gilt, shade))
    val slim = 6.dp.toPx()
    drawPath(band(Frame.board, 12.dp.toPx(), slim, 1f), sheen)
    drawPath(band(Frame.neck, 10.dp.toPx(), slim, -1f), sheen)
    // The shoulder, where the neck comes down to meet the soundboard.
    val high = h * Frame.neck[3] - slim / 2
    val low = h * Frame.board[3] + slim / 2
    drawPath(
        Path().apply { moveTo(w - 1f, high); cubicTo(w + shoulder, high + slim, w + shoulder, low - slim * 2, w - 1f, low) },
        sheen, style = Stroke(slim),
    )
    // The pillar, with its crown and foot.
    val pillar = 6.dp.toPx()
    val foot = h * Frame.board[0] + 9.dp.toPx()
    drawRect(gilt, Offset(0f, 2.dp.toPx()), Size(pillar, foot))
    drawRoundRect(gilt, Offset(-3.dp.toPx(), 0f), Size(pillar + 6.dp.toPx(), 4.dp.toPx()), CornerRadius(2.dp.toPx()))
    drawRoundRect(gilt, Offset(-3.dp.toPx(), foot), Size(pillar + 18.dp.toPx(), 4.dp.toPx()), CornerRadius(2.dp.toPx()))
}

/** Reports each string as a finger lands on it or passes over it. Up and down is left to the screen's own scrolling. */
private suspend fun PointerInputScope.glissando(count: Int, onString: (Int) -> Unit) = awaitEachGesture {
    var last = -1
    fun at(x: Float) {
        val here = ((x / size.width - EDGE) / SPAN * count).toInt().coerceIn(0, count - 1)
        // A quick finger skips strings, but a real one would sound them all.
        val passed = if (last < 0) here..here else if (here > last) last + 1..here else here..<last
        (if (here < last) passed.reversed() else passed.toList()).forEach(onString)
        last = here
    }
    val down = awaitFirstDown(requireUnconsumed = false)
    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume(); at(down.position.x); at(change.position.x) }
    if (drag != null) {
        horizontalDrag(drag.id) { change -> change.consume(); at(change.position.x) }
    } else if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) {
        at(down.position.x)
    }
}
