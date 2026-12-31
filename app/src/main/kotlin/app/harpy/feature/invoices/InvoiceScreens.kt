package app.harpy.feature.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.BankLine
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.Invoice
import app.harpy.data.OTHER_METHOD
import app.harpy.data.PAYMENT_METHODS
import app.harpy.data.Payment
import app.harpy.data.methodInSentence
import app.harpy.data.otherMethod
import app.harpy.data.pastPaymentMethods
import app.harpy.domain.FinancialYear
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.isActive
import app.harpy.domain.summarise
import app.harpy.feature.bookings.STILL_OWED
import app.harpy.feature.contracts.contractFor
import app.harpy.feature.clients.emailFor
import app.harpy.feature.clients.worksFor
import app.harpy.feature.email.MailDraft
import app.harpy.feature.email.addresses
import app.harpy.feature.email.canEmail
import app.harpy.feature.email.emailWriter
import app.harpy.feature.email.paperEmailer
import app.harpy.feature.expenses.SmallNote
import app.harpy.feature.paper.PaperScreen
import app.harpy.feature.paper.PaperSheet
import app.harpy.feature.paper.rememberLogo
import app.harpy.feature.paper.sendPaper
import app.harpy.feature.tax.isLocked
import app.harpy.feature.tax.setAsideFrom
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.platform.shareText
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.Field
import app.harpy.ui.FirstFew
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.OtherField
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings
import kotlinx.coroutines.launch

/** What is open over the invoice screen. */
private enum class Asking { NOTHING, SENT, ACCEPT, VOID, DELETE }

