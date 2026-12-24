package app.harpy.feature.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.Payment
import app.harpy.domain.FinancialYear
import app.harpy.domain.InvoiceState
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.isActive
import app.harpy.domain.summarise
import app.harpy.feature.bookings.STILL_OWED
import app.harpy.feature.contracts.contractFor
import app.harpy.feature.email.MailDraft
import app.harpy.feature.email.addresses
import app.harpy.feature.email.canEmail
import app.harpy.feature.email.emailWriter
import app.harpy.feature.email.paperEmailer
import app.harpy.feature.paper.PaperScreen
import app.harpy.feature.paper.sendPaper
import app.harpy.feature.tax.isLocked
import app.harpy.feature.tax.setAsideFrom
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.platform.shareText
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.FactRow
import app.harpy.ui.FirstFew
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.Panel
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings
import kotlinx.coroutines.launch

/** What is open over the invoice screen. */
private enum class Asking { NOTHING, SENT, ACCEPT, VOID, DELETE }

/** Everything on the client's copy that the harpist can change, to notice when they have. Payments don't make a copy out of date, but credit does. */
private fun HarpyData.contentsOf(invoice: Invoice): Int = listOf(
    invoice.copy(status = DocumentStatus.SENT, incomeType = IncomeType.EVENTS, quoteId = null), linesOf(invoice.id).map { listOf(it.description, it.quantity, it.unitCents) },
    paymentsOf(invoice.id).filter { it.creditInvoiceId != null }.map { it.creditInvoiceId to it.amountCents },
).toString().hashCode()

