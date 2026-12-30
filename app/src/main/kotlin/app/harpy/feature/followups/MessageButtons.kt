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
import app.harpy.feature.email.MailDraft
import app.harpy.feature.email.addresses
import app.harpy.feature.email.emailWriter
import app.harpy.feature.invoices.signedOff
import app.harpy.platform.email
import app.harpy.platform.shareText
import app.harpy.platform.textMessage
import app.harpy.ui.HarpyScope

/** Opens a message to [client] that is already written, for the harpist to change and send. Only a text says who it is from, because an email has a signature. */
@Composable
fun HarpyScope.MessageButtons(client: Client?, subject: String, message: String) {
    val context = LocalContext.current
    val writeEmail = emailWriter()
    val phone = client?.phone.orEmpty()
    val address = client?.email.orEmpty()
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (address.isNotBlank()) {
            ActionButton("Email", Icons.Outlined.Email) {
                if (writeEmail == null) context.email(address, subject, message)
                else writeEmail(MailDraft(sendTo = address.addresses().joinToString(", "), subject = subject, text = message), emptyList())
            }
        }
        if (phone.isNotBlank()) ActionButton("Text", Icons.AutoMirrored.Outlined.Message) { context.textMessage(phone, data.signedOff(message)) }
        if (address.isBlank() && phone.isBlank()) ActionButton("Share the message", Icons.Outlined.Share) { context.shareText(data.signedOff(message), subject) }
    }
}
