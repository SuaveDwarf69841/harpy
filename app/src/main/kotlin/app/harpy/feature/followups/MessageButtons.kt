package app.harpy.feature.followups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harpy.data.Client
import app.harpy.feature.clients.ActionButton
import app.harpy.feature.clients.askWho
import app.harpy.feature.clients.emailsOf
import app.harpy.feature.clients.greeted
import app.harpy.feature.clients.phonesOf
import app.harpy.feature.email.MailDraft
import app.harpy.feature.email.addresses
import app.harpy.feature.email.emailWriter
import app.harpy.feature.invoices.signedOff
import app.harpy.platform.email
import app.harpy.platform.shareText
import app.harpy.platform.textMessage
import app.harpy.ui.HarpyScope

/**
 * Opens a message to [client] that is already written, for the harpist to change and send. It can go to their other
 * contacts instead, and then greets them. Only a text says who it is from, because an email has a signature.
 */
@Composable
fun HarpyScope.MessageButtons(client: Client?, subject: String, message: String) {
    val context = LocalContext.current
    val writeEmail = emailWriter()
    val phones = client?.let { data.phonesOf(it) }.orEmpty()
    val emails = client?.let { data.emailsOf(it) }.orEmpty()
    val email = askWho("Who do you want to email?", emails, together = true) { to ->
        val text = to.greeted(message, client)
        if (writeEmail == null) context.email(to.at, subject, text)
        else writeEmail(MailDraft(sendTo = to.at.addresses().joinToString(", "), subject = subject, text = text), emptyList())
    }
    val text = askWho("Who do you want to text?", phones) { context.textMessage(it.at, data.signedOff(it.greeted(message, client))) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (emails.isNotEmpty()) ActionButton("Email", Icons.Outlined.Email, email)
        if (phones.isNotEmpty()) ActionButton("Text", Icons.AutoMirrored.Outlined.Message, text)
        if (emails.isEmpty() && phones.isEmpty()) ActionButton("Share the message", Icons.Outlined.Share) { context.shareText(data.signedOff(message), subject) }
    }
}
