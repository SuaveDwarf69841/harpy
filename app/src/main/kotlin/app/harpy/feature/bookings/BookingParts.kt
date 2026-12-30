package app.harpy.feature.bookings

import androidx.compose.foundation.background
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.ui.HarpyScope
import app.harpy.ui.LARGE_TEXT

/** Names what a booking runs into once travel and setup are counted. Shows nothing when it is clear. */
@Composable
fun HarpyScope.ClashText(clashes: List<Booking>, phoneEvents: List<PhoneEvent>) {
    val names = clashes.map { data.titleOf(it) } + phoneEvents.map { "${it.title} (${it.calendar})" }
    if (names.isEmpty()) return
    val more = when (names.size) { 1 -> ""; 2 -> " and 1 other"; else -> " and ${names.size - 1} others" }
    Text("Overlaps with ${names.first()}$more", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
}

/** The day from leaving to getting home, hung on one string in the booking's colour. */
@Composable
fun DayPlan(booking: Booking) {
    val color = paintOf(booking).fill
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
