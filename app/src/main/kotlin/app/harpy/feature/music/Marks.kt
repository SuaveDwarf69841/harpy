package app.harpy.feature.music

import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.hypot
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Colours to write with. Red and blue are the harp's own C and F strings. */
enum class Pen(val label: String) { BLACK("Black"), RED("Red"), BLUE("Blue") }

/**
 * One pencil stroke. [points] are x, y, x, y and so on, as fractions of the whole page, so marks
 * stay on the right note at any size and with or without margins.
 */
@Serializable
data class Mark(val pen: Pen, val points: List<Float>)

fun List<Mark>.asText(): String = if (isEmpty()) "" else Json.encodeToString(this)

/** Marks that can't be read are left out; the music still opens. */
fun readMarks(text: String): List<Mark> = try {
    if (text.isEmpty()) emptyList() else Json.decodeFromString(text)
} catch (_: SerializationException) {
    emptyList()
} catch (_: IllegalArgumentException) {
    emptyList()
}

/** Turns a touch on the screen into a place on the page, and back. [at] is where the page is drawn, showing [region] of it. */
class PageMap(private val at: Rect, private val region: RectF) {
    fun toPage(touch: Offset) = Offset(
        region.left + (touch.x - at.left) / at.width * region.width(), region.top + (touch.y - at.top) / at.height * region.height(),
    )

    fun toScreen(x: Float, y: Float) = Offset(
        at.left + (x - region.left) / region.width() * at.width, at.top + (y - region.top) / region.height() * at.height,
    )
}

/** The marks left after rubbing at [touch], both on the screen. Rubbing any part of a stroke takes all of it. */
fun List<Mark>.rubbedOut(touch: Offset, reach: Float, map: PageMap): List<Mark> = filterNot { mark ->
    val line = mark.points.chunked(2).map { (x, y) -> map.toScreen(x, y) }
    line.zip(line.drop(1).ifEmpty { line }).any { (from, to) -> distance(touch, from, to) < reach }
}

private fun distance(point: Offset, from: Offset, to: Offset): Float {
    val along = to - from
    val length = along.getDistanceSquared()
    val t = if (length == 0f) 0f else (((point - from).x * along.x + (point - from).y * along.y) / length).coerceIn(0f, 1f)
    val nearest = from + along * t
    return hypot(point.x - nearest.x, point.y - nearest.y)
}
