package app.harpy.feature.followups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.domain.asLongDate
import app.harpy.domain.asTime
import app.harpy.domain.blockTime
import app.harpy.domain.timeBlock
import app.harpy.feature.bookings.DAY
import app.harpy.feature.bookings.weekday
import app.harpy.feature.bookings.what
import app.harpy.feature.reminders.minuteNow
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow

/*
 * Messages about a booking that are there whenever the harpist wants one, already written. Harpy
 * doesn't suggest these or remember that they were sent, unlike the ones in FollowUps.kt.
 */

/** [label] and [detail] are for the harpist, and the rest is for the client. */
data class ReadyMessage(val label: String, val detail: String, val subject: String, val text: String)

/** How long before it is time to leave, for a harpist who sets off early. */
private const val EARLY_MINUTES = 120

/** Later than planned by more than this is worth an apology. */
private const val LATE_MINUTES = 10

/** What there is to send about [booking]. [now] is in minutes since the epoch, local time, like a TimeBlock. */
fun HarpyData.readyMessages(booking: Booking, now: Long): List<ReadyMessage> {
    if (booking.status != BookingStatus.CONFIRMED || client(booking.clientId) == null || now >= booking.timeBlock().start) return emptyList()
    return listOfNotNull(onMyWay(booking, now), if (booking.type == BookingType.LESSON) lessonReminder(booking) else detailsNow(booking))
}

/** From a couple of hours before it is time to leave until the harpist should have started. */
fun HarpyData.onMyWay(booking: Booking, now: Long): ReadyMessage? {
    val block = booking.timeBlock()
    if (booking.status != BookingStatus.CONFIRMED || client(booking.clientId) == null) return null
    if (booking.travelMinutes == 0 || now !in block.leave - EARLY_MINUTES until block.start) return null
    // To the next five minutes, because nobody can promise the traffic.
    val there = (now + booking.travelMinutes + 4) / 5 * 5
    val late = there > block.arrive + LATE_MINUTES
    val at = there.blockTime()
    return ReadyMessage(
        "Say you're on your way", if (late) "Says sorry, you're running late and should be there at about $at" else "Says you should be there at about $at",
        "On my way",
        letter(booking.clientId!!, if (late) "I'm sorry, I'm running late. I'm on my way now, and should be there at about $at." else "I'm on my way, and should be there at about $at."),
    )
}

private fun HarpyData.lessonReminder(booking: Booking): ReadyMessage {
    val day = "${booking.date.weekday()} ${booking.date.asLongDate()}"
    val place = booking.venue.trim().let { if (it.isEmpty()) "" else ", at $it" }
    return ReadyMessage(
        "Send a reminder", "Says when the lesson is", "Harp lesson on ${booking.date.asLongDate()}",
        letter(booking.clientId!!, "This is a reminder of ${what(booking)} on $day at ${booking.startMinute.asTime()}$place. If that no longer suits you, please let me know as soon as you can."),
    )
}

private fun HarpyData.detailsNow(booking: Booking) =
    ReadyMessage("Check the details", "Sends what you have written down, and asks for what's missing", detailsSubject(booking), letter(booking.clientId!!, detailsText(booking)))

/** A row for each message. Tapping one shows what it says before it opens in another app. */
@Composable
fun HarpyScope.ReadyMessages(booking: Booking) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    // Worked out again on every tap, so that a screen left open doesn't promise an old time.
    val messages = data.readyMessages(booking, today * DAY + minuteNow())
    messages.forEach { ListRow(it.label, detail = it.detail, onClick = { open = it.label }) }
    messages.firstOrNull { it.label == open }?.let { ReadyMessageDialog(booking, it) { open = null } }
}

/** What the message says, and the ways to send it. */
@Composable
fun HarpyScope.ReadyMessageDialog(booking: Booking, message: ReadyMessage, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(message.label) },
    text = {
        // Only the words scroll, so that the buttons are in sight under a long message.
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(message.text, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
            MessageButtons(data.client(booking.clientId), message.subject, message.text)
        }
    },
    confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
)
