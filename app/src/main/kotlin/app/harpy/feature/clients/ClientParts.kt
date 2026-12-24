package app.harpy.feature.clients

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Email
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.harpy.data.Client
import app.harpy.data.Invoice
import app.harpy.domain.InvoiceState
import app.harpy.domain.asMoney
import app.harpy.domain.summarise
import app.harpy.platform.dial
import app.harpy.platform.email
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Routes
import app.harpy.ui.strings

/** Call, text and email, for whichever of those details the client has. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContactButtons(client: Client) {
    if (client.phone.isBlank() && client.email.isBlank()) return
    val context = LocalContext.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (client.phone.isNotBlank()) {
            ActionButton("Call", Icons.Outlined.Call) { context.dial(client.phone) }
            ActionButton("Text", Icons.AutoMirrored.Outlined.Message) { context.textMessage(client.phone) }
        }
        if (client.email.isNotBlank()) ActionButton("Email", Icons.Outlined.Email) { context.email(client.email) }
    }
}

@Composable
fun ActionButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    FilledTonalButton(onClick, Modifier.heightIn(min = 48.dp)) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(label)
    }
}

private fun Context.textMessage(phone: String) {
    try {
        startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", phone, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No app on this phone can send texts", Toast.LENGTH_LONG).show()
    }
}

/** Name, phone and email, shared by the client form and the "new client" part of a booking. */
@Composable
fun HarpyScope.ClientBasics(client: Client, onChange: (Client) -> Unit, nameError: String = "") {
    Field(
        "Name", client.name, { onChange(client.copy(name = it)) }, capitals = KeyboardCapitalization.Words, error = nameError,
        help = data.sameName(client)?.let { "You already have a client called ${it.name}." }.orEmpty(),
    )
    Field("Phone", client.phone, { onChange(client.copy(phone = it)) }, keyboard = KeyboardType.Phone)
    Field("Email", client.email, { onChange(client.copy(email = it)) }, keyboard = KeyboardType.Email)
}

/** Finds a client, or starts a new one. */
@Composable
fun ClientPicker(clients: List<Client>, onPick: (Client?) -> Unit, onNew: (name: String) -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    // Its own width, for the reason given in FormDialog.
    modifier = Modifier.padding(horizontal = 24.dp),
    properties = DialogProperties(usePlatformDefaultWidth = false),
    title = { Text("Choose a client") },
    text = { ClientPickerList(clients, onPick, onNew) },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
)

/** Few enough clients to see at once don't need a search box. */
private const val SEARCH_FROM = 8

@Composable
internal fun ClientPickerList(clients: List<Client>, onPick: (Client?) -> Unit, onNew: (name: String) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (clients.size >= SEARCH_FROM) Field("Search", search, { search = it }, capitals = KeyboardCapitalization.Words)
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            item {
                // Someone who searched for a name and didn't find it has already typed it.
                val name = search.trim().takeIf { text -> text.any { it.isLetter() } && '@' !in text }.orEmpty()
                PickerRow(if (name.isEmpty()) "Add a new client" else "Add “$name” as a new client", MaterialTheme.colorScheme.primary) { onNew(name) }
            }
            items(clients.matching(search), key = { it.id }) { client -> PickerRow(client.name) { onPick(client) } }
            if (search.isBlank()) item { PickerRow("No client", MaterialTheme.colorScheme.onSurfaceVariant) { onPick(null) } }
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
fun HarpyScope.InvoiceRow(invoice: Invoice) {
    val summary = data.summarise(invoice, today)
    ListRow(
        invoice.number, detail = invoice.kind.label, trailing = summary.totalCents.asMoney(), trailingDetail = summary.state.label,
        trailingDetailColor = when (summary.state) {
            InvoiceState.PAID, InvoiceState.ACCEPTED -> MaterialTheme.strings.good
            InvoiceState.OVERDUE -> MaterialTheme.colorScheme.error
            InvoiceState.UNPAID, InvoiceState.PART_PAID -> MaterialTheme.strings.warning
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        onClick = { go(Routes.invoice(invoice.id)) },
    )
}
