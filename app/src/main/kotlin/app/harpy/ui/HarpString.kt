package app.harpy.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Space the shared lists leave between rows. Strings and rules are drawn half way into it so rows join up. */
internal val ROW_GAP = 12.dp

/**
 * One string with a bead on it, down the left of a row. Rows under each other make one long string.
 * An [open] bead is something not settled yet, such as an enquiry.
 */
@Composable
fun StringBead(color: Color, modifier: Modifier = Modifier, open: Boolean = false, overhang: Dp = ROW_GAP / 2) {
    val ground = MaterialTheme.colorScheme.background
    Canvas(modifier.width(11.dp).fillMaxHeight()) {
        val x = size.width / 2
        drawLine(color.copy(alpha = 0.45f), Offset(x, -overhang.toPx()), Offset(x, size.height + overhang.toPx()), 1.5.dp.toPx())
        bead(Offset(x, size.height / 2), color, open, ground)
    }
}

/** A bead [radius] across the middle; [ground] fills an open one so the string doesn't show through. */
fun DrawScope.bead(center: Offset, color: Color, open: Boolean = false, ground: Color = Color.Transparent, radius: Dp = 5.5.dp) {
    if (open) {
        val line = 2.dp.toPx()
        drawCircle(ground, radius.toPx(), center)
        drawCircle(color, radius.toPx() - line / 2, center, style = Stroke(line))
    } else {
        drawCircle(color, radius.toPx(), center)
    }
}

/** An octave of strings, C red and F blue, for places with nothing in them yet. */
@Composable
fun Octave(modifier: Modifier = Modifier) {
    val gut = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    val red = MaterialTheme.colorScheme.error
    val blue = MaterialTheme.strings.lesson
    Canvas(modifier.size(76.dp, 56.dp)) {
        repeat(8) { i ->
            val x = size.width * (i + 0.5f) / 8
            // The neck dips and the soundboard rises, so the strings shorten from both ends.
            val top = size.height * (0.10f + 0.10f * kotlin.math.sin(i / 7f * Math.PI.toFloat()))
            val bottom = size.height * (1f - 0.07f * i)
            val color = when (i % 7) { 0 -> red; 3 -> blue; else -> gut }
            drawLine(color, Offset(x, top), Offset(x, bottom), (2.4f - 0.16f * i).dp.toPx())
        }
    }
}