/** One quote or invoice: lines, payments, share as PDF, turn a quote into an invoice. */
@Composable
fun HarpyScope.InvoiceScreen(id: Long) {
    val invoice = data.invoice(id) ?: return
    val summary = data.summarise(invoice, today)
    val isQuote = invoice.kind == DocumentKind.QUOTE
    val isDraft = invoice.status == DocumentStatus.DRAFT
    val made = if (isQuote) data.invoiceMadeFrom(invoice) else null
    val noun = if (isQuote) "quote" else "invoice"
    val covered = data.bookingsOn(id)

    var asking by rememberSaveable { mutableStateOf(Asking.NOTHING) }
    // 0 to record a new payment, or the credit being looked at. A payment is edited from its receipt.
    var payment by rememberSaveable { mutableStateOf<Long?>(null) }
    var refunding by rememberSaveable { mutableStateOf(false) }

    fun setStatus(status: DocumentStatus) = write { invoices().update(invoice.copy(status = status)) }

    val context = LocalContext.current
    val outOfDate = isOutOfDate(invoice)
    val sharePdf = invoiceSender(invoice) { asking = Asking.SENT }
    val client = data.client(invoice.clientId)
    val sendTo = data.emailFor(invoice)
    val emailed = canEmail(sendTo)
    val shareElsewhere = invoiceSharer(invoice) { asking = Asking.SENT }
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
                    if (!isQuote) "Change the email's wording" to { go(Routes.INVOICE_EMAIL) } else null,
                    // The dates on it have been charged for, so the next one starts from what hasn't.
                    if (covered.isNotEmpty() && !isQuote) "Invoice them again" to { go(Routes.editInvoice(clientId = invoice.clientId, toBill = true)) }
                    else "Make a copy" to {
                        val copy = data.repeatOf(invoice, today)
                        write(then = { new: Long -> go(Routes.invoice(new)) }) { invoices().save(copy.invoice, copy.lines, covered.map { it.id }) }
                    },
                    data.bookingsFor(invoice).firstOrNull { it.isActive && (it.type != BookingType.LESSON || covered.isEmpty()) }?.takeIf { data.contractFor(it.id) == null && invoice.status != DocumentStatus.VOID }?.let {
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
                    else QuickAction("Send", Icons.AutoMirrored.Outlined.Send, sharePdf),
                    if (summary.nextDue == null) null else QuickAction("Remind", Icons.Outlined.Notifications) {
                        val subject = "Payment reminder for ${invoice.number}"
                        val message = data.reminderMessage(summary, today)
                        if (emailed && writeEmail != null) writeEmail(MailDraft(sendTo = sendTo.addresses().joinToString(", "), subject = subject, text = message), emptyList())
                        else context.shareText(data.signedOff(message), subject)
                    },
                    if (isQuote && invoice.status == DocumentStatus.SENT) QuickAction("Declined", Icons.Outlined.Close) { setStatus(DocumentStatus.DECLINED) } else null,
                    data.receiptsFor(id).lastOrNull()?.let { QuickAction("Receipt", Icons.AutoMirrored.Outlined.ReceiptLong) { go(Routes.receipt(it.id)) } },
                ),
            )
            CreditOffers(invoice)
            made?.let { ListRow("Invoice ${it.number}", detail = "Made from this quote", onClick = { go(Routes.invoice(it.id)) }) }
            data.invoice(invoice.quoteId)?.let { ListRow("Quote ${it.number}", detail = "This invoice was made from it", onClick = { go(Routes.invoice(it.id)) }) }
            PaperSheet(remember(data, invoice) { data.paperFor(invoice) }, rememberLogo(data.branding.logoFile), onClickLabel = "See the PDF page") { go(Routes.invoicePaper(id)) }

            if (client != null) {
                ListRow(client.name, detail = listOf(client.worksFor, client.phone, sendTo).filter(String::isNotBlank).joinToString("\n"), onClick = { go(Routes.client(client.id)) })
            }
            data.booking(invoice.bookingId)?.let { Covered(it) }
            FirstFew(covered, "Show all ${covered.size}") { Covered(it) }

            if (!isQuote && (data.paymentsOf(id).isNotEmpty() || invoice.status == DocumentStatus.SENT)) {
                SectionTitle("Payments")
                if (data.paymentsOf(id).isEmpty()) Text("Nothing received yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                data.paymentsOf(id).forEach {
                    ListRow(
                        it.date.asShortDate(today), detail = data.creditLabel(it) ?: if (it.amountCents < 0) "Refund, ${it.methodInSentence}" else listOf(it.method, data.keptText(it)).filter(String::isNotEmpty).joinToString(),
                        trailing = it.amountCents.asMoney(), trailingDetail = if (it.creditInvoiceId == null) "Receipt" else "",
                        onClick = { if (it.creditInvoiceId == null) go(Routes.receipt(it.id)) else payment = it.id },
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
        }
    }

    payment?.let { paymentId ->
        val credit = data.paymentsOf(id).firstOrNull { it.id == paymentId }
        if (credit != null) CreditDialog(credit) { payment = null }
        else PaymentDialog(summary, null, refunding, onSaved = { go(Routes.receipt(it)) }) { payment = null }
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
            } + ". " + data.payerFor(invoice)?.takeIf { it.id != invoice.clientId }?.let { "The invoice goes to ${it.name.trim()}. " }.orEmpty() +
                "You can check the invoice before you send it.",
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
private fun HarpyScope.invoiceSender(invoice: Invoice, onDraftShared: () -> Unit): () -> Unit {
    val sendTo = data.emailFor(invoice)
    val email = paperEmailer(sendTo, invoice.id)
    val share = invoiceSharer(invoice, onDraftShared)
    val again = isOutOfDate(invoice)
    return if (canEmail(sendTo)) ({ email(data.paperFor(invoice), data.coverMessage(invoice, today, again)); sentAgain(invoice.id) }) else share
}

/** Makes the PDF and opens the person's choice of app to send it. Android doesn't say whether a draft was really sent, so [onDraftShared] asks. */
@Composable
private fun HarpyScope.invoiceSharer(invoice: Invoice, onDraftShared: () -> Unit): () -> Unit {
    val again = isOutOfDate(invoice)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            context.sendPaper(data.paperFor(invoice), data.branding.logoFile, data.emailFor(invoice), data.coverMessage(invoice, today, again))
            sentAgain(invoice.id)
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
internal fun HarpyScope.PaymentDialog(
    summary: InvoiceSummary, original: Payment?, refund: Boolean, onSaved: (Long) -> Unit = {}, onDeleted: () -> Unit = {}, line: BankLine? = null, onClose: () -> Unit,
) {
    // Money on a void invoice may be a deposit the harpist is keeping, so its refund is left for them to fill in.
    val suggested = if (refund) Credit(summary.invoice, data.creditOn(summary.invoice)).let { if (it.isOwed) it.cents else 0 } else summary.nextDue?.cents ?: 0
    // As it was when this opened. Empty for a new one.
    val opened by rememberDraft { listOfNotNull(original) }
    // A refund is stored as a negative payment, and typed as a plain amount.
    var cents by rememberSaveable { mutableLongStateOf(original?.let { kotlin.math.abs(it.amountCents) } ?: line?.amountCents ?: suggested) }
    var date by rememberSaveable { mutableLongStateOf(original?.date ?: line?.date ?: today) }
    var method by rememberSaveable { mutableStateOf(original?.method?.let { if (it in PAYMENT_METHODS) it else OTHER_METHOD } ?: PAYMENT_METHODS.first()) }
    var otherMethod by rememberSaveable { mutableStateOf(original?.method?.takeIf { it !in PAYMENT_METHODS && it != OTHER_METHOD }.orEmpty()) }
    var tried by rememberSaveable { mutableStateOf(false) }
    // What an agency or a card reader took out before the rest arrived.
    var kept by rememberSaveable { mutableStateOf<KeptFee?>(null) }
    var keptBy by rememberSaveable { mutableStateOf("") }
    val payer = data.client(summary.invoice.clientId)?.name?.trim().orEmpty()
    val missing = if (original == null && !refund) summary.missingFrom(cents) else 0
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
                val fee = kept.takeIf { missing > 0 }
                val all = if (fee == null) cents else cents + missing
                val saved = Payment(original?.id ?: 0, summary.invoice.id, date, if (refund) -all else all, if (method == OTHER_METHOD) otherMethod(otherMethod) else method)
                val caughtUp = catchUp(opened.firstOrNull() ?: saved, saved, original)
                val expenses = if (fee != null) listOf(data.keptExpense(saved, missing, fee, keptBy)) else original?.let(data::keptFrom).orEmpty()
                write(then = onSaved) { savePayment(caughtUp, summary.invoice.number, expenses) }
                onClose()
            }
        },
        onClose = onClose,
        onDelete = if (original == null) null else ({ delete("${if (refund) "Refund" else "Payment"} of ${kotlin.math.abs(original.amountCents).asMoney()} for ${summary.invoice.number}", files = data.keptFrom(original).mapNotNull { it.receiptFile }, then = onDeleted) { data.keptFrom(original).forEach { expenses().delete(it) }; invoices().delete(original) }; onClose() }),
    ) {
        MoneyField("Amount", cents, { cents = it }, help = help, error = if (tried) error else "")
        if (missing > 0) {
            SwitchRow(
                "Someone kept the other ${missing.asMoney()}", kept != null,
                { on ->
                    kept = if (on) KeptFee.COMMISSION else null
                    keptBy = if (on) payer else ""
                },
                help = "Such as an agency's commission or a card fee",
            )
            kept?.let { chosen ->
                ChoiceChips(chosen, KeptFee.entries, { it.label }, { now ->
                    // Whoever pays by card isn't the one who keeps the fee.
                    if (now != chosen && keptBy == if (chosen == KeptFee.COMMISSION) payer else "") keptBy = if (now == KeptFee.COMMISSION) payer else ""
                    kept = now
                })
                Field("Who kept it", keptBy, { keptBy = it }, capitals = KeyboardCapitalization.Words)
                SmallNote(
                    "Harpy records ${(cents + missing).asMoney()} as paid, and ${missing.asMoney()} as an expense." +
                        if (data.settings.gstRegistered) " If they charged you GST, add it to the expense from their tax invoice." else "",
                )
            }
        }
        original?.let(data::keptText)?.takeIf { it.isNotEmpty() }?.let { SmallNote("$it. It's in your expenses, and goes from there if you delete this payment.") }
        DateField(if (refund) "Date refunded" else "Date received", date, { date = it })
        if (locked.isNotEmpty()) Text(locked, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (date > today) Text("This date hasn't happened yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChoiceChips(method, PAYMENT_METHODS + OTHER_METHOD, { it }, { method = it })
        if (method == OTHER_METHOD) OtherField(if (refund) "How you paid it back" else "How they paid", otherMethod, { otherMethod = it }, data.pastPaymentMethods(), example = "PayPal or a cheque")
    }
}
