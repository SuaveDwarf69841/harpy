package app.harpy.feature.clients

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.harpy.data.Client
import app.harpy.data.ClientContact
import app.harpy.feature.email.emailStarter
import app.harpy.feature.invoices.AddButton
import app.harpy.platform.dial
import app.harpy.platform.textMessage
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel

/** Somebody else to reach about a client. Each number and email has its own buttons beside it. */
@Composable
internal fun HarpyScope.PersonPanel(person: ClientContact) = Panel {
    val context = LocalContext.current
    val startEmail = emailStarter()
    Column {
        Text(person.title, style = MaterialTheme.typography.titleSmall)
        if (person.name.isNotBlank() && person.role.isNotBlank()) Text(person.role, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (person.phone.isNotBlank()) DetailRow(person.phone) {
        IconAction("Call ${person.title}", Icons.Outlined.Call) { context.dial(person.phone) }
        IconAction("Text ${person.title}", Icons.AutoMirrored.Outlined.Message) { context.textMessage(person.phone) }
    }
    if (person.email.isNotBlank()) DetailRow(person.email) { IconAction("Email ${person.title}", Icons.Outlined.Email) { startEmail(person.email) } }
}

@Composable
private fun DetailRow(text: String, actions: @Composable () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    actions()
}

@Composable
private fun IconAction(label: String, icon: ImageVector, onClick: () -> Unit) = IconButton(onClick) { Icon(icon, label, tint = MaterialTheme.colorScheme.primary) }

/** Any more names, numbers and emails for [client], and a way to add another. A new one has an id below 0 until it is saved, to tell it from the rest. */
@Composable
internal fun ContactFields(client: Client, contacts: List<ClientContact>, onChange: (List<ClientContact>) -> Unit) {
    contacts.forEach { contact ->
        key(contact.id) {
            ContactForm(client, contact, { edited -> onChange(contacts.map { if (it.id == contact.id) edited else it }) }) { onChange(contacts - contact) }
        }
    }
    AddButton("Another name, number or email") { onChange(contacts + ClientContact(id = minOf(0, contacts.minOfOrNull { it.id } ?: 0) - 1)) }
}

@Composable
private fun ContactForm(client: Client, contact: ClientContact, onChange: (ClientContact) -> Unit, onRemove: () -> Unit) = Panel {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Field(
            "Name", contact.name, { onChange(contact.copy(name = it)) }, Modifier.weight(1f), capitals = KeyboardCapitalization.Words,
            help = if (contact.name.isNotBlank()) "" else "Leave it empty to add a number or email for ${client.name.trim().ifEmpty { "this client" }}",
        )
        IconButton(onClick = onRemove, Modifier.padding(top = 4.dp)) { Icon(Icons.Outlined.Close, "Remove ${contact.title.ifEmpty { "this contact" }}") }
    }
    if (contact.name.isNotBlank()) Field("Who they are", contact.role, { onChange(contact.copy(role = it)) }, help = "Such as groom, mum or planner")
    else Field("What it’s for", contact.role, { onChange(contact.copy(role = it)) }, help = "Such as work or home")
    Field("Phone", contact.phone, { onChange(contact.copy(phone = it)) }, keyboard = KeyboardType.Phone)
    Field("Email", contact.email, { onChange(contact.copy(email = it)) }, keyboard = KeyboardType.Email)
}
