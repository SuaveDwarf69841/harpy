package app.harpy.feature.bookings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.genreList
import app.harpy.data.genreNames
import app.harpy.data.harpName
import app.harpy.data.ownWords
import app.harpy.data.typeName
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.feature.clients.ActionButton
import app.harpy.feature.clients.ContactButtons
import app.harpy.feature.invoices.agreedCents
import app.harpy.feature.invoices.feeDetail
import app.harpy.feature.invoices.whatItTakes
import app.harpy.platform.directionsTo
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.Panel
import app.harpy.ui.Routes

/* The booking laid out like an event in Google Calendar: its colour beside its name, then an icon for each kind of detail. */

/** What it is and when, next to the colour it has in the calendar. */
@Composable
internal fun HarpyScope.EventHead(booking: Booking) = Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    val big = MaterialTheme.typography.headlineSmall
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.height(with(LocalDensity.current) { big.lineHeight.toDp() }), contentAlignment = Alignment.Center) {
        Box(Modifier.size(18.dp).painted(paintOf(booking), RoundedCornerShape(5.dp)))
    }
    Column(Modifier.weight(1f)) {
        Text(data.titleOf(booking), Modifier.semantics { heading() }, style = big)
        Text(booking.date.asFullDate(today), style = MaterialTheme.typography.bodyLarge)
        Text(booking.playingTimes(), style = MaterialTheme.typography.bodyLarge)
        // A booking with a name of its own would otherwise never say what the harpist typed here.
        val words = ownWords(booking.type == BookingType.OTHER, booking.otherType)
        if (words.isNotEmpty() && booking.title.isNotBlank()) Text(booking.typeName, style = MaterialTheme.typography.bodyMedium, color = quiet)
        val run = remember(data.bookings, booking) { data.bookings.runOf(booking) }
        if (run.size > 1) Text(
            "${booking.typeName} ${run.indexOfFirst { it.id == booking.id } + 1} of ${run.size}, until ${run.last().date.asShortDate(today)}",
            style = MaterialTheme.typography.bodyMedium, color = quiet,
        )
    }
}

/** Everything that is known about it, and somewhere to add what isn't. */
@Composable
internal fun HarpyScope.EventFacts(booking: Booking) = Panel {
    Fact(Icons.Outlined.Schedule, "Times") { DayPlan(booking) }
    Where(booking)
    Who(booking)
    Playing(booking)
    Genre(booking)
    Fee(booking)
    Description(booking)
}

@Composable
private fun Fact(icon: ImageVector, what: String, content: @Composable ColumnScope.() -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(14.dp)) {
    Icon(icon, what, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp), content = content)
}

/** A detail with more behind it. */
@Composable
private fun FactLink(title: String, detail: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
}

@Composable
private fun Where(booking: Booking) {
    val (venue, address) = booking.venue.trim() to booking.address.trim()
    if (venue.isEmpty() && address.isEmpty()) return
    val context = LocalContext.current
    Fact(Icons.Outlined.Place, "Where") {
        Column {
            if (venue.isNotEmpty()) Text(venue, style = MaterialTheme.typography.titleSmall)
            if (address.isNotEmpty()) Text(address, style = MaterialTheme.typography.bodyLarge)
        }
        ActionButton("Directions", Icons.Outlined.Directions) { context.directionsTo(listOf(venue, address).filter { it.isNotEmpty() }.joinToString(", ")) }
    }
}

@Composable
private fun HarpyScope.Who(booking: Booking) = Fact(Icons.Outlined.PersonOutline, "Client") {
    val client = data.client(booking.clientId)
    if (client == null) FactLink("No client yet", "Add one to send a quote or invoice") { go(Routes.editBooking(booking.id)) }
    else {
        FactLink(client.name, listOf(client.phone, client.email).filter { it.isNotBlank() }.joinToString("\n")) { go(Routes.client(client.id)) }
        ContactButtons(client)
    }
}

/** Which harp, and the PA. Until there is a harp it asks for one, as long as there is still time to load the right one. */
@Composable
private fun HarpyScope.Playing(booking: Booking) {
    val playing = booking.whatItTakes()
    val ahead = booking.status == BookingStatus.ENQUIRY || booking.status == BookingStatus.CONFIRMED
    if (booking.harpName == null && ahead && booking.type != BookingType.LESSON) Fact(Icons.Outlined.GraphicEq, "Harp") {
        FactLink("No harp chosen", if (booking.paCents != null) "Bringing the PA" else "Say which one you're playing") { go(Routes.editBooking(booking.id)) }
    } else if (playing.isNotEmpty()) Fact(Icons.Outlined.GraphicEq, "Harp") { Text(playing, style = MaterialTheme.typography.titleSmall) }
}

/** What music the client asked for, if they did. */
@Composable
private fun Genre(booking: Booking) {
    val count = booking.genreList.size
    if (count > 0) Fact(Icons.Outlined.MusicNote, "Music") {
        Column {
            Text(booking.genreNames, style = MaterialTheme.typography.titleSmall)
            Text(if (count == 1) "Genre requested" else "Genres requested", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HarpyScope.Fee(booking: Booking) {
    val fee = booking.agreedCents
    if (fee != null) Fact(Icons.Outlined.Payments, "Fee") {
        Column {
            Text(fee.asMoney(), style = MaterialTheme.typography.titleSmall)
            Text(data.feeDetail(booking), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else if (booking.wantsFee && data.invoicesCovering(booking.id).isEmpty()) Fact(Icons.Outlined.Payments, "Fee") {
        FactLink("No fee yet", if (booking.status == BookingStatus.ENQUIRY) "Add what you quoted, or what the client proposed" else "Add what you agreed on") { go(Routes.editBooking(booking.id)) }
    }
}

/** Lessons are usually charged from the price list, and a gift isn't charged at all. */
private val Booking.wantsFee: Boolean get() = type != BookingType.LESSON && !noCharge && (status == BookingStatus.ENQUIRY || status == BookingStatus.CONFIRMED)

/** All that the harpist has written about it. */
@Composable
private fun HarpyScope.Description(booking: Booking) = Fact(Icons.AutoMirrored.Outlined.Notes, "Description") {
    val written = listOf("Details" to booking.runningOrder, "Dress code" to booking.dressCode, "Getting the harp in" to booking.accessNotes, "Notes" to booking.notes)
    if (written.all { it.second.isBlank() }) FactLink("Add a description", "Details, dress code, getting the harp in and notes") { go(Routes.editBooking(booking.id)) }
    else written.forEach { (label, text) -> LabelledText(label, text.trim()) }
}
