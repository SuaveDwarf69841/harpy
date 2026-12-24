package app.harpy.feature.paper

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.roundToInt

/** A point on the signing pad. The pad is always [Signature.WIDTH] wide, whatever the size of the phone. */
data class Dot(val x: Int, val y: Int)

/** A signature as the strokes that were drawn, so it stays sharp at any size and is stored as plain text. */
data class Signature(val strokes: List<List<Dot>> = emptyList()) {
    val isEmpty: Boolean get() = strokes.isEmpty()

    /** An accidental tap is not a signature. */
    val isReal: Boolean get() = strokes.sumOf { stroke -> stroke.zipWithNext { a, b -> kotlin.math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) }.sum() } > WIDTH / 5

    fun startStroke(dot: Dot) = Signature(strokes + listOf(listOf(dot)))

    /** Points closer together than the eye can see are skipped, which keeps a signature to about a kilobyte. */
    fun extend(dot: Dot): Signature {
        val last = strokes.last()
        val near = last.last().let { kotlin.math.abs(it.x - dot.x) + kotlin.math.abs(it.y - dot.y) < 6 }
        return if (near) this else Signature(strokes.dropLast(1) + listOf(last + dot))
    }

    fun encode(): String = strokes.joinToString("|") { stroke -> stroke.joinToString(" ") { "${it.x},${it.y}" } }

    companion object {
        const val WIDTH = 1000
        const val HEIGHT = 400

        fun decode(text: String): Signature = Signature(
            text.split('|').map { stroke -> stroke.split(' ').mapNotNull(::dot) }.filter { it.isNotEmpty() },
        )

        private fun dot(text: String): Dot? {
            val (x, y) = text.split(',').takeIf { it.size == 2 } ?: return null
            return Dot(x.toIntOrNull() ?: return null, y.toIntOrNull() ?: return null)
        }
    }
}

/** Draws [signature] as smooth ink on a pad [width] wide whose top left corner is at [left], [top]. */
fun Canvas.drawSignature(signature: Signature, left: Float, top: Float, width: Float, ink: Int) {
    val scale = width / Signature.WIDTH
    val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f * scale
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = ink
    }
    fun x(dot: Dot) = left + dot.x * scale
    fun y(dot: Dot) = top + dot.y * scale
    signature.strokes.forEach { stroke ->
        val path = Path().apply { moveTo(x(stroke[0]), y(stroke[0])) }
        if (stroke.size == 1) path.lineTo(x(stroke[0]) + 0.1f, y(stroke[0]))
        // Curving through the middle of each pair of points rounds off the corners.
        stroke.zipWithNext { a, b -> path.quadTo(x(a), y(a), (x(a) + x(b)) / 2, (y(a) + y(b)) / 2) }
        stroke.last().let { path.lineTo(x(it), y(it)) }
        drawPath(path, pen)
    }
}

/** Turns a touch at [x], [y] on a pad [padWidth] pixels wide into a [Dot]. */
fun padDot(x: Float, y: Float, padWidth: Int): Dot {
    val scale = Signature.WIDTH / padWidth.toFloat()
    return Dot((x * scale).roundToInt().coerceIn(0, Signature.WIDTH), (y * scale).roundToInt().coerceIn(0, Signature.HEIGHT))
}
