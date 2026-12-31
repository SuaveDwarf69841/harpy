package app.harpy.feature.email

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.harpy.HarpyApp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.Client
import app.harpy.data.typeName
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.feature.clients.Reach
import app.harpy.feature.clients.askWho
import app.harpy.feature.clients.emailsOf
import app.harpy.feature.invoices.withSignature
import app.harpy.feature.paper.Paper
import app.harpy.feature.paper.printPaper
import app.harpy.platform.email
import app.harpy.ui.HarpyScope
import app.harpy.ui.LARGE_TEXT
import app.harpy.ui.ListRow
import app.harpy.ui.Routes
import app.harpy.ui.SectionTitle
import app.harpy.ui.StringBead
import app.harpy.ui.strings
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch

@Composable
fun mailbox(): Mailbox = (LocalContext.current.applicationContext as HarpyApp).mail

/** One line for Settings. */
@Composable
fun emailSummary(): String {
    val state by mailbox().state.collectAsState()
    return when {
        !state.connected -> "Read and answer clients' emails here"
        state.trouble?.problem?.needsSignIn == true -> "Harpy needs you to sign in again"
        else -> state.account!!.address
    }
}

/** For the top of Home, once an account is connected. Opening Home also looks for new email. */
@Composable
fun HarpyScope.EmailButton() {
    val mail = mailbox()
    val state by mail.state.collectAsState()
    LifecycleResumeEffect(state.connected) {
        mail.checkIfStale()
        onPauseOrDispose { }
    }
    if (!state.connected) return
    val unread = state.conversations.count { it.unread && !it.bulk }
    IconButton(onClick = { go(Routes.EMAIL) }, Modifier.semantics { contentDescription = if (unread == 0) "Email" else "Email, $unread unread" }) {
        BadgedBox({ if (unread > 0) Badge(containerColor = MaterialTheme.strings.gilt, contentColor = MaterialTheme.strings.hero) { Text("$unread") } }) { Icon(Icons.Outlined.Email, null) }
    }
}

/** An email that needs the harpist, for Home. */
class EmailAttention(val title: String, val detail: String, val route: String)

@Composable
fun HarpyScope.emailAttention(): List<EmailAttention> {
    val state by mailbox().state.collectAsState()
    return state.drafts.filter { it.state == DraftState.FAILED || it.state == DraftState.UNSURE }.map { draft ->
        val name = draft.sendTo.addresses().firstOrNull()?.let { data.nameAt(it, state.messages) } ?: "someone"
        if (draft.state == DraftState.FAILED) EmailAttention("Your email to $name wasn't sent", draft.subject, Routes.writeEmail(draft.id))
        else EmailAttention("Check whether your email to $name was sent", draft.subject, Routes.writeEmail(draft.id))
    } + listOfNotNull(state.trouble?.takeIf { it.problem.needsSignIn }?.let { EmailAttention("Sign in to your email again", it.signInReason(), Routes.EMAIL_SETUP) })
}

/** Starts an email to an address, or to several, in Harpy, or in the phone's email app when no account is connected here. */
@Composable
fun HarpyScope.emailStarter(): (String) -> Unit {
    val context = LocalContext.current
    val write = emailWriter() ?: return { context.email(it) }
    return { to -> write(MailDraft(sendTo = to.addresses().joinToString(", ")), emptyList()) }
}

/** Opens a new email with everything in [MailDraft] filled in, and the harpist's signature under it. Null when no account is connected. */
@Composable
fun HarpyScope.emailWriter(): ((MailDraft, List<OutgoingFile>) -> Unit)? {
    val mail = mailbox()
    val state by mail.state.collectAsState()
    val scope = rememberCoroutineScope()
    if (!state.connected) return null
    return { draft, files -> scope.launch { go(Routes.writeEmail(mail.startDraft(draft.copy(text = data.withSignature(draft.text)), files))) } }
}

/** Whether Harpy can write to whatever a client has as their [address]. */
@Composable
fun canEmail(address: String): Boolean = mailbox().state.collectAsState().value.connected && address.isNotBlank()

/** Opens a new email to [address] with a PDF of the paper in it. Only used when [canEmail]. */
@Composable
fun HarpyScope.paperEmailer(address: String, invoiceId: Long? = null): (Paper, String) -> Unit {
    val mail = mailbox()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return { paper, message ->
        scope.launch {
            val file = OutgoingFile(paper.fileName, "application/pdf", context.printPaper(paper, data.branding.logoFile))
            val draft = MailDraft(sendTo = address.addresses().joinToString(", "), subject = paper.subject, text = data.withSignature(message), invoiceId = invoiceId)
            go(Routes.writeEmail(mail.startDraft(draft, listOf(file))))
        }
    }
}

/** "9:41 am" today, and the day before that. */
fun Long.asMailTime(today: Long): String = toDay().let { if (it == today) timeOfDay() else it.asRelativeDate(today) }

fun Long.timeOfDay(): String = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).let { it.hour * 60 + it.minute }.asTime()

