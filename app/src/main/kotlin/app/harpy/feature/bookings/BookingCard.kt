package app.harpy.feature.bookings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.feature.phonecalendar.clashingWith
import app.harpy.ui.HarpyScope
import app.harpy.ui.LARGE_TEXT
import app.harpy.ui.Routes
import app.harpy.ui.StringBead
import app.harpy.ui.strings

/** A booking in the day list, with its whole block drawn against [span], the hours the day covers. */
@Composable
fun HarpyScope.BookingCard(booking: Booking, day: Long, span: LongRange, phoneEvents: List<PhoneEvent>) {
    val block = booking.timeBlock()
    val color = if (booking.isActive) MaterialTheme.strings.of(booking.type) else MaterialTheme.colorScheme.outline
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            Modifier.clickable { go(Routes.booking(booking.id)) }.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StringBead(color, open = booking.status == BookingStatus.ENQUIRY, overhang = 0.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(data.titleOf(booking), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    if (booking.status != BookingStatus.CONFIRMED) StatusText(booking.status)
                }
                Text(booking.playingTimes() + if (booking.date < day) ", from the day before" else "", style = MaterialTheme.typography.bodyMedium)
                if (booking.venue.isNotBlank()) Text(booking.venue, style = MaterialTheme.typography.bodyMedium, color = quiet)
                if (booking.isActive) {
                    if (booking.travelMinutes + booking.setupMinutes > 0) {
                        BlockBar(booking, span, color, Modifier.fillMaxWidth().padding(vertical = 6.dp).height(14.dp))
                        val leave = "${if (booking.travelMinutes > 0) "Leave" else "Set up from"} ${booking.clock(block.leave)}"
                        Text(
                            leave + if (booking.travelMinutes > 0) ", home ${booking.clock(block.home)}" else "",
                            style = MaterialTheme.typography.labelMedium, color = quiet,
                        )
                    }
                    ClashText(data.bookings.clashesWith(booking), phoneEvents.clashingWith(block))
                }
            }
        }
    }
}

@Composable
fun StatusText(status: BookingStatus) = Text(
    status.label, style = MaterialTheme.typography.labelMedium,
    color = when (status) {
        BookingStatus.ENQUIRY -> MaterialTheme.strings.warning
        BookingStatus.CONFIRMED, BookingStatus.COMPLETED -> MaterialTheme.strings.good
        BookingStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
    },
)

/** Names what a booking runs into once travel and setup are counted. Shows nothing when it is clear. */
@Composable
fun HarpyScope.ClashText(clashes: List<Booking>, phoneEvents: List<PhoneEvent>) {
    val names = clashes.map { data.titleOf(it) } + phoneEvents.map { "${it.title} (${it.calendar})" }
    if (names.isEmpty()) return
    val more = when (names.size) { 1 -> ""; 2 -> " and 1 other"; else -> " and ${names.size - 1} others" }
    Text("Overlaps with ${names.first()}$more", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
}

/** A plucked string: thin while travelling, thicker for setup, full while playing. */
@Composable
private fun BlockBar(booking: Booking, span: LongRange, color: Color, modifier: Modifier) {
    val block = booking.timeBlock()
    Canvas(modifier) {
        val total = (span.last - span.first).coerceAtLeast(1).toFloat()
        val y = size.height / 2
        fun part(from: Long, to: Long, thick: Dp, paint: Color, cap: StrokeCap = StrokeCap.Butt) {
            if (to <= from) return
            val inset = if (cap == StrokeCap.Round) thick.toPx() / 2 else 0f
            val x1 = (from - span.first) / total * size.width + inset
            val x2 = ((to - span.first) / total * size.width - inset).coerceAtLeast(x1 + 1f)
            drawLine(paint, Offset(x1, y), Offset(x2, y), thick.toPx(), cap)
        }
        part(block.leave, block.home, 2.dp, color.copy(alpha = 0.55f))
        part(block.arrive, block.start, 7.dp, color.copy(alpha = 0.45f))
        part(block.start, block.end, 14.dp, color, StrokeCap.Round)
    }
}

/** The day from leaving to getting home, hung on one string. */
@Composable
fun DayPlan(booking: Booking) {
    val color = MaterialTheme.strings.of(booking.type)
    val steps = booking.daySteps()
    // Beside large text a time breaks in two, so it goes above its step.
    val large = LocalDensity.current.fontScale > LARGE_TEXT
    Column(Modifier.fillMaxWidth()) {
        steps.forEachIndexed { i, step ->
            val last = i == steps.lastIndex
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (!large) Text(booking.clock(step.at), Modifier.width(92.dp), style = MaterialTheme.typography.titleSmall)
                Box(Modifier.width(14.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    if (i > 0) StringPart(steps[i - 1].playing, color, Modifier.height(11.dp))
                    if (!last) StringPart(step.playing, color, Modifier.padding(top = 11.dp).fillMaxHeight())
                    Box(Modifier.padding(top = 5.dp).size(12.dp).background(color, CircleShape))
                }
                Column(Modifier.weight(1f).padding(bottom = if (last) 0.dp else 14.dp)) {
                    if (large) Text(booking.clock(step.at), style = MaterialTheme.typography.titleSmall)
                    Text(step.label, style = MaterialTheme.typography.bodyLarge)
                    if (step.length.isNotBlank()) Text(step.length, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun StringPart(playing: Boolean, color: Color, modifier: Modifier) =
    Box(modifier.width(if (playing) 6.dp else 2.dp).background(if (playing) color else color.copy(alpha = 0.5f)))
