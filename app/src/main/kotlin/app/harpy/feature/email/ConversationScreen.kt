package app.harpy.feature.email

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.Client
import app.harpy.domain.asLongDate
import app.harpy.domain.asShortDate
import app.harpy.domain.isActive
import app.harpy.feature.clients.ClientPicker
import app.harpy.feature.clients.adding
import app.harpy.feature.clients.allBookingsOf
import app.harpy.feature.clients.calledAlready
import app.harpy.feature.invoices.MoreMenu
import app.harpy.platform.contentUri
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.strings
import kotlinx.coroutines.launch

/** A conversation with one or more people, oldest first, opened at what is new. [emailId] is any email in it. */
@Composable
fun HarpyScope.ConversationScreen(emailId: Long) {
    val mail = mailbox()
    val state by mail.state.collectAsState()
    val conversation = state.conversation(emailId) ?: return
    val context = LocalContext.current
    val emails = conversation.emails
    val people = conversation.others(state.own)
    val client = data.clientIn(conversation, state.own)
    val latest = conversation.latest

    // What was new when the screen opened stays open, though reading it changes that at once.
    val open = rememberSaveable(emailId) { mutableStateOf((emails.filter { !it.seen && !it.mine } + latest).map { it.id }.toSet()) }
    var trouble by remember { mutableStateOf<MailTrouble?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val missing = emails.filter { !it.downloaded && it.id in open.value }.map { it.id }
    LaunchedEffect(missing, tries) {
        if (missing.isNotEmpty()) trouble = mail.download(emails.filter { it.id in missing })
    }
    val downloaded = emails.filter { it.downloaded || it.preview.isNotEmpty() }.map { it.id }
    val texts by produceState(emptyMap<Long, MailText>(), downloaded) { value = mail.texts(downloaded) }
    val files by produceState(emptyMap<Long, List<MailAttachment>>(), downloaded, emails) { value = mail.attachments(downloaded) }

    var keepUnread by rememberSaveable { mutableStateOf(false) }
    val unread = emails.filter { !it.seen && !it.mine && it.id in texts }
    LaunchedEffect(unread, keepUnread) { if (unread.isNotEmpty() && !keepUnread) mail.markSeen(unread, true) }

    val write = emailWriter()
    fun answer(everyone: Boolean) {
        val to = (if (latest.mine) latest.recipients else if (everyone) listOf(latest.writer) + latest.recipients else listOf(latest.writer)).filter { it != state.own }.distinct()
        val who = if (latest.mine) "I" else data.nameAt(latest.fromAddress, state.messages)
        val draft = MailDraft(
            sendTo = to.joinToString(", "), subject = "Re: ${conversation.subject}",
            answers = (latest.answers.split(' ') + latest.messageId).filter { it.isNotEmpty() && !it.startsWith("none-") }.takeLast(20).joinToString(" "),
            quoted = texts[latest.id]?.let { quotation("${latest.date.toDay().asLongDate()} at ${latest.date.timeOfDay()}, $who", it.text) }.orEmpty(),
        )
        write?.invoke(draft, emptyList())
    }
    val several = !latest.mine && (listOf(latest.writer) + latest.recipients).filter { it != state.own }.distinct().size > 1

    Screen(
        client?.name ?: people.firstOrNull()?.let { data.nameAt(it, state.messages) } ?: "Email", ::back,
        actions = {
            MoreMenu(
                listOfNotNull(
                    if (several) "Reply to ${data.nameAt(latest.writer, state.messages)} only" to { answer(everyone = false) } else null,
                    if (!latest.mine) "Mark as unread" to { keepUnread = true; mail.markSeen(listOf(latest), false); back() } else null,
                    client?.let { "New booking for ${it.name}" to { go(Routes.editBooking(clientId = it.id)) } },
                    client?.let { "Open ${it.name}" to { go(Routes.client(it.id)) } },
                ),
            )
        },
        bottomBar = { if (people.isNotEmpty()) SaveBar(if (several) "Reply to all" else "Reply") { answer(everyone = true) } },
    ) { padding ->
        ScrollBody(padding) {
            Text(conversation.subject, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            if (client != null) About(conversation, client, state) else if (!conversation.bulk) people.firstOrNull()?.let { NewPerson(it, state) }

            emails.forEach { email ->
                key(email.id) {
                    val name = if (email.mine) "You" else data.nameAt(email.fromAddress, state.messages)
                    if (email.id !in open.value) {
                        ListRow(name, detail = email.preview, trailing = "", trailingDetail = email.date.asMailTime(today), onClick = { open.value += email.id })
                    } else {
                        Email(email, name, texts[email.id], files[email.id].orEmpty(), state)
                    }
                }
            }
            trouble?.let { problem ->
                Panel {
                    Text(problem.problem.text, style = MaterialTheme.typography.bodyLarge)
                    if (problem.problem != MailProblem.GONE) TextButton(onClick = { tries++ }) { Text("Try again") }
                }
            }
        }
    }
}

/** The booking it is about, which the harpist can change. */
@Composable
private fun HarpyScope.About(conversation: Conversation, client: Client, state: MailState) {
    val mail = mailbox()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val booking = data.bookingFor(conversation, state.own, state.choices)
    val theirs = data.allBookingsOf(client.id).filter { it.isActive }.sortedByDescending { it.date }
    if (booking != null) {
        ListRow(
            bookingLabel(booking), detail = booking.venue, string = MaterialTheme.strings.of(booking.type), onClick = { go(Routes.booking(booking.id)) },
        )
    }
    if (theirs.isEmpty()) TextButton(onClick = { go(Routes.editBooking(clientId = client.id)) }) { Text("Add a booking for ${client.name}") }
    else if (theirs.size > 1 || booking == null) TextButton(onClick = { choosing = true }) { Text(if (booking == null) "Choose the booking this is about" else "Change booking") }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Which booking is this about?") },
            text = {
                Column {
                    theirs.take(20).forEach { TextButton(onClick = { choosing = false; mail.choose(conversation, it.id) }) { Text(bookingLabel(it)) } }
                    TextButton(onClick = { choosing = false; mail.choose(conversation, null) }) { Text("None of them") }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
        )
    }
}

/** Most new work starts as an email from a stranger. Some are from somebody new about work the harpist already has, such as the groom or a planner. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.NewPerson(address: String, state: MailState) {
    val name = data.nameAt(address, state.messages).takeIf { it != address }.orEmpty()
    val same = data.calledAlready(name)
    var choosing by rememberSaveable { mutableStateOf(false) }
    fun addAsClient(called: String) = write(then = { id: Long -> go(Routes.editClient(id)) }) { clients().save(Client(name = called.ifEmpty { address.substringBefore('@') }, email = address)) }
    fun addTo(client: Client) = data.adding(client, name, address).let { (its, contacts) -> write<Long> { clients().save(its, contacts) } }
    Panel {
        Text("${name.ifEmpty { address }} isn't in your clients", style = MaterialTheme.typography.titleSmall)
        if (name.isNotEmpty()) Text(address, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (same != null) Button(onClick = { addTo(same) }) { Text("Add this address to $name") }
            else {
                Button(onClick = { addAsClient(name) }) { Text("Add as a client") }
                if (data.clients.isNotEmpty()) TextButton(onClick = { choosing = true }) { Text("Add to a client you have") }
            }
        }
    }
    if (choosing) ClientPicker(
        data.clients, onPick = { choosing = false; it?.let(::addTo) }, onNew = { choosing = false; addAsClient(it.ifEmpty { name }) }, onDismiss = { choosing = false },
        students = data.students, contacts = data.clientContacts, orNone = false,
    )
}

@Composable
private fun HarpyScope.Email(email: MailMessage, name: String, text: MailText?, files: List<MailAttachment>, state: MailState) {
    val context = LocalContext.current
    var quotedShown by rememberSaveable { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Panel {
        Column {
            Text(name, style = MaterialTheme.typography.titleSmall)
            // The address is there to be checked, because anyone can write under any name.
            if (!email.mine && name != email.fromAddress) Text(email.fromAddress, style = MaterialTheme.typography.bodyMedium, color = quiet)
            if (email.replyTo.isNotEmpty() && !email.mine) Text("Replies go to ${email.replyTo}", style = MaterialTheme.typography.bodyMedium, color = quiet)
            val to = email.recipients.filter { it != state.own }
            if (to.isNotEmpty()) Text("To " + to.joinToString(", ") { data.nameAt(it, state.messages) }, style = MaterialTheme.typography.bodyMedium, color = quiet)
            Text("${email.date.toDay().asShortDate(today)}, ${email.date.timeOfDay()}", style = MaterialTheme.typography.bodyMedium, color = quiet)
        }
        if (text == null) {
            Text(if (email.downloaded) "" else "Getting this email", style = MaterialTheme.typography.bodyLarge, color = quiet)
            return@Panel
        }
        val (words, earlier) = remember(text.text) { splitQuoted(text.text) }
        Words(words.ifBlank { if (files.isEmpty()) "This email has no text." else "" })
        if (earlier.isNotEmpty()) {
            if (quotedShown) Words(earlier)
            TextButton(onClick = { quotedShown = !quotedShown }) { Text(if (quotedShown) "Hide earlier emails" else "Show earlier emails") }
        }
        files.forEach { AttachmentRow(it) }
        if (text.html != null && (email.bulk || looksDesigned(text.html))) TextButton(onClick = { go(Routes.emailPage(email.id)) }) { Text("See the original layout") }
    }
}

private fun looksDesigned(html: String) = html.contains("<img", ignoreCase = true) || html.contains("<table", ignoreCase = true)

private const val LETTERS_AT_ONCE = 12_000

/** Text that can be selected, with its web addresses made into links. */
@Composable
private fun Words(text: String) {
    if (text.isEmpty()) return
    val context = LocalContext.current
    var shown by rememberSaveable { mutableIntStateOf(LETTERS_AT_ONCE) }
    val style = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    val linked = remember(text, shown, style) { withLinks(text.take(shown), style) { context.openWebLink(it) } }
    SelectionContainer { Text(linked, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge) }
    if (text.length > shown) TextButton(onClick = { shown += LETTERS_AT_ONCE }) { Text("Show more of this email") }
}

private val WEB = Regex("(https?://|www\\.)[^\\s<>\"“”]+", RegexOption.IGNORE_CASE)

internal fun withLinks(text: String, styles: TextLinkStyles, onOpen: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    var at = 0
    WEB.findAll(text).forEach { found ->
        // A full stop or bracket after a link belongs to the sentence.
        val link = found.value.trimEnd('.', ',', ';', ':', '!', '?', '\'', ')', ']', '>').let { if (it.count { c -> c == '(' } > it.count { c -> c == ')' }) "$it)" else it }
        append(text.substring(at, found.range.first))
        val address = if (link.startsWith("www.", ignoreCase = true)) "https://$link" else link
        withLink(LinkAnnotation.Clickable(address, styles) { onOpen(address) }) { append(link) }
        at = found.range.first + link.length
    }
    append(text.substring(at))
}

@Composable
private fun HarpyScope.AttachmentRow(file: MailAttachment) {
    val mail = mailbox()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf("") }
    fun fetch(then: (java.io.File) -> Unit) {
        busy = true
        problem = ""
        scope.launch {
            mail.fetch(file).fold(then) { problem = (it as MailTrouble).problem.text }
            busy = false
        }
    }
    val size = Formatter.formatShortFileSize(context, file.bytes)
    ListRow(file.name, detail = problem.ifEmpty { if (busy) "Downloading" else size }, onClick = { if (!busy) { if (file.isReceipt) asking = true else fetch { context.show(it, file.type) } } })
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(file.name) },
            text = { Text("Open it, or save it as the receipt for an expense.") },
            confirmButton = { TextButton(onClick = { asking = false; fetch { context.show(it, file.type) } }) { Text("Open") } },
            dismissButton = { TextButton(onClick = { asking = false; fetch { go(Routes.editExpense(shared = context.contentUri(it))) } }) { Text("Save as an expense") } },
        )
    }
}

private val MailAttachment.isReceipt get() = type == "application/pdf" || type.startsWith("image/")

private fun Context.show(file: java.io.File, type: String) {
    val open = Intent(Intent.ACTION_VIEW).setDataAndType(contentUri(file), type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        startActivity(Intent.createChooser(open, file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No app on this phone can open that", Toast.LENGTH_LONG).show()
    }
}
