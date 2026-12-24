package app.harpy.feature.followups

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.feature.bookings.ToTell
import app.harpy.feature.bookings.summary
import app.harpy.feature.bookings.toTell
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel

/** For the list of clients to write to. A funeral is only offered on the booking itself. */
fun HarpyData.toTellAbout(today: Long): List<ToTell> = toTell(today).filter { item -> item.changes.any { it.booking.type != BookingType.FUNERAL } }

fun ToTell.title(): String = "Let ${client.name.trim().ifBlank { "your client" }} know"

/** A client who hasn't heard about a change, with the message to send them. */
@Composable
fun HarpyScope.TellPanel(item: ToTell, onOpen: (() -> Unit)? = null) = Panel(onClick = onOpen) {
    Text(item.title(), style = MaterialTheme.typography.titleSmall)
    Text(item.summary(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    MessageButtons(item.client, item.subject, item.message)
    TextButton(onClick = { write<Unit> { bookings().forgetChanges(item.changes.map { it.booking.id }) } }, Modifier.align(Alignment.End)) { Text("They know") }
}
