package app.harpy.feature.music

import app.harpy.data.HarpyData
import app.harpy.data.Sheet
import app.harpy.data.Song
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/*
 * What is on the music stand and how turning works, with no drawing. The stand holds a row of
 * pages. In landscape a page is wider than it is short of room, so it is read in parts from top to
 * bottom; with half-page turns, the last part shows the top of the next page over the bottom of this one.
 */

/** One song on the stand. [song] is null for a request that is not in the repertoire. */
data class StandPiece(val title: String, val moment: String, val song: Song?, val sheets: List<Sheet>)

/** One page on the stand. A piece without sheet music gets one page with [sheet] null, showing its name and notes. */
data class StandPage(val piece: Int, val sheet: Sheet?, val page: Int)

fun HarpyData.piecesFor(song: Song): List<StandPiece> = listOf(StandPiece(song.title, "", song, sheetsFor(song.id)))

fun HarpyData.piecesForSetList(bookingId: Long): List<StandPiece> = setListFor(bookingId).map { item ->
    val song = song(item.songId)
    StandPiece(item.title, item.moment, song, song?.let { sheetsFor(it.id) }.orEmpty())
}

fun List<StandPiece>.pages(): List<StandPage> = flatMapIndexed { i, piece ->
    if (piece.sheets.isEmpty()) listOf(StandPage(i, null, 0))
    else piece.sheets.flatMap { sheet -> List(maxOf(1, sheet.pages)) { StandPage(i, sheet, it) } }
}

/** How many songs on a set list have sheet music to read from. */
fun HarpyData.songsWithSheets(bookingId: Long): Int = piecesForSetList(bookingId).count { it.sheets.isNotEmpty() }

/** How far down each turn moves, leaving the last line in view so the eye can find its place. */
private const val STEP = 0.8f

/** The number of parts a page [pageHeight] tall is read in, on a screen [viewHeight] tall. */
fun partsOf(pageHeight: Float, viewHeight: Float): Int =
    if (viewHeight <= 0 || pageHeight <= viewHeight * 1.02f) 1 else 1 + ceil((pageHeight - viewHeight) / (viewHeight * STEP) - 0.02f).toInt().coerceAtLeast(1)

/** How far the page is moved up to show [part]. The last part always ends at the foot of the page. */
fun partOffset(part: Int, pageHeight: Float, viewHeight: Float): Float =
    (part * viewHeight * STEP).coerceIn(0f, maxOf(0f, pageHeight - viewHeight))

/** The part that shows the line now at the top of the screen, when the screen's height has changed. */
fun partAt(offset: Float, pageHeight: Float, viewHeight: Float): Int =
    if (viewHeight <= 0) 0 else (offset / (viewHeight * STEP)).roundToInt().coerceIn(0, partsOf(pageHeight, viewHeight) - 1)

/** Where the player is up to. A [part] past the last one means the last one, because a page's parts aren't known until it is drawn. */
data class Place(val page: Int, val part: Int = 0) {
    fun next(parts: Int, pages: Int): Place = when {
        part < parts - 1 -> copy(part = part + 1)
        page < pages - 1 -> Place(page + 1)
        else -> copy(part = parts - 1)
    }

    fun previous(parts: Int): Place = when {
        minOf(part, parts - 1) > 0 -> copy(part = minOf(part, parts - 1) - 1)
        page > 0 -> Place(page - 1, LAST)
        else -> Place(0)
    }

    companion object { const val LAST = Int.MAX_VALUE }
}

/** How the harpist likes the stand. Kept on this phone. */
@Serializable
data class StandOptions(
    /** White notes on black, for a dim room. */
    val darkPaper: Boolean = false,
    val trimMargins: Boolean = true,
    val halfPageTurns: Boolean = false,
)
