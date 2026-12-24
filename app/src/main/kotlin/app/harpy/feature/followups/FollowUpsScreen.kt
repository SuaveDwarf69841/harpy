package app.harpy.feature.followups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Share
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.harpy.data.FollowUp
import app.harpy.data.FollowUpKind
import app.harpy.data.Settings
import app.harpy.feature.clients.ActionButton
import app.harpy.feature.email.MailDraft
import app.harpy.feature.email.addresses
import app.harpy.feature.email.emailWriter
import app.harpy.platform.email
import app.harpy.platform.shareText
import app.harpy.platform.textMessage
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow

/** Clients worth writing to, each with a message that is ready to change and send. */
@Composable
fun HarpyScope.FollowUpsScreen() {
    val items = data.toFollowUp(today)
    var choosing by rememberSaveable { mutableStateOf(false) }
    Screen("Follow-ups", ::back) { padding ->
        ScrollBody(padding) {
            if (items.isEmpty()) {
                EmptyState("No one to write to", "Harpy suggests a message when an enquiry or quote goes quiet, after you've played, and before a wedding anniversary.")
            } else {
                Text("Each message is written for you to check and change before you send it.", style = MaterialTheme.typography.bodyLarge)
            }
            items.groupBy { it.kind.heading }.forEach { (heading, of) ->
                SectionTitle(heading)
                of.forEach { FollowUpPanel(it) }
            }
            TextButton(onClick = { choosing = true }) { Text("Choose what Harpy suggests") }
        }
    }
    if (choosing) ChoicesDialog { choosing = false }
}

private val FollowUpKind.heading: String get() = when (this) {
    FollowUpKind.ENQUIRY, FollowUpKind.QUOTE -> "Gone quiet"
    FollowUpKind.THANKS -> "Say thank you"
    FollowUpKind.ANNIVERSARY -> "Anniversaries"
}

@Composable
private fun HarpyScope.FollowUpPanel(item: ToFollowUp) = Panel(
    onClick = { go(if (item.kind == FollowUpKind.QUOTE) Routes.invoice(item.recordId) else Routes.booking(item.recordId)) },
) {
    val context = LocalContext.current
    val writeEmail = emailWriter()
    val client = data.client(item.clientId)
    val phone = client?.phone.orEmpty()
    val address = client?.email.orEmpty()
    Column {
        Text(item.title, style = MaterialTheme.typography.titleSmall)
        Text(item.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (address.isNotBlank()) {
            ActionButton("Email", Icons.Outlined.Email) {
                if (writeEmail == null) context.email(address, item.subject, item.message)
                else writeEmail(MailDraft(sendTo = address.addresses().joinToString(", "), subject = item.subject, text = item.message), emptyList())
            }
        }
        if (phone.isNotBlank()) ActionButton("Text", Icons.AutoMirrored.Outlined.Message) { context.textMessage(phone, item.message) }
        if (address.isBlank() && phone.isBlank()) ActionButton("Share the message", Icons.Outlined.Share) { context.shareText(item.message, item.subject) }
    }
    FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End) {
        fun answer(followUp: FollowUp) = write { followUps().save(followUp) }
        when (item.kind) {
            FollowUpKind.ENQUIRY, FollowUpKind.QUOTE -> {
                TextButton(onClick = { answer(item.stop()) }) { Text("Stop asking") }
                TextButton(onClick = { answer(item.done()) }) { Text("Ask again in a week") }
            }
            FollowUpKind.THANKS -> {
                TextButton(onClick = { answer(item.askLater(today)) }) { Text("Ask again in a week") }
                TextButton(onClick = { answer(item.done()) }) { Text("Done") }
            }
            FollowUpKind.ANNIVERSARY -> {
                TextButton(onClick = { answer(item.stop()) }) { Text("Stop asking") }
                TextButton(onClick = { answer(item.done()) }) { Text("Done for this year") }
            }
        }
    }
}

@Composable
private fun HarpyScope.ChoicesDialog(onClose: () -> Unit) {
    var quiet by rememberSaveable { mutableStateOf(data.settings.followQuiet) }
    var thanks by rememberSaveable { mutableStateOf(data.settings.followThanks) }
    var anniversaries by rememberSaveable { mutableStateOf(data.settings.followAnniversaries) }
    var link by rememberSaveable { mutableStateOf(data.settings.reviewLink) }
    FormDialog(
        "What Harpy suggests", onClose = onClose,
        onSave = {
            write(then = { _: Unit -> onClose() }) {
                settings().update((settings().get() ?: Settings()).copy(followQuiet = quiet, followThanks = thanks, followAnniversaries = anniversaries, reviewLink = link.trim()))
            }
        },
    ) {
        SwitchRow("Quiet enquiries and quotes", quiet, { quiet = it }, help = "After $QUIET_DAYS days with no answer")
        SwitchRow("Thank-you messages", thanks, { thanks = it }, help = "Two days after you've played. Lessons and funerals are left out.")
        if (thanks) Field("Review link", link, { link = it }, keyboard = KeyboardType.Uri, help = "Where clients can leave a review. It goes in the thank-you message.")
        SwitchRow("Wedding anniversaries", anniversaries, { anniversaries = it }, help = "From a week before")
    }
}
