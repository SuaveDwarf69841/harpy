package app.harpy.feature.bookings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.feature.phonecalendar.clashingWith
import app.harpy.feature.phonecalendar.openInCalendar
import app.harpy.feature.phonecalendar.timesOn
import app.harpy.ui.HarpyScope
import app.harpy.ui.Routes

/** How a block is coloured in, with [ink] for the words. Only an outline when it is [open]. */
class BlockPaint(val fill: Color, val ink: Color, val open: Boolean = false)

/*
 * The calendar's colours say how sure a booking is: red once it is confirmed, pink while it is only an
 * enquiry, grey when it is over. The harpist chose the first two. They are the same in both themes, and
 * dark words on one and white on the other tell them apart without the colour. Overlaps are amber here,
 * because red is taken.
 */
internal val CONFIRMED_RED = Color(0xFFD02A26)
internal val ENQUIRY_PINK = Color(0xFFF8A6CC)
internal val DONE_GREY = Color(0xFF66736D)
private val DARK_INK = Color(0xFF1C1216)

/** Also what its copy in the phone's calendar has. A cancelled one isn't copied. */
fun colourOf(status: BookingStatus): Color = when (status) {
    BookingStatus.ENQUIRY -> ENQUIRY_PINK
    BookingStatus.CONFIRMED -> CONFIRMED_RED
    BookingStatus.COMPLETED, BookingStatus.CANCELLED -> DONE_GREY
}

@Composable
fun paintOf(booking: Booking): BlockPaint = when (booking.status) {
    BookingStatus.ENQUIRY -> BlockPaint(ENQUIRY_PINK, DARK_INK)
    BookingStatus.CONFIRMED, BookingStatus.COMPLETED -> BlockPaint(colourOf(booking.status), Color.White)
    BookingStatus.CANCELLED -> BlockPaint(MaterialTheme.colorScheme.outline, MaterialTheme.colorScheme.onSurfaceVariant, open = true)
}

@Composable
internal fun overlapPaint() = BlockPaint(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)

/** The colour it has in the phone's own calendar app, paler in the dark theme, with words that can be read on it. */
@Composable
fun paintOf(event: PhoneEvent): BlockPaint {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val own = if (event.colour == 0) MaterialTheme.colorScheme.outline else Color(event.colour).copy(alpha = 1f)
    val fill = if (dark) lerp(own, Color.White, 0.35f) else own
    return BlockPaint(fill, if (fill.luminance() > 0.24f) DARK_INK else Color.White)
}

/** For time off, which is quieter than anything there is to do. */
@Composable
fun timeOffPaint() = BlockPaint(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurface)

@Composable
internal fun Modifier.painted(paint: BlockPaint, shape: Shape): Modifier =
    if (paint.open) background(MaterialTheme.colorScheme.surfaceContainerLow, shape).border(1.5.dp, paint.fill, shape) else background(paint.fill, shape)

private val CORNER = RoundedCornerShape(6.dp)
private val SIDE = 4.dp
private val ABOVE = 2.dp

/** The words on a block: small, close together, and broken with a hyphen where the column is narrower than a word. */
@Composable
internal fun blockText(large: Boolean = false): TextStyle = MaterialTheme.typography.labelSmall.copy(
    fontSize = if (large) 15.sp else 13.sp, lineHeight = if (large) 18.sp else 15.sp, fontWeight = FontWeight.Normal, lineBreak = LineBreak.Paragraph, hyphens = Hyphens.Auto,
)

/**
 * A booking on the hours of [day]: a solid block while playing, on a grey one from leaving home until
 * getting back. [hour] is how tall an hour is, and [roomy] says that the column is wide enough for the
 * venue and for when to leave.
 */
@Composable
internal fun HarpyScope.BookingBlock(booking: Booking, strip: Strip, day: Long, hour: Dp, roomy: Boolean, phoneEvents: List<PhoneEvent>, modifier: Modifier) {
    val paint = paintOf(booking)
    val block = booking.timeBlock()
    val midnight = day * WHOLE_DAY
    val style = blockText(large = roomy && strip.lanes == 1)
    val line = with(LocalDensity.current) { style.lineHeight.toDp() }
    fun tall(from: Long, to: Long): Dp = hour * ((to - from).coerceAtLeast(0) / 60f)
    val from = midnight + strip.from
    val to = midnight + strip.to
    val start = block.start.coerceIn(from, to)
    val end = block.end.coerceIn(from, to)
    val around = strip.from < strip.to && (start > from || end < to)
    Box(
        modifier.clip(CORNER).clickable(role = Role.Button) { go(Routes.booking(booking.id)) }.clearAndSetSemantics { contentDescription = spoken(booking, phoneEvents) }
            .then(if (around) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest).drawBehind { drawRect(paint.fill, size = Size(3.dp.toPx(), size.height)) } else Modifier),
    ) {
        val quiet = MaterialTheme.colorScheme.onSurface
        if (roomy && booking.travelMinutes > 0 && block.leave >= from && tall(from, start) >= line + ABOVE) {
            Text("Leave ${booking.clock(block.leave)}", Modifier.padding(start = SIDE + 3.dp, top = ABOVE), quiet, style = style, maxLines = 1, overflow = TextOverflow.Clip)
        }
        if (end > start) BoxWithConstraints(
            // A hair short, so lessons one after the other don't run together.
            Modifier.offset(y = tall(from, start)).fillMaxWidth().height((tall(start, end) - 1.dp).coerceAtLeast(MIN_BLOCK)).painted(paint, CORNER),
        ) {
            val lines = ((maxHeight - ABOVE) / line).toInt()
            val whole = data.titleOf(booking)
            val title = if (roomy || lines > 2 && wordsFit(whole, style, maxWidth - SIDE - 2.dp)) whole else data.briefTitle(booking)
            BlockWords(title, block.start, block.end, booking.venue.trim(), lines, paint.ink, style, if (roomy && booking.status != BookingStatus.CONFIRMED) booking.status.label else "")
        }
        if (roomy && booking.travelMinutes > 0 && block.home <= to && tall(end, to) >= line + ABOVE) {
            Text("Home ${booking.clock(block.home)}", Modifier.align(Alignment.BottomStart).padding(start = SIDE + 3.dp, bottom = ABOVE), quiet, style = style, maxLines = 1, overflow = TextOverflow.Clip)
        }
    }
}

