package app.harpy.feature.bookings

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.ownWords
import app.harpy.data.typeName
import app.harpy.domain.FinancialYear
import app.harpy.domain.asDuration
import app.harpy.domain.asKm
import app.harpy.domain.asLongDate
import app.harpy.domain.asShortDate
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.feature.expenses.sameDrive
import app.harpy.feature.clients.ActionButton
import app.harpy.feature.clients.BillingButtons
import app.harpy.feature.clients.ContactButtons
import app.harpy.feature.clients.InvoiceRow
import app.harpy.feature.contracts.BookingContractRow
import app.harpy.feature.email.EmailSection
import app.harpy.feature.followups.ReadyMessages
import app.harpy.feature.followups.TellPanel
import app.harpy.feature.gigs.GigPlanRow
import app.harpy.feature.invoices.isUnbilled
import app.harpy.feature.music.setListSummary
import app.harpy.feature.phonecalendar.PhoneEventRow
import app.harpy.feature.phonecalendar.clashingWith
import app.harpy.feature.phonecalendar.phoneEvents
import app.harpy.feature.students.NoteCard
import app.harpy.feature.students.noteOf
import app.harpy.feature.students.practiceBefore
import app.harpy.platform.directionsTo
import app.harpy.ui.ChoiceField
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings
import app.harpy.ui.tempo

