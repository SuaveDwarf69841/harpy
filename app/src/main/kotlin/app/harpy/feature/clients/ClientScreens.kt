package app.harpy.feature.clients

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.Student
import app.harpy.data.typeInSentence
import app.harpy.data.typeName
import app.harpy.domain.asMoney
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asTime
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.upcoming
import app.harpy.feature.email.EmailSection
import app.harpy.feature.students.nextLesson
import app.harpy.feature.invoices.CreditRows
import app.harpy.feature.invoices.LessonsToBillRow
import app.harpy.feature.invoices.greeting
import app.harpy.feature.paper.filled
import app.harpy.feature.paper.spacedAbn
import app.harpy.feature.settings.abnProblem
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.platform.directionsTo
import app.harpy.feature.reminders.minuteNow
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.Field
import app.harpy.ui.FirstFew
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.catchUp
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings

@Composable
fun HarpyScope.ClientsScreen() {
    var search by rememberSaveable { mutableStateOf("") }
    var studentsChosen by rememberSaveable { mutableStateOf(false) }
    val teaching = studentsChosen && data.students.isNotEmpty()
    Screen(
        "Clients", ::back,
        floatingAction = {
            ExtendedFloatingActionButton(onClick = { go(Routes.editClient()) }, icon = { Icon(Icons.Filled.Add, "Add client") }, text = { Text("Add client") })
        },
    ) { padding ->
        val shown = remember(data.clients, data.clientContacts, data.students, search) { data.clients.matching(search, data.students, data.clientContacts) }
        val students = remember(data.students, search) { data.students.filter { it.name.contains(search.trim(), ignoreCase = true) } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (data.clients.isEmpty()) {
                item { EmptyState("No clients yet", "Add the people who book you, and their bookings and invoices will be kept together here.") }
            } else {
                if (data.students.isNotEmpty()) item { ChoiceChips(teaching, listOf(false, true), { if (it) "Students" else "Clients" }, { studentsChosen = it }) }
                item { Field(if (teaching) "Search by name" else "Search by name, phone or email", search, { search = it }, capitals = KeyboardCapitalization.Words) }
                if (teaching && students.isEmpty()) item { EmptyState("No match", "No student has “${search.trim()}” in their name.") }
                if (!teaching && shown.isEmpty()) item { EmptyState("No match", "No client has “${search.trim()}” in their name, phone or email.") }
            }
            if (teaching) items(students, key = { "student ${it.id}" }) { StudentRow(it) }
            else items(shown, key = { it.id }) { client ->
                val next = data.nextBookingFor(client.id, today, minuteNow())
                val owed = data.owedBy(client.id, today)
                ListRow(
                    client.name, detail = listOf(client.worksFor, data.foundBy(client, search)?.inOneLine.orEmpty(), if (next != null) "${next.date.asRelativeDate(today)}, ${next.typeInSentence}" else client.phone.ifBlank { client.email }).filled().joinToString("\n"),
                    trailing = if (owed > 0) owed.asMoney() else "", trailingDetail = if (owed > 0) "Owing" else "",
                    trailingDetailColor = MaterialTheme.strings.warning, onClick = { go(Routes.client(client.id)) },
                )
            }
        }
    }
}

