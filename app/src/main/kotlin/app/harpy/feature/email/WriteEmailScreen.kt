package app.harpy.feature.email

import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.harpy.data.Client
import app.harpy.data.ContractStatus
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.feature.contracts.paperFor
import app.harpy.feature.invoices.MoreMenu
import app.harpy.feature.invoices.coverMessage
import app.harpy.feature.invoices.paperFor
import app.harpy.feature.invoices.receiptPaper
import app.harpy.feature.invoices.receiptsFor
import app.harpy.feature.invoices.withSignature
import app.harpy.feature.paper.Paper
import app.harpy.feature.paper.printPaper
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.rememberDraft
import kotlin.math.abs
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
private data class Letter(val sendTo: String, val subject: String, val text: String)

/** Writing one email. Nothing leaves the phone until Send is pressed here. */
@Composable
fun HarpyScope.WriteEmailScreen(draftId: Long) {
    val mail = mailbox()
    val state by mail.state.collectAsState()
    val draft = state.drafts.firstOrNull { it.id == draftId }
    var opened by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(draft == null) {
        if (draft != null) opened = true
        // It was sent or deleted, perhaps while the phone was being turned.
        else if (opened && !leaving) { leaving = true; back() }
    }
    if (draft != null) Writing(draft, state, leaving, onLeave = { leaving = true; back() })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.Writing(draft: MailDraft, state: MailState, left: Boolean, onLeave: () -> Unit) {
    val mail = mailbox()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val original by rememberDraft { Letter(draft.sendTo, draft.subject, draft.text) }
    var letter by rememberDraft { original }
    val files = state.filesOf(draft.id)
    val filesAtFirst by rememberSaveable { mutableStateOf(files.size) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var fileProblem by rememberSaveable { mutableStateOf("") }
    var askSubject by rememberSaveable { mutableStateOf(false) }
    var choosingPaper by rememberSaveable { mutableStateOf(false) }
    var quotedShown by rememberSaveable { mutableStateOf(false) }
    val sending = draft.state == DraftState.SENDING

    // While nobody has changed what Harpy wrote, it follows the harpist's own wording for every invoice.
    val usual = remember(data, draft.invoiceId) { data.invoice(draft.invoiceId)?.takeIf { it.kind == DocumentKind.INVOICE }?.let { data.withSignature(data.coverMessage(it, today)) } }
    var written by rememberSaveable { mutableStateOf(usual) }
    LaunchedEffect(usual) {
        if (usual != null && usual != written) {
            if (letter.text == written) letter = letter.copy(text = usual)
            written = usual
        }
    }

    val addresses = letter.sendTo.addresses()
    val toError = when {
        addresses.isEmpty() -> "Add an email address."
        else -> addresses.firstOrNull { !isAddress(it) }?.let { "“$it” isn't a complete email address." }.orEmpty()
    }

    fun send() {
        if (sending || left) return
        tried = true
        if (toError.isNotEmpty()) return
        askSubject = false
        scope.launch {
            mail.save(draft.id, letter.sendTo, letter.subject, letter.text)
            val names = addresses.joinToString(", ") { data.nameAt(it.lowercase(), state.messages) }
            // Said from here so that it is seen even though the screen closes.
            if (mail.send(draft.id).await() == null) Toast.makeText(context.applicationContext, "Sent to $names", Toast.LENGTH_LONG).show()
        }
    }

    fun close() {
        val untouched = letter == original && files.size == filesAtFirst
        when {
            sending || left -> onLeave()
            untouched && draft.changedAt > 0 -> onLeave()
            untouched -> scope.launch { onLeave(); mail.discard(draft.id) }
            else -> scope.launch {
                mail.save(draft.id, letter.sendTo, letter.subject, letter.text)
                Toast.makeText(context.applicationContext, "Kept in Email as a draft", Toast.LENGTH_SHORT).show()
                onLeave()
            }
        }
    }
    BackHandler { close() }
    // Android can close Harpy at any time once another app is in front.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (!sending && !left && letter != Letter(draft.sendTo, draft.subject, draft.text)) scope.launch { mail.save(draft.id, letter.sendTo, letter.subject, letter.text) }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch { fileProblem = mail.attach(draft.id, uri)?.text.orEmpty() }
    }
    val client = addresses.firstNotNullOfOrNull { data.clientAt(it) }

    Screen(
        if (draft.quoted.isNotEmpty()) "Reply" else "New email", ::close,
        actions = {
            IconButton(onClick = { if (client != null && data.papersOf(client).isNotEmpty()) choosingPaper = true else pick.launch("*/*") }, enabled = !sending) { Icon(Icons.Outlined.AttachFile, "Attach a file") }
            MoreMenu(listOf("Delete draft" to { scope.launch { onLeave(); mail.discard(draft.id) } }))
        },
        bottomBar = { SaveBar(if (sending) "Sending" else if (draft.state == DraftState.UNSURE) "Send it again" else "Send") { if (letter.subject.isBlank() && toError.isEmpty()) askSubject = true else send() } },
    ) { padding ->
        ScrollBody(padding) {
            when (draft.state) {
                DraftState.FAILED -> Panel {
                    Text("This wasn't sent", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                    Text(draft.problem, style = MaterialTheme.typography.bodyLarge)
                }
                DraftState.UNSURE -> Panel {
                    Text("This may already have been sent", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                    Text(
                        "The connection dropped at the last moment. Look in the Sent folder of your usual email app. If it's there, tell Harpy. If it isn't, send it again.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    TextButton(onClick = { mail.wasSent(draft) }) { Text("It was sent") }
                }
                else -> {}
            }
            Field("To", letter.sendTo, { letter = letter.copy(sendTo = it) }, keyboard = KeyboardType.Email, error = if (tried) toError else "")
            val typed = letter.sendTo.substringAfterLast(',').trim()
            val matches = if (typed.isEmpty() || isAddress(typed) && data.clientAt(typed) != null) emptyList() else data.clients.filter { it.email.isNotBlank() && (it.name.contains(typed, ignoreCase = true) || it.businessName.contains(typed, ignoreCase = true) || it.email.contains(typed, ignoreCase = true)) }.take(4)
            if (matches.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                matches.forEach { match ->
                    AssistChip(onClick = { letter = letter.copy(sendTo = letter.sendTo.substringBeforeLast(',', "").let { if (it.isBlank()) "" else "$it, " } + match.email.addresses().first()) }, label = { Text(match.name) })
                }
            }
            Field("Subject", letter.subject, { letter = letter.copy(subject = it) })
            files.forEach { file -> FileRow(file, enabled = !sending) { fileProblem = ""; mail.detach(file) } }
            if (fileProblem.isNotEmpty()) Text(fileProblem, color = MaterialTheme.colorScheme.error)
            Field("Message", letter.text, { letter = letter.copy(text = it) }, lines = 9, capitals = KeyboardCapitalization.Sentences)
            if (data.settings.emailSignature.isBlank() && !sending) {
                SignatureOffer { if (!letter.text.trimEnd().endsWith(it)) letter = letter.copy(text = letter.text.trimEnd() + "\n\n" + it) }
            }
            if (usual != null) TextButton(onClick = { go(Routes.INVOICE_EMAIL) }, enabled = !sending) { Text("Change the wording for every invoice") }
            if (draft.quoted.isNotEmpty()) {
                TextButton(onClick = { quotedShown = !quotedShown }) { Text(if (quotedShown) "Hide the email you're answering" else "Show the email you're answering") }
                if (quotedShown) Text(draft.quoted, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (askSubject) ConfirmDialog("Send without a subject?", "People often miss an email that has none.", "Send anyway", { send() }, { askSubject = false }, "Add one")
    if (choosingPaper && client != null) PaperPicker(
        client, onDismiss = { choosingPaper = false }, onOther = { choosingPaper = false; pick.launch("*/*") },
        onPick = { paper ->
            choosingPaper = false
            scope.launch {
                val file = context.printPaper(paper, data.branding.logoFile)
                fileProblem = mail.attach(draft.id, OutgoingFile(paper.fileName, "application/pdf", file))?.text.orEmpty()
            }
        },
    )
}

@Composable
private fun FileRow(file: DraftFile, enabled: Boolean, onRemove: () -> Unit) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.titleSmall)
            Text(Formatter.formatShortFileSize(context, file.bytes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onRemove, enabled = enabled) { Icon(Icons.Outlined.Close, "Remove ${file.name}") }
    }
}

private class ClientPaper(val label: String, val make: () -> Paper)

/** A client's quotes, invoices, receipts and contracts that are worth sending, newest first. */
private fun app.harpy.data.HarpyData.papersOf(client: Client): List<ClientPaper> =
    invoices.filter { it.clientId == client.id && it.status != DocumentStatus.VOID }.take(8).map { invoice ->
        ClientPaper("${invoice.kind.label} ${invoice.number}, ${linesOf(invoice.id).sumOf { it.quantity * it.unitCents }.asMoney()}") { paperFor(invoice) }
    } + invoices.filter { it.clientId == client.id }.flatMap { receiptsFor(it.id) }.sortedByDescending { it.date }.take(4).mapNotNull { payment ->
        receiptPaper(payment)?.let { receipt -> ClientPaper("${receipt.title}, ${abs(payment.amountCents).asMoney()} on ${payment.date.asLongDate()}") { receipt } }
    } + contracts.filter { it.clientId == client.id && it.status != ContractStatus.CANCELLED }.sortedByDescending { it.id }.take(4).map { contract ->
        ClientPaper("${contract.kind.label}, ${contract.status.label.lowercase()}") { paperFor(contract) }
    }

@Composable
private fun HarpyScope.PaperPicker(client: Client, onPick: (Paper) -> Unit, onOther: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("What would you like to attach?") },
    text = {
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            item { TextButton(onClick = onOther) { Text("A file from this phone") } }
            items(data.papersOf(client)) { paper -> TextButton(onClick = { onPick(paper.make()) }) { Text(paper.label) } }
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
)