/** One booking: times, venue, client, notes, and links to its set list, packing list and invoices. */
@Composable
fun HarpyScope.BookingScreen(id: Long) {
    val booking = data.booking(id) ?: return
    val clashes = if (booking.isActive) data.bookings.clashesWith(booking) else emptyList()
    Screen(
        "Booking", ::back,
        actions = { IconButton(onClick = { go(Routes.editBooking(id)) }) { Icon(Icons.Outlined.Edit, "Edit booking") } },
    ) { padding ->
        ScrollBody(padding) {
            Column {
                Text(data.titleOf(booking), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(booking.date.asFullDate(today), style = MaterialTheme.typography.tempo, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // A booking with a name of its own would otherwise never say what the harpist typed here.
                val words = ownWords(booking.type == BookingType.OTHER, booking.otherType)
                if (words.isNotEmpty() && booking.title.isNotBlank()) Text(booking.typeName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val run = remember(data.bookings, booking) { data.bookings.runOf(booking) }
                if (run.size > 1) Text(
                    "${booking.typeName} ${run.indexOfFirst { it.id == id } + 1} of ${run.size}, until ${run.last().date.asShortDate(today)}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Status(booking)
            data.toTell(today).firstOrNull { item -> item.changes.any { it.booking.id == id } }?.let { TellPanel(it) }
            Settling(booking)

            clashes.forEach { other ->
                ListRow(
                    "Overlaps with ${data.titleOf(other)}", detail = "Counting travel and setup, ${other.clock(other.daySteps().first().at)} to ${other.clock(other.daySteps().last().at)}",
                    string = MaterialTheme.colorScheme.error, onClick = { go(Routes.booking(other.id)) },
                )
            }
            if (booking.isActive) {
                val block = booking.timeBlock()
                phoneEvents(Math.floorDiv(block.leave, DAY.toLong()), Math.floorDiv(block.home, DAY.toLong())).clashingWith(block).forEach { PhoneEventRow(it, booking.date, clash = true) }
            }
            GigPlanRow(booking)
            Panel { DayPlan(booking) }
            Lesson(booking)
            Venue(booking)
            ClientPanel(booking)

            if (listOf(booking.runningOrder, booking.dressCode, booking.notes).any { it.isNotBlank() }) {
                SectionTitle("On the day")
                Panel {
                    LabelledText("Running order", booking.runningOrder)
                    LabelledText("Dress code", booking.dressCode)
                    LabelledText("Notes", booking.notes)
                }
            }

            data.client(booking.clientId)?.let { EmailSection(it, booking) }

            SectionTitle("Get ready")
            ListRow(
                if (booking.type == BookingType.LESSON) "Music" else "Set list", onClick = { go(Routes.setList(id)) },
                detail = data.setListSummary(id),
            )
            val packing = data.packingFor(id)
            ListRow(
                "Packing list", onClick = { go(Routes.packing(id)) },
                detail = when {
                    packing.isEmpty() -> "Nothing to pack yet"
                    packing.all { it.packed } -> "All packed"
                    else -> "${packing.count { it.packed }} of ${packing.size} packed"
                },
            )

            SectionTitle("Money")
            val invoices = data.invoicesCovering(id)
            invoices.forEach { invoice ->
                val payer = data.client(invoice.clientId)?.takeIf { it.id != booking.clientId }
                InvoiceRow(invoice, if (payer == null) invoice.kind.label else "${invoice.kind.label}, made out to ${payer.name}")
            }
            if (invoices.isEmpty()) Text(if (booking.noCharge) "This one doesn't need an invoice." else "No quote or invoice yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!booking.noCharge) BillingButtons(booking.clientId, id)
            if (booking.noCharge) TextButton(onClick = { write { bookings().setNoCharge(listOf(id), false) } }) { Text("Charge for it after all") }
            else if (invoices.isEmpty() && data.isUnbilled(booking)) TextButton(onClick = { write { bookings().setNoCharge(listOf(id), true) } }) { Text("It doesn't need an invoice") }
            BookingContractRow(booking)
            Trip(booking)
            val inRun = data.bookings.runOf(booking).size > 1
            ListRow(
                if (inRun) "Add more ${booking.things()}" else "Book again", detail = if (inRun) "Carries on from the last one in this run" else "The same details on another day",
                onClick = { go(Routes.editBooking(again = id)) },
            )
        }
    }
}

/** Cancelling or confirming a booking in a run can take the later ones with it. */
@Composable
private fun HarpyScope.Status(booking: Booking) {
    var asked by rememberSaveable { mutableStateOf<BookingStatus?>(null) }
    fun change(to: BookingStatus, wholeRun: Boolean = false) = write<Long> { save(BookingForm(booking.copy(status = to)), wholeRun) }
    ChoiceField("Status", booking.status, BookingStatus.entries, { it.label }, { to ->
        if (data.bookings.runChange(booking, booking.copy(status = to)).count > 0) asked = to else change(to)
    })
    asked?.let { to ->
        ChangeRunDialog(
            booking, data.bookings.runChange(booking, booking.copy(status = to)), cancelling = to == BookingStatus.CANCELLED,
            onOne = { asked = null; change(to) }, onLater = { asked = null; change(to, wholeRun = true) }, onDismiss = { asked = null },
        )
    }
}

/** Whose lesson it is, and the notes from it. Before the lesson, what they were asked to practise. */
@Composable
private fun HarpyScope.Lesson(booking: Booking) {
    if (booking.type != BookingType.LESSON) return
    SectionTitle("Student")
    val student = data.student(booking.studentId)
    if (student == null) {
        ListRow("No student chosen", detail = "Choose one to keep notes on their progress", onClick = { go(Routes.editBooking(booking.id)) })
        return
    }
    ListRow(student.name, detail = student.level, onClick = { go(Routes.student(student.id)) })
    val note = data.noteOf(booking)
    if (note != null) {
        NoteCard(note)
        return
    }
    data.practiceBefore(student.id, booking.date)?.let { Panel { LabelledText("Practice set on ${it.date.asShortDate(today)}", it.practice) } }
    if (booking.isActive && booking.date <= today) {
        ListRow("Add lesson notes", detail = "What you covered, and what to practise", onClick = { go(Routes.editLessonNote(studentId = student.id, bookingId = booking.id)) })
    }
}

private fun count(n: Int, thing: String) = if (n == 1) "1 $thing" else "$n ${thing}s"

@Composable
private fun Venue(booking: Booking) {
    if (booking.venue.isBlank() && booking.address.isBlank() && booking.accessNotes.isBlank()) return
    val context = LocalContext.current
    SectionTitle("Where")
    Panel {
        if (booking.venue.isNotBlank()) Text(booking.venue, style = MaterialTheme.typography.titleMedium)
        if (booking.address.isNotBlank()) Text(booking.address, style = MaterialTheme.typography.bodyLarge)
        LabelledText("Getting the harp in", booking.accessNotes)
        val place = listOf(booking.venue, booking.address).filter { it.isNotBlank() }.joinToString(", ")
        if (place.isNotBlank()) ActionButton("Directions", Icons.Outlined.Directions) { context.directionsTo(place) }
    }
}

@Composable
private fun HarpyScope.ClientPanel(booking: Booking) {
    SectionTitle("Client")
    val client = data.client(booking.clientId)
    if (client == null) {
        ListRow("No client yet", detail = "Add one to send a quote or invoice", onClick = { go(Routes.editBooking(booking.id)) })
    } else {
        ListRow(client.name, detail = listOf(client.phone, client.email).filter { it.isNotBlank() }.joinToString("\n"), onClick = { go(Routes.client(client.id)) })
        ContactButtons(client)
        ReadyMessages(booking)
    }
}

/** The drive counts towards the tax claim only once it is in the trip log. What is logged stays when a booking is called off, as they may have set out. */
@Composable
private fun HarpyScope.Trip(booking: Booking) {
    fun day(logged: Long) = if (logged == booking.date) "" else logged.asLongDate()
    val trips = data.trips.filter { it.bookingId == booking.id }
    trips.forEach {
        ListRow("Drive logged", detail = if (booking.isActive) day(it.date) else "Still in your trip log. Delete it if you didn't go.", trailing = it.kmTenths.asKm(), onClick = { go(Routes.editTrip(it.id)) })
    }
    data.homeHours.filter { it.bookingId == booking.id && it.minutes > 0 && (!booking.isActive || it.date != booking.date) }.forEach {
        ListRow(
            "Counted as time at home", detail = if (booking.isActive) day(it.date) else "Still in your hours at home. Delete it if you didn't teach.",
            trailing = it.minutes.asDuration(), onClick = { go(Routes.inYear(Routes.HOME_HOURS, FinancialYear.of(it.date).endYear)) },
        )
    }
    val same = if (booking.isActive) data.sameDrive(booking).mapTo(mutableSetOf()) { it.id } else emptySet()
    val shared = data.trips.firstOrNull { it.bookingId in same }
    when {
        trips.isNotEmpty() -> {}
        shared != null -> ListRow("Drive logged", detail = "With ${data.titleOf(data.booking(shared.bookingId)!!)}, on the same visit", trailing = shared.kmTenths.asKm(), onClick = { go(Routes.editTrip(shared.id)) })
        booking.isActive && booking.date <= today && booking.returnKmTenths > 0 ->
            ListRow("Log the drive", detail = "${booking.returnKmTenths.asKm()} return, for your tax records", onClick = { go(Routes.editTrip(bookingId = booking.id)) })
    }
}