/** Contact details, with the client's bookings and invoices. */
@Composable
fun HarpyScope.ClientScreen(id: Long) {
    val client = data.client(id) ?: return
    val context = LocalContext.current
    Screen(
        client.name, ::back,
        actions = { IconButton(onClick = { go(Routes.editClient(id)) }) { Icon(Icons.Outlined.Edit, "Edit client") } },
    ) { padding ->
        val bookings = data.allBookingsOf(id)
        val ahead = bookings.upcoming(today)
        val past = (bookings - ahead.toSet()).sortedByDescending { it.timeBlock().start }
        val invoices = data.invoicesOf(id, today)
        val phones = data.phonesOf(client).ownLines()
        val emails = data.emailsOf(client).ownLines()
        ScrollBody(padding) {
            ContactButtons(client)
            Panel {
                if (listOf(client.greetingName, phones, emails, client.address, client.notes).all { it.isBlank() }) {
                    Text("No contact details yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LabelledText("Called", client.greetingName)
                LabelledText("Phone", phones)
                LabelledText("Email", emails)
                LabelledText("Address", client.address)
                LabelledText("Notes", client.notes)
                if (client.address.isNotBlank()) ActionButton("Directions", Icons.Outlined.Directions) { context.directionsTo(client.address) }
            }
            val people = data.peopleFor(id)
            if (people.isNotEmpty()) {
                SectionTitle("Other contacts")
                people.forEach { PersonPanel(it) }
            }
            if (client.hasBusinessDetails) {
                SectionTitle("Business details")
                Panel {
                    LabelledText("Business name", client.businessName)
                    LabelledText("ABN", spacedAbn(client.abn))
                    LabelledText("Email for invoices", client.invoiceEmail)
                    LabelledText("Address for invoices", client.invoiceAddress)
                }
            }

            val students = data.studentsOf(id)
            // Most clients never have lessons, so this only shows for the ones who might.
            if (students.isNotEmpty() || bookings.isEmpty() || data.bookingsOf(id).any { it.type == BookingType.LESSON }) {
                SectionTitle("Students") { TextButton(onClick = { go(Routes.editStudent(clientId = id)) }) { Text("Add student") } }
                if (students.isEmpty()) Text("Add one to keep notes on their lessons.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                students.forEach { StudentRow(it) }
            }

            SectionTitle("Bookings") { TextButton(onClick = { go(Routes.editBooking(clientId = id)) }) { Text("Add booking") } }
            if (bookings.isEmpty()) Text("No bookings yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FirstFew(ahead, "Show all ${ahead.size} coming up") { ClientBooking(it, id) }
            if (past.isNotEmpty()) {
                // A cancelled one is in here even when its day is still to come.
                val which = if (past.any { !it.isActive }) "past and cancelled" else "past"
                if (ahead.isNotEmpty()) SectionTitle("${which.replaceFirstChar(Char::uppercase)} bookings")
                FirstFew(past, "Show all ${past.size} $which bookings") { ClientBooking(it, id) }
            }

            EmailSection(client)

            SectionTitle("Quotes and invoices")
            val owed = data.owedBy(id, today)
            LessonsToBillRow(id)
            CreditRows(id)
            if (owed > 0) Panel { FactRow("Still owed to you", owed.asMoney(), strong = true) }
            val others = data.madeOutToOthers(id)
            if (invoices.isEmpty() && others.isEmpty()) Text("No quotes or invoices yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FirstFew(invoices, "Show all ${invoices.size}") { InvoiceRow(it) }
            FirstFew(others, "Show all ${others.size} made out to others") { InvoiceRow(it, "${it.kind.label}, made out to ${data.client(it.clientId)?.name.orEmpty()}") }
            BillingButtons(id)
        }
    }
}

/** A student, with their level and next lesson. */
@Composable
internal fun HarpyScope.StudentRow(student: Student) {
    val next = data.nextLesson(student.id, today, minuteNow())
    ListRow(
        student.name, detail = student.level.ifBlank { data.client(student.clientId)?.name.orEmpty() },
        trailing = next?.date?.asRelativeDate(today).orEmpty(), trailingDetail = next?.startMinute?.asTime().orEmpty(), onClick = { go(Routes.student(student.id)) },
    )
}

@Composable
private fun HarpyScope.ClientBooking(booking: Booking, clientId: Long) = ListRow(
    // The client's own name is already at the top of the screen.
    booking.title.ifBlank { listOfNotNull(booking.typeName, data.student(booking.studentId)?.name).joinToString(", ") },
    detail = listOf(booking.venue, data.otherClient(booking, clientId)).filled().joinToString("\n"),
    trailing = booking.date.asRelativeDate(today),
    trailingDetail = if (booking.status == BookingStatus.CONFIRMED) booking.startMinute.asTime() else booking.status.label,
    trailingDetailColor = if (booking.status == BookingStatus.ENQUIRY) MaterialTheme.strings.warning else Color.Unspecified,
    string = if (booking.isActive) MaterialTheme.strings.of(booking.type) else MaterialTheme.colorScheme.outline,
    onClick = { go(Routes.booking(booking.id)) },
)

/** Who the paperwork is made out to, when that isn't the client themselves. */
@Composable
private fun BusinessFields(client: Client, onChange: (Client) -> Unit) {
    Field(
        "Business name", client.businessName, { onChange(client.copy(businessName = it)) }, capitals = KeyboardCapitalization.Words,
        help = "Invoices and contracts are made out to this" + if (client.worksFor.isEmpty() || client.name.isBlank()) "" else ", for the attention of ${client.name.trim()}",
    )
    Field("ABN", client.abn, { onChange(client.copy(abn = it)) }, keyboard = KeyboardType.Number, error = abnProblem(client.abn))
    Field(
        "Email for invoices", client.invoiceEmail, { onChange(client.copy(invoiceEmail = it)) }, keyboard = KeyboardType.Email,
        help = "Invoices and receipts go here. Leave it empty to use the email above.",
    )
    Field(
        "Address for invoices", client.invoiceAddress, { onChange(client.copy(invoiceAddress = it)) }, lines = 2, capitals = KeyboardCapitalization.Words,
        help = "Leave it empty to use the address above",
    )
}

@Composable
fun HarpyScope.EditClientScreen(id: Long) {
    if (id != 0L && data.client(id) == null) return
    val original by rememberDraft { data.client(id) ?: Client() }
    var draft by rememberDraft { original }
    val contactsAtFirst by rememberDraft { data.contactsOf(id) }
    var contacts by rememberDraft { contactsAtFirst }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var business by rememberSaveable { mutableStateOf(original.hasBusinessDetails) }

    fun save() {
        tried = true
        if (draft.name.isBlank() || saving) return
        saving = true
        val edited = catchUp(original, draft, data.client(id)).trimmed()
        val people = caughtUp(contactsAtFirst, contacts, data.contactsOf(id))
        write(then = { saved: Long -> if (id == 0L) replaceWith(Routes.client(saved)) else back() }) { saveClient(edited, people) }
    }

    Screen(
        if (id == 0L) "New client" else "Edit client", rememberDiscardGuard(draft != original || contacts.filterNot { it.isEmpty } != contactsAtFirst, ::back),
        bottomBar = { SaveBar(if (id == 0L) "Add client" else "Save") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            ClientBasics(draft, { draft = it }, nameError = if (tried && draft.name.isBlank()) "Add a name so you can find them again." else "")
            Field(
                "What to call them", draft.greetingName, { draft = draft.copy(greetingName = it) }, capitals = KeyboardCapitalization.Words,
                help = if (draft.name.isBlank()) "Used in messages. Leave it empty to use their whole name." else "Messages start with “${greeting(draft)}”",
            )
            ContactFields(draft, contacts) { contacts = it }
            Field("Address", draft.address, { draft = draft.copy(address = it) }, lines = 2, capitals = KeyboardCapitalization.Words, help = "Printed on their invoices")
            Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 3)
            SectionTitle("Business details") { if (!business) TextButton(onClick = { business = true }) { Text("Add business") } }
            if (business) BusinessFields(draft) { draft = it }
            else Text("For a venue, agency, school or company. Its name and ABN go on their invoices.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (id != 0L) {
                if (data.canDeleteClient(id)) {
                    TextButton(onClick = { deleting = true }) { Text("Delete client", color = MaterialTheme.colorScheme.error) }
                } else {
                    Text(
                        "This client can't be deleted while they have bookings, invoices, contracts or students.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (deleting) {
        ConfirmDialog(
            "Delete ${original.name}?", "Their contact details and notes will be removed. $DELETED_NOTE", "Delete",
            onConfirm = { deleting = false; delete("Client, ${original.name}", then = ::backTwice) { clients().delete(original) } },
            onDismiss = { deleting = false },
        )
    }
}