/** An event from another of the phone's calendars. Opens in that app. */
@Composable
internal fun EventBlock(event: PhoneEvent, day: Long, roomy: Boolean, alone: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val paint = paintOf(event)
    val style = blockText(large = roomy && alone)
    val line = with(LocalDensity.current) { style.lineHeight.toDp() }
    BoxWithConstraints(
        modifier.padding(bottom = 1.dp).painted(paint, CORNER).clip(CORNER).clickable(role = Role.Button) { context.openInCalendar(event) }
            .clearAndSetSemantics { contentDescription = event.spoken(day) },
    ) { BlockWords(event.title, event.start, event.end, event.location.trim(), ((maxHeight - ABOVE) / line).toInt(), paint.ink, style) }
}

/** Whether none of these words has to be broken in a column this wide. */
@Composable
private fun wordsFit(text: String, style: TextStyle, width: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(text, style, width, density) {
        val bold = style.copy(fontWeight = FontWeight.Bold)
        text.split(' ').all { measurer.measure(it, bold, softWrap = false, density = density).size.width <= with(density) { width.toPx() } }
    }
}

/** The shortest a block can be and still show a line of words. */
internal val MIN_BLOCK = 16.dp

/** The title, then the time and the place as far as there are [lines] for them. */
@Composable
private fun BlockWords(title: String, from: Long, to: Long, place: String, lines: Int, ink: Color, style: TextStyle, status: String = "") {
    val words = buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(title) }
        if (lines <= 1) append(", ${from.briefTime()}") else append("\n${briefTimes(from, to)}")
        listOf(status, place).filter { it.isNotEmpty() }.take((lines - 2).coerceAtLeast(0)).forEach { append("\n$it") }
    }
    Text(
        words, Modifier.fillMaxSize().padding(start = SIDE, end = 2.dp, top = if (lines <= 1) 0.dp else ABOVE), ink,
        style = style, maxLines = lines.coerceAtLeast(1), softWrap = lines > 1, overflow = TextOverflow.Clip,
    )
}

/** One line in the month, or above the hours. [before] and [after] square off the end of something that goes on past the edge. */
@Composable
internal fun Chip(text: String, paint: BlockPaint, modifier: Modifier = Modifier, before: Boolean = false, after: Boolean = false) {
    val left = if (before) 0.dp else 4.dp
    val right = if (after) 0.dp else 4.dp
    Box(modifier.painted(paint, RoundedCornerShape(left, right, right, left)), contentAlignment = Alignment.CenterStart) {
        Text(text, Modifier.padding(horizontal = 3.dp), paint.ink, style = blockText().copy(fontWeight = FontWeight.Medium, hyphens = Hyphens.None), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }
}

/** What a block says to a screen reader, which can't see the colour or where it is. */
internal fun HarpyScope.spoken(booking: Booking, phoneEvents: List<PhoneEvent>): String {
    val block = booking.timeBlock()
    val name = data.titleOf(booking)
    val clashes = if (booking.isActive) data.bookings.clashesWith(booking).map { data.titleOf(it) } + phoneEvents.clashingWith(block).map { it.title } else emptyList()
    return listOfNotNull(
        name, booking.status.label.takeIf { booking.status != BookingStatus.CONFIRMED }, booking.playingTimes(), booking.venue.trim().ifEmpty { null },
        "leave ${booking.clock(block.leave)}".takeIf { booking.isActive && booking.travelMinutes > 0 }, clashes.takeIf { it.isNotEmpty() }?.let { "overlaps with ${it.joinToString(" and ")}" },
    ).joinToString(", ")
}

internal fun PhoneEvent.spoken(day: Long): String = listOf(title, timesOn(day), location.trim(), calendar).filter { it.isNotEmpty() }.joinToString(", ")