/** Who, what about, the first words, and the booking it belongs to, hung on that booking's string. */
@Composable
fun HarpyScope.ConversationRow(conversation: Conversation, state: MailState, showBooking: Boolean = true, showName: Boolean = true) {
    val booking = data.bookingFor(conversation, state.own, state.choices)
    val latest = conversation.latest
    val name = conversation.others(state.own).firstOrNull()?.let { data.nameAt(it, state.messages) } ?: "Yourself"
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val weight = if (conversation.unread) FontWeight.Bold else FontWeight.Medium
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { go(Routes.conversation(latest.id)) }.height(IntrinsicSize.Min).heightIn(min = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StringBead(booking?.let { MaterialTheme.strings.of(it.type) } ?: MaterialTheme.colorScheme.outline, open = booking == null || booking.status == BookingStatus.ENQUIRY, overhang = 0.dp)
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                val time = latest.date.asMailTime(today)
                val title = if (showName) name else conversation.subject
                val large = LocalDensity.current.fontScale > LARGE_TEXT
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(title, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.titleSmall, fontWeight = weight, maxLines = if (large) 3 else 1, overflow = TextOverflow.Ellipsis)
                    if (!large) Text(time, Modifier.alignByBaseline(), style = MaterialTheme.typography.labelMedium, color = quiet)
                }
                if (large) Text(time, style = MaterialTheme.typography.labelMedium, color = quiet)
                if (showName) Text(conversation.subject, style = MaterialTheme.typography.bodyMedium, fontWeight = if (conversation.unread) FontWeight.Medium else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val words = (if (latest.mine) "You: " else "") + latest.preview
                if (latest.preview.isNotBlank()) Text(words, style = MaterialTheme.typography.bodyMedium, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val notes = listOfNotNull(if (conversation.unread) "Unread" else null, booking?.takeIf { showBooking }?.let(::bookingLabel))
                if (notes.isNotEmpty()) Text(notes.joinToString(", "), style = MaterialTheme.typography.labelMedium, color = if (conversation.unread) MaterialTheme.colorScheme.primary else quiet)
            }
        }
        HorizontalDivider(Modifier.padding(start = 23.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** "Wedding, Sat 14 Feb". The person's name is already beside it. */
fun HarpyScope.bookingLabel(booking: Booking): String = "${booking.title.ifBlank { booking.typeName }}, ${booking.date.asShortDate(today)}"

/** A client's or a booking's emails, on that screen. Shows nothing until an account is connected. */
@Composable
fun HarpyScope.EmailSection(client: Client, booking: Booking? = null) {
    val state by mailbox().state.collectAsState()
    if (!state.connected || data.addressesOf(client).isEmpty()) return
    val theirs = state.conversations.filter { if (booking == null) data.clientIn(it, state.own)?.id == client.id else data.bookingFor(it, state.own, state.choices)?.id == booking.id }
    val start = emailStarter()
    val emails = data.emailsOf(client).ifEmpty { listOf(Reach(client.name, "", client.invoiceEmail)) }
    val write = askWho("Who do you want to email?", emails, together = true) { start(it.at) }
    var all by rememberSaveable { mutableStateOf(false) }
    SectionTitle("Emails") { TextButton(onClick = write) { Text("Write email") } }
    if (theirs.isEmpty()) Text(if (booking == null) "None in the last two months." else "None about this booking yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    // A long planning conversation would push everything else off the screen.
    val severalWrite = booking?.isPaidByAnother == true || emails.any { it.isOther }
    (if (all) theirs else theirs.take(3)).forEach { ConversationRow(it, state, showBooking = booking == null, showName = severalWrite) }
    if (!all && theirs.size > 3) TextButton(onClick = { all = true }) { Text("Show all ${theirs.size}") }
    if (booking == null) OlderEmails(client)
}

/** Looks through the whole mailbox for one client, which is only worth doing when asked. */
@Composable
private fun HarpyScope.OlderEmails(client: Client) {
    val mail = mailbox()
    val scope = rememberCoroutineScope()
    var result by rememberSaveable(client.id) { mutableStateOf("") }
    var looking by remember { mutableStateOf(false) }
    if (result.isEmpty()) {
        TextButton(
            onClick = {
                looking = true
                scope.launch {
                    val found = mail.findOlder(data.addressesOf(client))
                    looking = false
                    result = found.fold({ if (it == 0) "Everything from this client is here." else if (it == 1) "Found 1 older email." else "Found $it older emails." }, { (it as MailTrouble).problem.text })
                }
            },
            enabled = !looking,
        ) { Text(if (looking) "Looking for older emails" else "Find older emails") }
    } else Text(result, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

fun Context.openWebLink(link: String) {
    if (!isWebLink(link)) return
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No app on this phone can open that", Toast.LENGTH_LONG).show()
    }
}

private fun MailTrouble.signInReason() = if (problem == MailProblem.WRONG_PASSWORD) "Your email provider no longer accepts the password Harpy has." else problem.text

/** Something wrong with the account, said once above the list. */
@Composable
internal fun HarpyScope.TroubleRow(trouble: MailTrouble) {
    val signIn = trouble.problem.needsSignIn
    ListRow(
        if (signIn) "Sign in again" else "New email couldn't be checked", detail = if (signIn) trouble.signInReason() else listOf(trouble.problem.text, trouble.detail).filter { it.isNotBlank() }.joinToString(" "),
        string = if (signIn) MaterialTheme.colorScheme.error else MaterialTheme.strings.warning, onClick = if (signIn) ({ go(Routes.EMAIL_SETUP) }) else null,
    )
}
