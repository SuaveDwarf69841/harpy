package app.harpy.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser

/*
 * A concert grand from the player's right, in centimetres: 188 tall and 100 from pillar to back. The
 * string lengths follow a real one, about 150 cm at the pillar and 7 cm at the shoulder, and they are
 * what give the neck its dip. The app's icon has the same outline. To change the shape, change these
 * numbers; never stretch the drawing to fit a space.
 */
private const val WIDE_CM = 100f
private const val TALL_CM = 188f

/** Width over height, for giving a harp room. */
const val HARP_ASPECT = WIDE_CM / TALL_CM

private const val PILLAR = "M6.6,20 L12.4,20 L13,158 L6,158 Z"
private const val CAPITAL =
    "M3,3.6 C6,1.8 13,1.8 16,3.6 C16.2,8 13.6,11.5 12.8,18 L6.2,18 C5.4,11.5 2.8,8 3,3.6 Z " +
        "M5.4,17.4 H13.6 C14.3,17.4 14.3,20.4 13.6,20.4 H5.4 C4.7,20.4 4.7,17.4 5.4,17.4 Z"
private const val FOOT =
    "M5,156.4 H14 C14.7,156.4 14.7,159.4 14,159.4 H5 C4.3,159.4 4.3,156.4 5,156.4 Z " +
        "M6,159 L13,159 C13.4,165 15.6,168.5 17.4,172 L1.6,172 C3.4,168.5 5.6,165 6,159 Z"
private const val BASE =
    "M2.4,171.4 H40 C43,171.4 44.6,173 44.8,175.6 L45.6,182 H0.4 L1,172.8 C1.1,171.9 1.5,171.4 2.4,171.4 Z " +
        "M2.5,181.5 H10 V185 C10,186 9.5,186.4 8.6,186.4 H4 C3,186.4 2.5,186 2.5,185 Z " +
        "M36,181.5 H43.5 V185 C43.5,186 43,186.4 42,186.4 H37.4 C36.4,186.4 36,186 36,185 Z"
private const val BODY = "M14,172 L87,52 L97.4,47 C98.6,52 97.6,56.5 95.6,61.5 C83,93 66,136 43.8,172 Z"
private const val SOUNDBOARD = "M13.6,172 L86.2,53 C87.2,51.4 89.8,51 91,51.4 L19.6,172 Z"
private const val NECK =
    "M11,11.5 C20,9.8 28.5,10.4 35.5,18.6 C43,28 47.5,46.5 57,54.6 C65,61 72.5,50.5 78.5,42.2 C84.5,34 95,32.6 98.2,40.2 " +
        "C100.2,45.4 98.4,52.8 94,55 L86.4,53.4 C87,49.6 85.4,49.4 83.4,51.8 C76.5,60 70.5,68 61,66.8 C49,65.2 43.4,49 36.4,35.6 C31,25.4 22,23 11,24 Z"

/** The middle of the neck, which hides the ends of the strings: how far down it is, at places across. */
private val NECK_LINE = listOf(16f to 18f, 24f to 18.4f, 30f to 21f, 36f to 27.5f, 42f to 39f, 48f to 51f, 54f to 58.5f, 60f to 61.5f, 66f to 60f, 72f to 55f, 78f to 48f, 84f to 44f)
private const val FIRST_STRING = 17f
private const val LAST_STRING = 83f

private fun path(data: String): Path = PathParser().parsePathString(data).toPath()

/** A harp as large as fits in a space, standing in the middle of it, always in its true proportions. */
class HarpShape(space: Size) {
    private val scale = minOf(space.width / WIDE_CM, space.height / TALL_CM)
    private val left = (space.width - WIDE_CM * scale) / 2
    private val top = (space.height - TALL_CM * scale) / 2

    val bounds: Rect get() = Rect(Offset(left, top), Size(WIDE_CM * scale, TALL_CM * scale))

    /** Centimetres on the real thing, as pixels here. */
    fun cm(length: Float): Float = length * scale

    /** The top and bottom of string [i] of [count], counting from the longest, beside the pillar. */
    fun string(i: Int, count: Int): Pair<Offset, Offset> {
        val x = if (count < 2) (FIRST_STRING + LAST_STRING) / 2 else FIRST_STRING + (LAST_STRING - FIRST_STRING) * i / (count - 1)
        val (from, to) = NECK_LINE.zipWithNext().first { (_, b) -> x <= b.first }
        val neck = from.second + (to.second - from.second) * (x - from.first) / (to.first - from.first)
        // Just inside the soundboard, which runs from the foot of the pillar up to the shoulder.
        val board = 172f - (x - 15f) * (172f - 53f) / (87.7f - 15f)
        return Offset(left + x * scale, top + neck * scale) to Offset(left + x * scale, top + board * scale)
    }

    /** The string of [count] nearest to [x] pixels across. */
    fun stringAt(x: Float, count: Int): Int =
        (((x - left) / scale - FIRST_STRING) / (LAST_STRING - FIRST_STRING) * (count - 1)).let { if (it.isNaN()) 0 else Math.round(it) }.coerceIn(0, count - 1)

    /** Draws the frame, with [strings] between the soundbox behind them and the neck in front. */
    fun DrawScope.harp(gilt: Color, strings: DrawScope.() -> Unit) {
        val light = lerp(gilt, Color.White, 0.35f)
        val shade = lerp(gilt, Color(0xFF5A3A08), 0.4f)
        fun inHarp(block: DrawScope.() -> Unit) = withTransform({ translate(left, top); scale(scale, scale, Offset.Zero) }, block)
        inHarp {
            drawPath(body, Brush.linearGradient(listOf(lerp(gilt, shade, 0.45f), lerp(gilt, Color(0xFF5A3A08), 0.6f)), Offset(30f, 172f), Offset(98f, 60f)))
            drawPath(soundboard, light)
        }
        strings()
        inHarp {
            drawPath(neck, Brush.linearGradient(listOf(light, gilt, shade), Offset(10f, 8f), Offset(98f, 60f)))
            drawPath(base, Brush.linearGradient(listOf(light, gilt, shade), Offset(0f, 171f), Offset(46f, 187f)))
            val round = Brush.horizontalGradient(0f to lerp(gilt, shade, 0.5f), 0.35f to light, 1f to lerp(gilt, shade, 0.7f), startX = 3f, endX = 16f)
            drawPath(pillar, round)
        }
    }

    private companion object {
        val pillar = path("$PILLAR $CAPITAL $FOOT")
        val base = path(BASE)
        val body = path(BODY)
        val soundboard = path(SOUNDBOARD)
        val neck = path(NECK)
    }
}
