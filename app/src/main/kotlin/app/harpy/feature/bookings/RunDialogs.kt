package app.harpy.feature.bookings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import app.harpy.data.Booking
import app.harpy.data.BookingType

/** Asks whether a change is for one booking or for the later ones in its run too. */
@Composable
fun RunDialog(title: String, text: String, later: Int, onOne: () -> Unit, onLater: () -> Unit, onDismiss: () -> Unit, dismiss: String = "Cancel") = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = onLater) { Text("This and $later later") } },
    dismissButton = {
        TextButton(onClick = onOne) { Text("Only this one") }
        TextButton(onClick = onDismiss) { Text(dismiss) }
    },
)

/** For a change to a booking in a run, saying what it would do to the rest. [cancelling] is when the change calls it off. */
@Composable
fun ChangeRunDialog(booking: Booking, change: RunChange, cancelling: Boolean, onOne: () -> Unit, onLater: () -> Unit, onDismiss: () -> Unit) = if (!cancelling) RunDialog(
    "Change the later ${booking.things()} too?",
    "The same change can be made to the rest of this run. Any you've changed on their own keep their own details." + when (change.newClashes) {
        0 -> ""
        1 -> "\n\nOne of them would then overlap with something else you have on."
        else -> "\n\n${change.newClashes} of them would then overlap with something else you have on."
    },
    change.count, onOne, onLater, onDismiss,
) else RunDialog(
    "Cancel the later ${booking.things()} too?", "You can call off the rest of this run as well, or only this one.",
    // "Cancel" would look like a way to call it off.
    change.count, onOne, onLater, onDismiss, dismiss = "Keep it",
)

/** For invoices and contracts that were written for the old day or details. */
@Composable
fun FollowOnDialog(things: Int, text: String, onChange: () -> Unit, onLeave: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (things == 1) "Change this too?" else "Change these too?") },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = onChange) { Text(if (things == 1) "Change it" else "Change them") } },
    dismissButton = { TextButton(onClick = onLeave) { Text(if (things == 1) "Leave it" else "Leave them") } },
)

fun Booking.things(): String = if (type == BookingType.LESSON) "lessons" else "bookings"
