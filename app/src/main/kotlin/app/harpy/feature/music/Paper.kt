package app.harpy.feature.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.harpy.platform.SheetPage
import kotlin.math.roundToInt

/** What a finger or stylus does while the pencil is out. */
enum class Tool(val pen: Pen?) { BLACK(Pen.BLACK), RED(Pen.RED), BLUE(Pen.BLUE), RUBBER(null) }

class PaperPage(val page: SheetPage?, val marks: List<Mark>)

/** Where a page [width] by [height] goes on the screen. Pages hang from the top, so half-page turns line up. */
fun placeOnStand(width: Int, height: Int, view: Size, fillWidth: Boolean, part: Int): Rect {
    val scale = if (fillWidth) view.width / width else minOf(view.width / width, view.height / height)
    val size = Size(width * scale, height * scale)
    return Rect(Offset((view.width - size.width) / 2, -partOffset(part, size.height, view.height)), size)
}

/** Swaps black and white, keeping greys in between. */
private val Inverted = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)),
)

internal fun Pen.color(dark: Boolean): Color = when (this) {
    Pen.BLACK -> if (dark) Color.White else Color(0xFF17212B)
    Pen.RED -> if (dark) Color(0xFFFF8A7E) else Color(0xFFC6281C)
    Pen.BLUE -> if (dark) Color(0xFF7DB8FF) else Color(0xFF1B5FB8)
}

/**
 * The music itself with anything pencilled on it. [upcoming] is the next page during a half-page
 * turn: its top half is drawn over the half of this page that has been played.
 */
@Composable
fun Paper(current: PaperPage, upcoming: PaperPage?, fillWidth: Boolean, part: Int, dark: Boolean, tool: Tool?, onMarks: (List<Mark>) -> Unit) {
    val marks by rememberUpdatedState(current.marks)
    val changed by rememberUpdatedState(onMarks)
    /** The stroke being written, in screen positions. */
    val stroke = remember { mutableStateListOf<Offset>() }
    /** What is left while the rubber is still down; saved when it lifts. */
    var rubbed by remember { mutableStateOf<List<Mark>?>(null) }
    val picture = remember(current.page) { current.page?.picture?.asImageBitmap() }
    val nextPicture = remember(upcoming?.page) { upcoming?.page?.picture?.asImageBitmap() }

    val writing = if (tool == null || current.page == null) Modifier else Modifier.pointerInput(tool, current.page, fillWidth, part) {
        val at = placeOnStand(current.page.picture.width, current.page.picture.height, Size(size.width.toFloat(), size.height.toFloat()), fillWidth, part)
        val map = PageMap(at, current.page.region)
        fun touch(position: Offset) {
            if (tool.pen != null) stroke += position else rubbed = (rubbed ?: marks).rubbedOut(position, 14.dp.toPx(), map)
        }
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            touch(down.position)
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                // The points in between, so a quick curve stays round.
                change.historical.forEach { touch(it.position) }
                touch(change.position)
                change.consume()
            }
            if (tool.pen != null) changed(marks + Mark(tool.pen, stroke.map { map.toPage(it) }.flatMap { listOf(it.x.short(), it.y.short()) }))
            else rubbed?.let { if (it.size != marks.size) changed(it) }
            stroke.clear()
            rubbed = null
        }
    }
    Canvas(Modifier.fillMaxSize().then(writing).semantics { contentDescription = "Sheet music" }) {
        val page = current.page ?: return@Canvas
        val at = placeOnStand(page.picture.width, page.picture.height, size, fillWidth, part.takeIf { fillWidth } ?: 0)
        if (upcoming == null) {
            sheet(picture!!, at, page, rubbed ?: current.marks, dark)
        } else {
            val middle = at.top + at.height / 2
            clipRect(top = middle) { sheet(picture!!, at, page, current.marks, dark) }
            if (upcoming.page != null && nextPicture != null) {
                clipRect(bottom = middle) {
                    sheet(nextPicture, placeOnStand(upcoming.page.picture.width, upcoming.page.picture.height, size, false, 0), upcoming.page, upcoming.marks, dark)
                }
            }
            drawLine(Pen.BLUE.color(dark), Offset(0f, middle), Offset(size.width, middle), strokeWidth = 2.dp.toPx())
        }
        if (stroke.isNotEmpty() && tool?.pen != null) line(stroke, tool.pen.color(dark), at.width / page.region.width())
    }
}

/** Four figures place a mark to well under a tenth of a millimetre, and keep the file small. */
private fun Float.short(): Float = (this * 10_000).roundToInt() / 10_000f

private fun DrawScope.sheet(picture: ImageBitmap, at: Rect, page: SheetPage, marks: List<Mark>, dark: Boolean) {
    drawImage(
        picture, dstOffset = IntOffset(at.left.roundToInt(), at.top.roundToInt()), dstSize = IntSize(at.width.roundToInt(), at.height.roundToInt()),
        colorFilter = if (dark) Inverted else null, filterQuality = FilterQuality.Medium,
    )
    val map = PageMap(at, page.region)
    marks.forEach { mark -> line(mark.points.chunked(2).map { (x, y) -> map.toScreen(x, y) }, mark.pen.color(dark), at.width / page.region.width()) }
}

private fun DrawScope.line(points: List<Offset>, color: Color, pageWidth: Float) {
    val width = pageWidth * 0.0045f
    if (points.size == 1) return drawCircle(color, width, points[0])
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        // Curves through the middle of each step, which smooths a shaky hand.
        points.zipWithNext { from, to -> quadraticTo(from.x, from.y, (from.x + to.x) / 2, (from.y + to.y) / 2) }
        lineTo(points.last().x, points.last().y)
    }
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
