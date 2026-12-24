package app.harpy.feature.clients

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.Client
import app.harpy.domain.asMoney
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asTime
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.upcoming
import app.harpy.platform.directionsTo
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings

@Composable
fun HarpyScope.ClientsScreen() {
    var search by rememberSaveable { mutableStateOf("") }
    Screen(
        "Clients", ::back,
        floatingAction = {
            ExtendedFloatingActionButton(onClick = { go(Routes.editClient()) }, icon = { Icon(Icons.Filled.Add, "Add client") }, text = { Text("Add client") })
        },
    ) { padding ->
        val shown = remember(data.clients, search) { data.clients.matching(search) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (data.clients.isEmpty()) {
                item { EmptyState("No clients yet", "Add the people who book you, and their bookings and invoices will be kept together here.") }
            } else {
                item { Field("Search by name, phone or email", search, { search = it }, capitals = KeyboardCapitalization.Words) }
                if (shown.isEmpty()) item { EmptyState("No match", "No client has “${search.trim()}” in their name, phone or email.") }
            }
            items(shown, key = { it.id }) { client ->
                val next = data.nextBookingFor(client.id, today)
                val owed = data.owedBy(client.id, today)
                ListRow(
                    client.name, detail = if (next != null) "${next.date.asRelativeDate(today)}, ${next.type.label.lowercase()}" else client.phone.ifBlank { client.email },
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
        val bookings = data.bookings.filter { it.clientId == id }
        val ahead = bookings.upcoming(today)
        val past = (bookings - ahead.toSet()).sortedByDescending { it.timeBlock().start }
        val invoices = data.invoices.filter { it.clientId == id }
        ScrollBody(padding) {
            ContactButtons(client)
            Panel {
                if (listOf(client.phone, client.email, client.address, client.notes).all { it.isBlank() }) {
                    Text("No contact details yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LabelledText("Phone", client.phone)
                LabelledText("Email", client.email)
                LabelledText("Address", client.address)
                LabelledText("Notes", client.notes)
                if (client.address.isNotBlank()) ActionButton("Directions", Icons.Outlined.Directions) { context.directionsTo(client.address) }
            }

            SectionTitle("Bookings") { TextButton(onClick = { go(Routes.editBooking(clientId = id)) }) { Text("Add booking") } }
            if (bookings.isEmpty()) Text("No bookings yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ahead.forEach { ClientBooking(it) }
            if (past.isNotEmpty()) {
                if (ahead.isNotEmpty()) SectionTitle("Past bookings")
                past.forEach { ClientBooking(it) }
            }

            SectionTitle("Quotes and invoices") {
                Row {
                    TextButton(onClick = { go(Routes.editInvoice(quote = true, clientId = id)) }) { Text("Add quote") }
                    TextButton(onClick = { go(Routes.editInvoice(clientId = id)) }) { Text("Add invoice") }
                }
            }
            val owed = data.owedBy(id, today)
            if (owed > 0) Panel { FactRow("Still owed to you", owed.asMoney(), strong = true) }
            if (invoices.isEmpty()) Text("No quotes or invoices yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            invoices.forEach { InvoiceRow(it) }
        }
    }
}

@Composable
private fun HarpyScope.ClientBooking(booking: Booking) = ListRow(
    // The client's own name is already at the top of the screen.
    booking.title.ifBlank { booking.type.label }, detail = booking.venue,
    trailing = booking.date.asRelativeDate(today),
    trailingDetail = if (booking.status == BookingStatus.CONFIRMED) booking.startMinute.asTime() else booking.status.label,
    trailingDetailColor = if (booking.status == BookingStatus.ENQUIRY) MaterialTheme.strings.warning else Color.Unspecified,
    string = if (booking.isActive) MaterialTheme.strings.of(booking.type) else MaterialTheme.colorScheme.outline,
    onClick = { go(Routes.booking(booking.id)) },
)

@Composable
fun HarpyScope.EditClientScreen(id: Long) {
    if (id != 0L && data.client(id) == null) return
    val original by rememberDraft { data.client(id) ?: Client() }
    var draft by rememberDraft { original }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    fun save() {
        tried = true
        if (draft.name.isBlank() || saving) return
        saving = true
        val edited = draft.trimmed()
        write(then = { saved: Long -> if (id == 0L) replaceWith(Routes.client(saved)) else back() }) { clients().save(edited) }
    }

    Screen(
        if (id == 0L) "New client" else "Edit client", rememberDiscardGuard(draft != original, ::back),
        bottomBar = { SaveBar(if (id == 0L) "Add client" else "Save") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            ClientBasics(draft, { draft = it }, nameError = if (tried && draft.name.isBlank()) "Add a name so you can find them again." else "")
            Field("Address", draft.address, { draft = draft.copy(address = it) }, lines = 2, capitals = KeyboardCapitalization.Words, help = "Printed on their invoices")
            Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 3)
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
            "Delete ${original.name}?", "Their contact details and notes will be removed. This can't be undone.", "Delete",
            onConfirm = { deleting = false; write(then = { _: Unit -> backTwice() }) { clients().delete(original) } },
            onDismiss = { deleting = false },
        )
    }
}
