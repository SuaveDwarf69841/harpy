package app.harpy.feature.gigs

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.People
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.Gig
import app.harpy.data.HarpyData
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.domain.isActive
import app.harpy.ui.EmptyState
import app.harpy.ui.FirstFew
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings

const val GIGS_TITLE = "Originals Gigs"

/** Each gig with its booking. A booking can be missing for a moment after it is deleted. */
private fun HarpyData.gigsWithBookings(): List<Pair<Gig, Booking>> = gigs.mapNotNull { gig -> booking(gig.bookingId)?.let { gig to it } }

/** Gigs still to come, the next one first. */
fun HarpyData.gigsAhead(today: Long): List<Pair<Gig, Booking>> =
    gigsWithBookings().filter { (_, booking) -> booking.isActive && booking.date >= today }.sortedWith(compareBy({ it.second.date }, { it.second.startMinute }))

/** What to do next for a gig, such as "Next: Book the sound guy, by Fri 2 Jan". */
fun HarpyData.nextTaskText(gig: Gig, booking: Booking, today: Long): String {
    val next = tasksDue(gig, booking.date).firstOrNull() ?: return ""
    return "Next: ${next.title}, by ${(booking.date - next.daysBefore).asRelativeDate(today).replaceFirstChar { if (it == 'T' || it == 'Y') it.lowercaseChar() else it }}"
}

/** On Home: the gig coming up, or an invitation to plan one. */
@Composable
fun HarpyScope.GigsRow() {
    val next = data.gigsAhead(today).firstOrNull()
    ListRow(
        GIGS_TITLE, onClick = { go(Routes.GIGS) },
        detail = if (next == null) "Plan a gig you host, such as Folk in the Yard" else {
            val (gig, booking) = next
            listOf("${data.titleOf(booking)}, ${booking.date.asShortDate(today)}. ${data.gigProgress(gig.id).text}.", data.nextTaskText(gig, booking, today)).filter { it.isNotEmpty() }.joinToString("\n")
        },
    )
}

/** On a booking: the way to its plan, or to making one for an event that no client is paying for. */
@Composable
fun HarpyScope.GigPlanRow(booking: Booking) {
    val gig = data.gigOf(booking.id)
    if (gig != null) ListRow("Your gig plan", detail = data.gigProgress(gig.id).text, onClick = { go(Routes.gig(gig.id)) })
    else if (booking.isActive && booking.date >= today && booking.clientId == null && booking.type in listOf(BookingType.EVENT, BookingType.OTHER)) {
        ListRow("Are you putting this on yourself?", detail = "Plan it in $GIGS_TITLE, with a to-do list, musicians and tickets", onClick = { go(Routes.editGig(bookingId = booking.id)) })
    }
}

/** The gigs the harpist hosts, with who plays at them and the demos they are sent. */
@Composable
fun HarpyScope.GigsScreen() = Screen(
    GIGS_TITLE, ::back,
    floatingAction = { ExtendedFloatingActionButton(onClick = { go(Routes.editGig()) }, icon = { Icon(Icons.Filled.Add, "Plan a gig") }, text = { Text("Plan a gig") }) },
) { padding ->
    val ahead = data.gigsAhead(today)
    val past = data.gigsWithBookings().filter { it !in ahead }.sortedByDescending { it.second.date }
    ScrollBody(padding) {
        QuickActions(
            listOf(
                QuickAction("Musicians", Icons.Outlined.People) { go(Routes.MUSICIANS) },
                QuickAction("Demos", Icons.Outlined.GraphicEq) { go(Routes.demos()) },
            ),
        )
        if (ahead.isEmpty()) EmptyState("No gigs coming up", "Plan one, and Harpy works out what has to be done and by when, from booking the venue to laying out the rugs.")
        ahead.forEach { (gig, booking) -> GigRow(gig, booking) }
        if (past.isNotEmpty()) {
            SectionTitle("Earlier gigs")
            FirstFew(past, "Show all ${past.size}") { (gig, booking) -> GigRow(gig, booking) }
        }
        Spacer(Modifier.height(64.dp))
    }
}

@Composable
private fun HarpyScope.GigRow(gig: Gig, booking: Booking) {
    val ahead = booking.isActive && booking.date >= today
    ListRow(
        data.titleOf(booking), trailing = booking.date.asRelativeDate(today), trailingDetail = if (booking.isActive) "" else booking.status.label,
        detail = listOf(booking.venue, data.gigProgress(gig.id).text, if (ahead) data.nextTaskText(gig, booking, today) else "").filter { it.isNotBlank() }.joinToString("\n"),
        string = if (booking.isActive) MaterialTheme.strings.of(booking.type) else MaterialTheme.colorScheme.outline, onClick = { go(Routes.gig(gig.id)) },
    )
}
