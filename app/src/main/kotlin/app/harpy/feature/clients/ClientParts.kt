package app.harpy.feature.clients

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.RequestQuote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.harpy.data.Client
import app.harpy.data.ClientContact
import app.harpy.data.Invoice
import app.harpy.data.Student
import app.harpy.domain.InvoiceState
import app.harpy.domain.asMoney
import app.harpy.domain.summarise
import app.harpy.feature.email.emailStarter
import app.harpy.feature.paper.filled
import app.harpy.feature.settings.abnProblem
import app.harpy.platform.dial
import app.harpy.platform.textMessage
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.Routes
import app.harpy.ui.ScrollColumn
import app.harpy.ui.strings

/** Call, text and email, for whichever of those details the client and their other contacts have. */
@Composable
fun HarpyScope.ContactButtons(client: Client) {
    val context = LocalContext.current
    val startEmail = emailStarter()
    val phones = data.phonesOf(client)
    val emails = data.emailsOf(client)
    val call = askWho("Who do you want to call?", phones) { context.dial(it.at) }
    val text = askWho("Who do you want to text?", phones) { context.textMessage(it.at) }
    val email = askWho("Who do you want to email?", emails, together = true) { startEmail(it.at) }
    val ways = buildList {
        if (phones.isNotEmpty()) {
            add(QuickAction("Call", Icons.Outlined.Call, call))
            add(QuickAction("Text", Icons.AutoMirrored.Outlined.Message, text))
        }
        if (emails.isNotEmpty()) add(QuickAction("Email", Icons.Outlined.Email, email))
    }
    if (ways.isNotEmpty()) QuickActions(ways)
}

/**
 * What a button does that calls, texts or emails. It goes ahead when the client has one number or address of
 * their own, and otherwise asks which, so that nobody rings the groom by mistake. [together] offers all of them at once.
 */
@Composable
fun askWho(question: String, choices: List<Reach>, together: Boolean = false, onPick: (Reach) -> Unit): () -> Unit {
    var asking by rememberSaveable(question) { mutableStateOf(false) }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(question) },
        text = {
            ScrollColumn {
                choices.forEach { reach -> WhoRow(reach.who, reach.at.trim()) { asking = false; onPick(reach) } }
                if (together && choices.size > 1) choices.together().let { all -> WhoRow(all.who, "") { asking = false; onPick(all) } }
            }
        },
        confirmButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
    return { choices.singleOrNull()?.takeIf { !it.isOther }?.let(onPick) ?: run { asking = true } }
}

@Composable
private fun WhoRow(title: String, detail: String, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(vertical = 4.dp), verticalArrangement = Arrangement.Center,
) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyLarge)
}

/** Starts a quote or an invoice, for a client or one of their bookings. */
@Composable
fun HarpyScope.BillingButtons(clientId: Long?, bookingId: Long? = null) = QuickActions(
    listOf(
        QuickAction("Add quote", Icons.Outlined.RequestQuote) { go(Routes.editInvoice(quote = true, bookingId = bookingId, clientId = clientId)) },
        QuickAction("Add invoice", Icons.AutoMirrored.Outlined.ReceiptLong) { go(Routes.editInvoice(bookingId = bookingId, clientId = clientId)) },
    ),
)

@Composable
fun ActionButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    FilledTonalButton(onClick, Modifier.heightIn(min = 48.dp)) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(label)
    }
}

/** Name, phone and email, shared by the client form and the "new client" part of a booking. */
@Composable
fun HarpyScope.ClientBasics(client: Client, onChange: (Client) -> Unit, nameError: String = "") {
    NameField(client, onChange, nameError)
    Field("Phone", client.phone, { onChange(client.copy(phone = it)) }, keyboard = KeyboardType.Phone)
    Field("Email", client.email, { onChange(client.copy(email = it)) }, keyboard = KeyboardType.Email)
}

