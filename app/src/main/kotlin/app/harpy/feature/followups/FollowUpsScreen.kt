package app.harpy.feature.followups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.text.input.KeyboardType
import app.harpy.data.FollowUp
import app.harpy.data.FollowUpKind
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
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDraft

/** Clients worth writing to, each with a message that is ready to change and send. */
@Composable
fun HarpyScope.FollowUpsScreen() {
    val items = data.toFollowUp(today)
    val changes = data.toTellAbout(today)
    var choosing by rememberSaveable { mutableStateOf(false) }
    Screen("Follow-ups", ::back) { padding ->
        ScrollBody(padding) {
            if (items.isEmpty() && changes.isEmpty()) {
                EmptyState("No one to write to", "Harpy suggests a message when you move or cancel a booking, when an enquiry or quote goes quiet, a week before a wedding, after you've played, and before a wedding anniversary.")
            } else {
                Text("Each message is written for you to check and change before you send it.", style = MaterialTheme.typography.bodyLarge)
            }
            if (changes.isNotEmpty()) SectionTitle("Changes to pass on")
            changes.forEach { TellPanel(it) { go(if (it.changes.size == 1) Routes.booking(it.changes.single().booking.id) else Routes.client(it.client.id)) } }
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
    FollowUpKind.DETAILS -> "Coming up soon"
}

@Composable
private fun HarpyScope.FollowUpPanel(item: ToFollowUp) = Panel(
    onClick = { go(if (item.kind == FollowUpKind.QUOTE) Routes.invoice(item.recordId) else Routes.booking(item.recordId)) },
) {
    Column {
        Text(item.title, style = MaterialTheme.typography.titleSmall)
        Text(item.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    MessageButtons(data.client(item.clientId), item.subject, item.message)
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
            FollowUpKind.DETAILS -> {
                TextButton(onClick = { answer(item.askLater(today)) }) { Text("Ask again tomorrow") }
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
    val original by rememberDraft { data.settings }
    var quiet by rememberSaveable { mutableStateOf(data.settings.followQuiet) }
    var thanks by rememberSaveable { mutableStateOf(data.settings.followThanks) }
    var anniversaries by rememberSaveable { mutableStateOf(data.settings.followAnniversaries) }
    var details by rememberSaveable { mutableStateOf(data.settings.followDetails) }
    var link by rememberSaveable { mutableStateOf(data.settings.reviewLink) }
    FormDialog(
        "What Harpy suggests", onClose = onClose,
        onSave = {
            write(then = { _: Unit -> onClose() }) {
                val chosen = original.copy(followQuiet = quiet, followThanks = thanks, followAnniversaries = anniversaries, followDetails = details, reviewLink = link.trim())
                settings().update(catchUp(original, chosen, settings().get()))
            }
        },
    ) {
        Text("Harpy always offers a message when you move or cancel a confirmed booking.", style = MaterialTheme.typography.bodyMedium)
        SwitchRow("Quiet enquiries and quotes", quiet, { quiet = it }, help = "After $QUIET_DAYS days with no answer")
        SwitchRow("Checking the details", details, { details = it }, help = "From a week before a wedding or event. Lessons and funerals are left out.")
        SwitchRow("Thank-you messages", thanks, { thanks = it }, help = "Two days after you've played. Lessons and funerals are left out.")
        if (thanks) Field("Review link", link, { link = it }, keyboard = KeyboardType.Uri, help = "Where clients can leave a review. It goes in the thank-you message.")
        SwitchRow("Wedding anniversaries", anniversaries, { anniversaries = it }, help = "From a week before")
    }
}