/** One quote or invoice: lines, payments, share as PDF, turn a quote into an invoice. [changed] when the client has an older copy of it. */
@Composable
fun HarpyScope.InvoiceScreen(id: Long, changed: Boolean = false) {
    val invoice = data.invoice(id) ?: return
    val summary = data.summarise(invoice, today)
    val isQuote = invoice.kind == DocumentKind.QUOTE
    val isDraft = invoice.status == DocumentStatus.DRAFT
    val made = if (isQuote) data.invoiceMadeFrom(invoice) else null
    val noun = if (isQuote) "quote" else "invoice"
    val covered = data.bookingsOn(id)

    var asking by rememberSaveable { mutableStateOf(Asking.NOTHING) }
    // The payment being edited: null for none, 0 for a new one.
    var payment by rememberSaveable { mutableStateOf<Long?>(null) }
    var refunding by rememberSaveable { mutableStateOf(false) }

    // What the client has, as far as this screen knows: how it was when it was opened, or last sent from here.
    var theirs by rememberSaveable { mutableStateOf(if (changed) null else data.contentsOf(invoice)) }
    if (isDraft) theirs = data.contentsOf(invoice)
    val outOfDate = invoice.status == DocumentStatus.SENT && theirs != data.contentsOf(invoice)

    fun setStatus(status: DocumentStatus) = write { invoices().update(invoice.copy(status = status)) }

    val context = LocalContext.current
    val sender = invoiceSender(invoice, outOfDate) { asking = Asking.SENT }
    val sharePdf = { theirs = data.contentsOf(invoice); sender() }
    val client = data.client(invoice.clientId)
    val emailed = canEmail(client)
    val shareElsewhere = invoiceSharer(invoice, outOfDate) { asking = Asking.SENT }
    val writeEmail = emailWriter()

    Screen(
        invoice.number, ::back,
        actions = {
            if (isDraft || invoice.status == DocumentStatus.SENT) {
                IconButton(onClick = { go(Routes.editInvoice(id)) }) { Icon(Icons.Outlined.Edit, "Edit $noun") }
            }
            MoreMenu(
                listOfNotNull(
                    if (invoice.status == DocumentStatus.SENT && data.paymentsOf(id).isEmpty()) "Mark as not sent" to { setStatus(DocumentStatus.DRAFT) } else null,
                    if (invoice.status == DocumentStatus.DECLINED) "Reopen quote" to { setStatus(DocumentStatus.SENT) } else null,
                    if (emailed) "Send with another app" to shareElsewhere else null,
                    // The dates on it have been charged for, so the next one starts from what hasn't.
                    if (covered.isNotEmpty() && !isQuote) "Invoice them again" to { go(Routes.editInvoice(clientId = invoice.clientId, toBill = true)) }
                    else "Make a copy" to {
                        val copy = data.repeatOf(invoice, today)
                        write(then = { new: Long -> go(Routes.invoice(new)) }) { invoices().save(copy.invoice, copy.lines, covered.map { it.id }) }
                    },
                    data.booking(invoice.bookingId)?.takeIf { data.contractFor(it.id) == null && invoice.status != DocumentStatus.VOID }?.let {
                        "Write a contract" to { go(Routes.editContract(bookingId = it.id, clientId = invoice.clientId)) }
                    },
                    if (summary.paidCents > 0) "Record a refund" to { refunding = true; payment = 0 } else null,
                    if (!isQuote && invoice.status == DocumentStatus.SENT) "Void invoice" to { asking = Asking.VOID } else null,
                    if (invoice.status == DocumentStatus.VOID) "Restore invoice" to { setStatus(DocumentStatus.SENT) } else null,
                    if (isQuote || isDraft) "Delete $noun" to { asking = Asking.DELETE } else null,
                ),
            )
        },
        bottomBar = {
            when {
                isDraft -> SaveBar("Send as PDF", sharePdf)
                isQuote && invoice.status == DocumentStatus.SENT -> SaveBar("Accepted: make the invoice") { asking = Asking.ACCEPT }
                isQuote && invoice.status == DocumentStatus.ACCEPTED && made == null -> SaveBar("Make the invoice") { asking = Asking.ACCEPT }
                summary.nextDue != null -> SaveBar("Record a payment") { refunding = false; payment = 0 }
            }
        },
    ) { padding ->
        ScrollBody(padding) {
            Heading(summary)

            val missing = missingDetails(data.settings, invoice)
            if (isDraft && missing.isNotEmpty()) {
                ListRow(
                    "Before you send this", detail = "Add your ${missing.asSentence()} in Settings.",
                    string = MaterialTheme.strings.warning, onClick = { go(Routes.SETTINGS) },
                )
            }
            if (outOfDate) {
                ListRow(
                    "Your client has the old one", detail = "You've changed this $noun since you sent it. Tap to send the new one.",
                    string = MaterialTheme.strings.warning, onClick = sharePdf,
                )
            }
            if (summary.nextDue != null && data.booking(invoice.bookingId)?.status == BookingStatus.CANCELLED) {
                ListRow("This still counts as owed to you", detail = STILL_OWED, string = MaterialTheme.strings.warning, onClick = { asking = Asking.VOID })
            }
            QuickActions(
                listOfNotNull(
                    QuickAction("Preview", Icons.Outlined.Visibility) { go(Routes.invoicePaper(id)) },
                    if (isDraft) QuickAction("Mark as sent", Icons.Outlined.Check) { setStatus(DocumentStatus.SENT) }
                    else QuickAction(if (summary.state == InvoiceState.PAID) "Send receipt" else "Send", Icons.AutoMirrored.Outlined.Send, sharePdf),
                    if (summary.nextDue == null) null else QuickAction("Remind", Icons.Outlined.Notifications) {
                        val subject = "Payment reminder for ${invoice.number}"
                        val message = data.reminderMessage(summary, today)
                        if (emailed && writeEmail != null) writeEmail(MailDraft(sendTo = client!!.email.addresses().joinToString(", "), subject = subject, text = message), emptyList())
                        else context.shareText(message, subject)
                    },
                    if (isQuote && invoice.status == DocumentStatus.SENT) QuickAction("Declined", Icons.Outlined.Close) { setStatus(DocumentStatus.DECLINED) } else null,
                ),
            )

            if (client != null) {
                ListRow(client.name, detail = listOf(client.phone, client.email).filter(String::isNotBlank).joinToString("\n"), onClick = { go(Routes.client(client.id)) })
            }
            CreditOffers(invoice)
            made?.let { ListRow("Invoice ${it.number}", detail = "Made from this quote", onClick = { go(Routes.invoice(it.id)) }) }
            data.invoice(invoice.quoteId)?.let { ListRow("Quote ${it.number}", detail = "This invoice was made from it", onClick = { go(Routes.invoice(it.id)) }) }
            data.booking(invoice.bookingId)?.let { Covered(it) }
            FirstFew(covered, "Show all ${covered.size}") { Covered(it) }

            SectionTitle("What it's for")
            Items(summary)

            if (!isQuote && (data.paymentsOf(id).isNotEmpty() || invoice.status == DocumentStatus.SENT)) {
                SectionTitle("Payments")
                if (data.paymentsOf(id).isEmpty()) Text("Nothing received yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                data.paymentsOf(id).forEach {
                    ListRow(
                        it.date.asShortDate(today), detail = data.creditLabel(it) ?: if (it.amountCents < 0) "Refund, ${it.method.lowercase()}" else it.method,
                        trailing = it.amountCents.asMoney(), onClick = { refunding = it.amountCents < 0; payment = it.id },
                    )
                }
                data.paymentsOf(id).lastOrNull { it.creditInvoiceId == null }?.let { data.setAsideFrom(it, today) }?.takeIf { it.totalCents >= 100 }?.let {
                    // In whole dollars, because it is an estimate.
                    Text(
                        "Set aside about $${(it.totalCents + 50) / 100} of the last payment for ${if (it.gstCents > 0) "tax and GST" else "tax"}.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (invoice.notes.isNotBlank()) Panel { LabelledText("Note to client", invoice.notes) }
        }
    }

    payment?.let { paymentId ->
        val stored = data.paymentsOf(id).firstOrNull { it.id == paymentId }
        if (stored?.creditInvoiceId != null) CreditDialog(stored) { payment = null }
        else PaymentDialog(summary, stored, refunding) { payment = null }
    }
    val close = { asking = Asking.NOTHING }
    when (asking) {
        Asking.NOTHING -> {}
        Asking.SENT -> SentDialog(invoice, close)
        Asking.ACCEPT -> ConfirmDialog(
            "Make an invoice from this quote?",
            "The quote will be marked as accepted" + when (val count = data.bookingsFor(invoice).count { it.isActive }) {
                0 -> ""
                1 -> " and its booking as confirmed"
                else -> " and its $count bookings as confirmed"
            } +
                ". You can check the invoice before you send it.",
            "Make invoice", { close(); write(then = { new: Long -> go(Routes.invoice(new)) }) { acceptQuote(id, today) } }, close,
        )
        Asking.VOID -> ConfirmDialog(
            "Void ${invoice.number}?",
            "It will stop counting as money owed, and stays in your records." +
                if (summary.paidCents > 0) " The ${summary.paidCents.asMoney()} you received still counts as income. If you gave it back, record a refund." else "",
            "Void", { close(); setStatus(DocumentStatus.VOID) }, close,
        )
        Asking.DELETE -> ConfirmDialog(
            "Delete ${invoice.number}?", DELETED_NOTE,
            "Delete", { close(); delete("${invoice.kind.label} ${invoice.number}, ${data.client(invoice.clientId)?.name.orEmpty()}", then = ::back) { invoices().delete(invoice) } }, close,
        )
    }
}

/** A booking that the invoice is for. */
@Composable
private fun HarpyScope.Covered(booking: Booking) = ListRow(
    data.titleOf(booking), detail = listOf(booking.date.asShortDate(today), booking.venue).filter(String::isNotBlank).joinToString(", "),
    string = if (booking.isActive) MaterialTheme.strings.of(booking.type) else MaterialTheme.colorScheme.outline,
    trailingDetail = if (booking.isActive) "" else booking.status.label, onClick = { go(Routes.booking(booking.id)) },
)

/** Makes the PDF and opens an email with it in Harpy, or the person's choice of app when Harpy can't email this client. */
@Composable
private fun HarpyScope.invoiceSender(invoice: Invoice, again: Boolean = false, onDraftShared: () -> Unit): () -> Unit {
    val client = data.client(invoice.clientId)
    val email = paperEmailer(client, invoice.id)
    val share = invoiceSharer(invoice, again, onDraftShared)
    return if (canEmail(client)) ({ email(data.paperFor(invoice), data.coverMessage(invoice, today, again)) }) else share
}

/** Makes the PDF and opens the person's choice of app to send it. Android doesn't say whether a draft was really sent, so [onDraftShared] asks. */
@Composable
private fun HarpyScope.invoiceSharer(invoice: Invoice, again: Boolean, onDraftShared: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            context.sendPaper(data.paperFor(invoice), data.branding.logoFile, data.client(invoice.clientId)?.email.orEmpty(), data.coverMessage(invoice, today, again))
            if (invoice.status == DocumentStatus.DRAFT) onDraftShared()
        }
    }
}

@Composable
private fun HarpyScope.SentDialog(invoice: Invoice, onClose: () -> Unit) = ConfirmDialog(
    "Did you send it?",
    if (invoice.kind == DocumentKind.QUOTE) "Harpy will track this quote until it's accepted or it ends." else "Harpy will track this invoice until it's paid.",
    "Yes, it's sent", { onClose(); write { invoices().update(invoice.copy(status = DocumentStatus.SENT)) } }, onClose, "Not yet",
)

/** The quote or invoice as the client will see it. */
@Composable
fun HarpyScope.InvoicePaperScreen(id: Long) {
    val invoice = data.invoice(id) ?: return
    var asking by rememberSaveable { mutableStateOf(false) }
    PaperScreen(invoice.number, remember(data, invoice) { data.paperFor(invoice) }, "Send as PDF", invoiceSender(invoice) { asking = true })
    if (asking) SentDialog(invoice) { asking = false }
}

@Composable
fun MoreMenu(actions: List<Pair<String, () -> Unit>>) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "More") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            actions.forEach { (label, action) ->
                DropdownMenuItem({ Text(label, style = MaterialTheme.typography.bodyLarge) }, onClick = { open = false; action() })
            }
        }
    }
}

