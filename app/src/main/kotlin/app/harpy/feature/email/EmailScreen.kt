package app.harpy.feature.email

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.harpy.feature.invoices.signOff
import app.harpy.ui.ChoiceChips
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.SectionTitle
import app.harpy.ui.listPadding
import app.harpy.ui.strings

private enum class Show(val label: String) { PEOPLE("People"), CLIENTS("Clients only"), BULK("Newsletters") }

/** Recent conversations, with what hasn't been sent above them. */
@Composable
fun HarpyScope.EmailScreen() {
    val mail = mailbox()
    val state by mail.state.collectAsState()
    if (!state.ready) return
    var show by rememberSaveable { mutableStateOf(Show.PEOPLE) }
    var search by rememberSaveable { mutableStateOf("") }
    val write = emailWriter()
    LifecycleResumeEffect(Unit) {
        mail.checkIfStale()
        onPauseOrDispose { }
    }
    Screen(
        "Email", ::back,
        actions = {
            if (state.connected) {
                IconButton(onClick = { mail.check() }, enabled = !state.checking) {
                    if (state.checking) CircularProgressIndicator(Modifier.size(22.dp).semantics { contentDescription = "Checking for new email" }, strokeWidth = 2.dp) else Icon(Icons.Outlined.Refresh, "Check for new email")
                }
                IconButton(onClick = { go(Routes.EMAIL_SETUP) }) { Icon(Icons.Outlined.Settings, "Email settings") }
            }
        },
        floatingAction = {
            if (write != null) ExtendedFloatingActionButton(onClick = { write(MailDraft(text = "\n\n" + data.signOff()), emptyList()) }, icon = { Icon(Icons.Filled.Edit, "Write email") }, text = { Text("Write email") })
        },
    ) { padding ->
        val shown = remember(state, data, show, search) {
            val wanted = search.trim()
            state.conversations.filter { conversation ->
                when (show) {
                    Show.PEOPLE -> !conversation.bulk || data.clientIn(conversation, state.own) != null
                    Show.CLIENTS -> data.clientIn(conversation, state.own) != null
                    Show.BULK -> conversation.bulk
                } && (wanted.isEmpty() || conversation.mentions(wanted, state))
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding)) {
            if (!state.connected) {
                item { EmptyState("Email isn't connected", "Connect your email account to read and answer clients here, beside their bookings.", "Connect email") { go(Routes.EMAIL_SETUP) } }
                return@LazyColumn
            }
            state.trouble?.let { item { TroubleRow(it) } }
            if (state.waiting.isNotEmpty()) {
                item { SectionTitle("Not sent yet") }
                items(state.waiting, key = { "draft ${it.id}" }) { DraftRow(it, state) }
                item { SectionTitle("Conversations") }
            }
            item { ChoiceChips(show, Show.entries, { it.label }, { show = it }) }
            if (state.conversations.size > SEARCH_FROM) item { Field("Search names, subjects and first words", search, { search = it }) }
            if (shown.isEmpty()) item {
                when {
                    state.checking && state.messages.isEmpty() -> EmptyState("Getting your email", "The first time takes a minute. Harpy brings in the last two months.")
                    search.isNotBlank() -> EmptyState("No match", "Harpy looked through the email on this phone. Your provider's own app can search all of it.")
                    show == Show.CLIENTS -> EmptyState("Nothing from clients yet", "Emails show here when the address matches one you've saved for a client.")
                    show == Show.BULK -> EmptyState("No newsletters", "Email sent to a list shows here, out of the way.")
                    else -> EmptyState("No email yet", "New email shows here when it arrives.")
                }
            }
            items(shown, key = { "conversation ${it.emails.first().messageId}" }) { ConversationRow(it, state) }
        }
    }
}

private const val SEARCH_FROM = 12

private fun Conversation.mentions(wanted: String, state: MailState): Boolean =
    emails.any { email -> listOf(email.fromName, email.fromAddress, email.toAddresses, email.subject, email.preview).any { it.contains(wanted, ignoreCase = true) } }

@Composable
private fun HarpyScope.DraftRow(draft: MailDraft, state: MailState) {
    val names = draft.sendTo.addresses().joinToString(", ") { data.nameAt(it.lowercase(), state.messages) }.ifEmpty { "Nobody yet" }
    ListRow(
        names, detail = draft.subject.ifBlank { "No subject" },
        trailingDetail = when (draft.state) { DraftState.WRITING -> "Draft"; DraftState.SENDING -> "Sending"; DraftState.FAILED -> "Not sent"; DraftState.UNSURE -> "Check this" },
        trailingDetailColor = if (draft.state == DraftState.FAILED || draft.state == DraftState.UNSURE) MaterialTheme.colorScheme.error else MaterialTheme.strings.warning,
        onClick = { go(Routes.writeEmail(draft.id)) },
    )
}