/** What an invoice needs, for someone new who only pays. [booker] is who booked, when they are new as well. */
@Composable
fun HarpyScope.PayerBasics(client: Client, onChange: (Client) -> Unit, booker: Client?, nameError: String = "") {
    NameField(client, onChange, nameError, booker)
    Field("Business name", client.businessName, { onChange(client.copy(businessName = it)) }, capitals = KeyboardCapitalization.Words, help = "The invoice is made out to this. Leave it empty for a person.")
    Field("ABN", client.abn, { onChange(client.copy(abn = it)) }, keyboard = KeyboardType.Number, error = abnProblem(client.abn))
    Field("Email", client.email, { onChange(client.copy(email = it)) }, keyboard = KeyboardType.Email, help = "Invoices and receipts go here")
    Field("Address", client.address, { onChange(client.copy(address = it)) }, lines = 2, capitals = KeyboardCapitalization.Words, help = "Printed on their invoices")
}

@Composable
private fun HarpyScope.NameField(client: Client, onChange: (Client) -> Unit, error: String, beside: Client? = null) = Field(
    "Name", client.name, { onChange(client.copy(name = it)) }, capitals = KeyboardCapitalization.Words, error = error,
    help = (data.sameName(client) ?: beside?.takeIf { it.isCalled(client.name) })?.let { "You already have a client called ${it.name.trim()}." }.orEmpty(),
)

/** Finds a client, or starts a new one. [same] is a first choice that needs no client of its own, in place of "No client", which is only there with [orNone]. */
@Composable
fun ClientPicker(
    clients: List<Client>, onPick: (Client?) -> Unit, onNew: (name: String) -> Unit, onDismiss: () -> Unit, students: List<Student> = emptyList(), contacts: List<ClientContact> = emptyList(),
    title: String = "Choose a client", same: String = "", orNone: Boolean = true,
) = AlertDialog(
    onDismissRequest = onDismiss,
    // Its own width, for the reason given in FormDialog.
    modifier = Modifier.padding(horizontal = 24.dp),
    properties = DialogProperties(usePlatformDefaultWidth = false),
    title = { Text(title) },
    text = { ClientPickerList(clients, onPick, onNew, students, contacts, same, orNone) },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
)

/** Few enough clients to see at once don't need a search box. */
private const val SEARCH_FROM = 8

@Composable
internal fun ClientPickerList(
    clients: List<Client>, onPick: (Client?) -> Unit, onNew: (name: String) -> Unit, students: List<Student> = emptyList(), contacts: List<ClientContact> = emptyList(), same: String = "", orNone: Boolean = true,
) {
    var search by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (clients.size >= SEARCH_FROM) Field("Search", search, { search = it }, capitals = KeyboardCapitalization.Words)
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            if (search.isBlank() && same.isNotEmpty()) item { PickerRow(same) { onPick(null) } }
            item {
                // Someone who searched for a name and didn't find it has already typed it.
                val name = search.trim().takeIf { text -> text.any { it.isLetter() } && '@' !in text }.orEmpty()
                PickerRow(if (name.isEmpty()) "Add a new client" else "Add “$name” as a new client", MaterialTheme.colorScheme.primary) { onNew(name) }
            }
            items(clients.matching(search, students, contacts), key = { it.id }) { client ->
                val found = contacts.filter { it.clientId == client.id }.foundBy(client, search)?.title.orEmpty()
                val theirs = (listOf(client.worksFor) + students.filter { it.clientId == client.id && it.name != client.name }.map { it.name } + found).filled().distinct().joinToString(", ")
                PickerRow(if (theirs.isEmpty()) client.name else "${client.name} ($theirs)") { onPick(client) }
            }
            if (search.isBlank() && same.isEmpty() && orNone) item { PickerRow("No client", MaterialTheme.colorScheme.onSurfaceVariant) { onPick(null) } }
        }
    }
}

@Composable
private fun PickerRow(text: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

/** A quote or invoice, with its total and where it is up to. */
@Composable
fun HarpyScope.InvoiceRow(invoice: Invoice, detail: String = invoice.kind.label) {
    val summary = data.summarise(invoice, today)
    ListRow(
        invoice.number, detail = detail, trailing = summary.totalCents.asMoney(), trailingDetail = summary.state.label,
        trailingDetailColor = when (summary.state) {
            InvoiceState.PAID, InvoiceState.ACCEPTED -> MaterialTheme.strings.good
            InvoiceState.OVERDUE -> MaterialTheme.colorScheme.error
            InvoiceState.UNPAID, InvoiceState.PART_PAID -> MaterialTheme.strings.warning
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        onClick = { go(Routes.invoice(invoice.id)) },
    )
}
