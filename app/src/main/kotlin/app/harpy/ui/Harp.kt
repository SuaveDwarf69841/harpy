package app.harpy.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The gilded concert harp on the green cover. Give it a height; its width follows, so it is never
 * stretched. It is only there to be looked at and played: draw a finger across and the strings sound
 * one after another, by touch. A screen reader passes over it.
 */
@Composable
fun Harp(modifier: Modifier = Modifier, strings: Int = 26) {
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

    Canvas(
        modifier.aspectRatio(HARP_ASPECT, matchHeightConstraintsFirst = true).clearAndSetSemantics {}.pointerInput(strings) {
            glissando(strings) { i ->
                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                pluck(i, 1f)
            }
        },
    ) {
        val shape = HarpShape(size)
        with(shape) {
            harp(colors.gilt) {
                repeat(strings) { i ->
                    val (top, end) = string(i, strings)
                    // Counting from the lowest string, which is a C, as on the real thing.
                    val color = when (i % 7) { 0 -> colors.cString; 3 -> colors.fString; else -> colors.onHero.copy(alpha = 0.75f) }
                    val bend = sway[i].value * cm(2.4f)
                    // Bass strings are thicker.
                    val thick = maxOf(cm(0.95f - 0.45f * i / strings), 0.6.dp.toPx())
                    drawPath(Path().apply { moveTo(top.x, top.y); quadraticTo(top.x + bend * 2, (top.y + end.y) / 2, end.x, end.y) }, color, style = Stroke(thick))
                }
            }
        }
    }
}

/** Reports each string as a finger lands on it or passes over it. Up and down is left to the screen's own scrolling. */
private suspend fun PointerInputScope.glissando(count: Int, onString: (Int) -> Unit) = awaitEachGesture {
    val shape = HarpShape(size.toSize())
    var last = -1
    fun at(x: Float) {
        val here = shape.stringAt(x, count)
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