/** How much it is, where it is up to, and what happens next. */
@Composable
private fun HarpyScope.Heading(summary: InvoiceSummary) {
    val invoice = summary.invoice
    val isQuote = invoice.kind == DocumentKind.QUOTE
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(summary.state.label, style = MaterialTheme.typography.titleSmall, color = summary.state.color())
        Text(summary.totalCents.asMoney(), style = MaterialTheme.typography.displaySmall)
        val due = summary.nextDue
        val next = when {
            due != null -> summary.nextText(today)
            isQuote && invoice.status == DocumentStatus.SENT -> if (invoice.dueDate < today) "Ended ${invoice.dueDate.asShortDate(today)}" else "Open until ${invoice.dueDate.asShortDate(today)}"
            summary.owingCents < 0 && invoice.status == DocumentStatus.SENT -> "Paid ${(-summary.owingCents).asMoney()} too much"
            else -> ""
        }
        if (next.isNotBlank()) Text(next, style = MaterialTheme.typography.bodyLarge)
        if (summary.paidCents > 0 && summary.owingCents > 0 && invoice.status == DocumentStatus.SENT) {
            LinearProgressIndicator(
                { summary.paidCents / summary.totalCents.toFloat() }, Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp).height(8.dp).clearAndSetSemantics {},
                color = MaterialTheme.strings.good, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {},
            )
            Text(
                "${summary.paidCents.asMoney()} of ${summary.totalCents.asMoney()} paid",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HarpyScope.Items(summary: InvoiceSummary) {
    val invoice = summary.invoice
    val isQuote = invoice.kind == DocumentKind.QUOTE
    Panel {
        data.linesOf(invoice.id).forEach { line ->
            FactRow(line.description + if (line.quantity > 1) "\n${line.quantity} × ${line.unitCents.asMoney()}" else "", (line.quantity * line.unitCents).asMoney())
        }
        FactRow("Total", summary.totalCents.asMoney(), strong = true)
        if (invoice.includesGst) FactRow("Includes GST of", summary.gstCents.asMoney())
        if (summary.paidCents != 0L) {
            FactRow("Paid", summary.paidCents.asMoney())
            if (invoice.status == DocumentStatus.SENT || invoice.status == DocumentStatus.DRAFT) FactRow("Still to pay", maxOf(0, summary.owingCents).asMoney(), strong = true)
        }
    }
    Panel {
        FactRow(if (isQuote) "Quote date" else "Invoice date", invoice.issueDate.asLongDate())
        if (invoice.depositCents > 0) {
            FactRow("Deposit", invoice.depositCents.asMoney())
            invoice.depositDueDate?.let { FactRow("Deposit due", it.asLongDate()) }
        }
        FactRow(if (isQuote) "Quote ends" else if (invoice.depositCents > 0) "Balance due" else "Payment due", invoice.dueDate.asLongDate())
    }
}

private val METHODS = listOf("Bank transfer", "Cash", "Card", "Other")

@Composable
internal fun HarpyScope.PaymentDialog(summary: InvoiceSummary, original: Payment?, refund: Boolean, onClose: () -> Unit) {
    val suggested = if (refund) 0 else summary.nextDue?.cents ?: 0
    // A refund is stored as a negative payment, and typed as a plain amount.
    var cents by rememberSaveable { mutableLongStateOf(original?.let { kotlin.math.abs(it.amountCents) } ?: suggested) }
    var date by rememberSaveable { mutableLongStateOf(original?.date ?: today) }
    var method by rememberSaveable { mutableStateOf(original?.method ?: METHODS.first()) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val received = summary.paidCents - (original?.amountCents ?: 0)
    val owing = summary.totalCents - received
    val error = when {
        cents <= 0 -> "Enter the amount"
        refund && cents > received -> "You've only received ${received.asMoney()}"
        else -> ""
    }
    val locked = if (data.isLocked(date)) "${FinancialYear.of(date).label} is locked. Unlock it on the Tax tab first, under Year-end checklist." else ""
    val help = if (!refund && summary.invoice.status == DocumentStatus.SENT && cents > owing) "That's ${(cents - maxOf(0, owing)).asMoney()} more than they owe" else ""
    val noun = if (refund) "refund" else "payment"

    FormDialog(
        if (original == null) "Record a $noun" else "Edit $noun",
        onSave = {
            tried = true
            if (error.isEmpty() && locked.isEmpty()) {
                val saved = Payment(original?.id ?: 0, summary.invoice.id, date, if (refund) -cents else cents, method)
                write { invoices().save(saved) }
                onClose()
            }
        },
        onClose = onClose,
        onDelete = if (original == null) null else ({ delete("${if (refund) "Refund" else "Payment"} of ${kotlin.math.abs(original.amountCents).asMoney()} for ${summary.invoice.number}") { invoices().delete(original) }; onClose() }),
    ) {
        MoneyField("Amount", cents, { cents = it }, help = help, error = if (tried) error else "")
        DateField(if (refund) "Date refunded" else "Date received", date, { date = it })
        if (locked.isNotEmpty()) Text(locked, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (date > today) Text("This date hasn't happened yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChoiceChips(method, (METHODS + method).distinct(), { it }, { method = it })
    }
}
