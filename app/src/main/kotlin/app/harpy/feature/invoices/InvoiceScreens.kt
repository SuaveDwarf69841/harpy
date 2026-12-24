package app.harpy.feature.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.Invoice
import app.harpy.data.Payment
import app.harpy.domain.FinancialYear
import app.harpy.domain.InvoiceState
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.summarise
import app.harpy.domain.unpaidInvoices
import app.harpy.platform.newShareFile
import app.harpy.platform.shareFile
import app.harpy.platform.shareText
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.listPadding
import app.harpy.ui.strings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Show(val label: String) { ALL("All"), INVOICES("Invoices"), QUOTES("Quotes"), DRAFTS("Drafts") }

@Composable
private fun InvoiceState.color(): Color = when (this) {
    InvoiceState.OVERDUE -> MaterialTheme.colorScheme.error
    InvoiceState.UNPAID, InvoiceState.PART_PAID, InvoiceState.EXPIRED -> MaterialTheme.strings.warning
    InvoiceState.PAID, InvoiceState.ACCEPTED -> MaterialTheme.strings.good
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Who owes what, then all quotes and invoices. Links to expenses, trips and the price list. */
@Composable
fun HarpyScope.MoneyScreen() {
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    val summaries = remember(data, today) { data.invoices.map { data.summarise(it, today) } }
    val unpaid = remember(data, today) { data.unpaidInvoices(today) }
    val listed = summaries.filter {
        when (show) {
            Show.ALL -> true
            Show.INVOICES -> it.invoice.kind == DocumentKind.INVOICE
            Show.QUOTES -> it.invoice.kind == DocumentKind.QUOTE
            Show.DRAFTS -> it.invoice.status == DocumentStatus.DRAFT
        }
    }

    Screen("Money", floatingAction = { NewButton() }) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                val year = FinancialYear.of(today)
                val overdue = unpaid.filter { it.state == InvoiceState.OVERDUE }.sumOf { it.nextDue!!.cents }
                Panel {
                    FactRow("Still owed to you", unpaid.sumOf { it.owingCents }.asMoney(), strong = true)
                    if (overdue > 0) FactRow("Overdue now", overdue.asMoney(), valueColor = MaterialTheme.colorScheme.error)
                    FactRow("Received in ${year.label}", data.payments.filter { it.date in year }.sumOf { it.amountCents }.asMoney())
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Link("Expenses", Modifier.weight(1f)) { go(Routes.EXPENSES) }
                    Link("Trips", Modifier.weight(1f)) { go(Routes.TRIPS) }
                    Link("Price list", Modifier.weight(1f)) { go(Routes.PACKAGES) }
                }
            }
            if (data.invoices.isEmpty()) {
                item {
                    EmptyState("No quotes or invoices yet", "Make a quote for a new client, or go straight to an invoice.", "New invoice") { go(Routes.editInvoice()) }
                }
                return@LazyColumn
            }
            item { SectionTitle("Who owes you") }
            if (unpaid.isEmpty()) item { Text("Everyone has paid.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(unpaid, key = { "due${it.invoice.id}" }) { UnpaidRow(it) }

            item { SectionTitle("Quotes and invoices") }
            item { ChoiceChips(show, Show.entries, { it.label }, { show = it }) }
            if (listed.isEmpty()) item { Text("None to show.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(listed, key = { it.invoice.id }) { summary ->
                val invoice = summary.invoice
                ListRow(
                    data.client(invoice.clientId)?.name.orEmpty(), detail = "${invoice.number}, ${invoice.issueDate.asShortDate(today)}",
                    trailing = summary.totalCents.asMoney(), trailingDetail = summary.state.label, trailingDetailColor = summary.state.color(),
                    onClick = { go(Routes.invoice(invoice.id)) },
                )
            }
        }
    }
}

@Composable
private fun Link(label: String, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp)) { Text(label, maxLines = 1) }
}

@Composable
private fun HarpyScope.NewButton() {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        ExtendedFloatingActionButton(text = { Text("New") }, icon = { Icon(Icons.Filled.Add, "New") }, onClick = { open = true })
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem({ Text("Invoice", style = MaterialTheme.typography.bodyLarge) }, onClick = { open = false; go(Routes.editInvoice()) })
            DropdownMenuItem({ Text("Quote", style = MaterialTheme.typography.bodyLarge) }, onClick = { open = false; go(Routes.editInvoice(quote = true)) })
        }
    }
}

@Composable
private fun HarpyScope.UnpaidRow(summary: InvoiceSummary) {
    val due = summary.nextDue ?: return
    val number = summary.invoice.number
    val detail = when {
        due.isDeposit -> "Deposit for $number, then ${(summary.owingCents - due.cents).asMoney()} by ${summary.invoice.dueDate.asShortDate(today)}"
        summary.paidCents > 0 -> "Balance of $number"
        else -> number
    }
    ListRow(
        data.client(summary.invoice.clientId)?.name.orEmpty(), detail = detail,
        trailing = due.cents.asMoney(), trailingDetail = due.whenText(today), trailingDetailColor = summary.state.color(),
        string = summary.state.color(), onClick = { go(Routes.invoice(summary.invoice.id)) },
    )
}

/** What is open over the invoice screen. */
private enum class Asking { NOTHING, SENT, ACCEPT, VOID, DELETE }

/** One quote or invoice: lines, payments, share as PDF, turn a quote into an invoice. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HarpyScope.InvoiceScreen(id: Long) {
    val invoice = data.invoice(id) ?: return
    val summary = data.summarise(invoice, today)
    val isQuote = invoice.kind == DocumentKind.QUOTE
    val isDraft = invoice.status == DocumentStatus.DRAFT
    val made = if (isQuote) data.invoiceMadeFrom(invoice) else null
    val noun = if (isQuote) "quote" else "invoice"

    var asking by rememberSaveable { mutableStateOf(Asking.NOTHING) }
    // The payment being edited: null for none, 0 for a new one.
    var payment by rememberSaveable { mutableStateOf<Long?>(null) }
    var refunding by rememberSaveable { mutableStateOf(false) }

    fun setStatus(status: DocumentStatus) = write { invoices().update(invoice.copy(status = status)) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun sharePdf() {
        val paper = data.paperFor(invoice)
        val email = data.client(invoice.clientId)?.email.orEmpty()
        scope.launch {
            val file = withContext(Dispatchers.IO) { context.newShareFile(paper.fileName()).also { context.writePdf(paper, it) } }
            context.shareFile(file, "application/pdf", paper.subject(), email)
            // Android doesn't say whether it was really sent, so ask.
            if (isDraft) asking = Asking.SENT
        }
    }

    Screen(
        invoice.number, ::back,
        actions = {
            if (isDraft || invoice.status == DocumentStatus.SENT) {
                IconButton(onClick = { go(Routes.editInvoice(id)) }) { Icon(Icons.Outlined.Edit, "Edit $noun") }
            }
            MoreMenu(
                listOfNotNull(
                    if (isDraft) "Mark as sent" to { setStatus(DocumentStatus.SENT) } else null,
                    if (invoice.status == DocumentStatus.SENT && data.paymentsOf(id).isEmpty()) "Mark as not sent" to { setStatus(DocumentStatus.DRAFT) } else null,
                    if (invoice.status == DocumentStatus.DECLINED) "Reopen quote" to { setStatus(DocumentStatus.SENT) } else null,
                    "Make a copy" to {
                        val copy = data.repeatOf(invoice, today)
                        write(then = { new: Long -> go(Routes.invoice(new)) }) { invoices().save(copy.invoice, copy.lines) }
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
                isDraft -> SaveBar("Send as PDF") { sharePdf() }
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
            if (!isDraft) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { sharePdf() }, Modifier.heightIn(min = 48.dp)) { Text("Send PDF") }
                    if (summary.nextDue != null) {
                        OutlinedButton(
                            onClick = { context.shareText(data.reminderMessage(summary, today), "Payment reminder for ${invoice.number}") },
                            Modifier.heightIn(min = 48.dp),
                        ) { Text("Send a reminder") }
                    }
                    if (isQuote && invoice.status == DocumentStatus.SENT) {
                        OutlinedButton(onClick = { setStatus(DocumentStatus.DECLINED) }, Modifier.heightIn(min = 48.dp)) { Text("Declined") }
                    }
                }
            }

            made?.let { ListRow("Invoice ${it.number}", detail = "Made from this quote", onClick = { go(Routes.invoice(it.id)) }) }
            data.invoice(invoice.quoteId)?.let { ListRow("Quote ${it.number}", detail = "This invoice was made from it", onClick = { go(Routes.invoice(it.id)) }) }
            data.booking(invoice.bookingId)?.let {
                ListRow(
                    data.titleOf(it), detail = listOf(it.date.asShortDate(today), it.venue).filter(String::isNotBlank).joinToString(", "),
                    string = MaterialTheme.strings.of(it.type), onClick = { go(Routes.booking(it.id)) },
                )
            }

            SectionTitle("What it's for")
            Items(summary)

            if (!isQuote && (data.paymentsOf(id).isNotEmpty() || invoice.status == DocumentStatus.SENT)) {
                SectionTitle("Payments")
                if (data.paymentsOf(id).isEmpty()) Text("Nothing received yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                data.paymentsOf(id).forEach {
                    ListRow(
                        it.date.asShortDate(today), detail = if (it.amountCents < 0) "Refund, ${it.method.lowercase()}" else it.method,
                        trailing = it.amountCents.asMoney(), onClick = { refunding = it.amountCents < 0; payment = it.id },
                    )
                }
            }
            if (invoice.notes.isNotBlank()) Panel { LabelledText("Note to client", invoice.notes) }
        }
    }

    payment?.let { paymentId ->
        PaymentDialog(summary, data.paymentsOf(id).firstOrNull { it.id == paymentId }, refunding) { payment = null }
    }
    val close = { asking = Asking.NOTHING }
    when (asking) {
        Asking.NOTHING -> {}
        Asking.SENT -> ConfirmDialog(
            "Did you send it?",
            if (isQuote) "Harpy will track this quote until it's accepted or it ends." else "Harpy will track this invoice until it's paid.",
            "Yes, it's sent", { close(); setStatus(DocumentStatus.SENT) }, close, "Not yet",
        )
        Asking.ACCEPT -> ConfirmDialog(
            "Make an invoice from this quote?",
            "The quote will be marked as accepted" + (if (data.booking(invoice.bookingId) != null) " and its booking as confirmed" else "") +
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
            "Delete ${invoice.number}?", "This can't be undone.",
            "Delete", { close(); write(then = { _: Unit -> back() }) { invoices().delete(invoice) } }, close,
        )
    }
}

@Composable
private fun MoreMenu(actions: List<Pair<String, () -> Unit>>) {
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

/** Who it is for, where it is up to, and what happens next. */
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
    }
    data.client(invoice.clientId)?.let { client ->
        ListRow(client.name, detail = listOf(client.phone, client.email).filter(String::isNotBlank).joinToString("\n"), onClick = { go(Routes.client(client.id)) })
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
            if (invoice.status == DocumentStatus.SENT) FactRow("Still to pay", maxOf(0, summary.owingCents).asMoney(), strong = true)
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
private fun HarpyScope.PaymentDialog(summary: InvoiceSummary, original: Payment?, refund: Boolean, onClose: () -> Unit) {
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
    val help = if (!refund && summary.invoice.status == DocumentStatus.SENT && cents > owing) "That's ${(cents - maxOf(0, owing)).asMoney()} more than they owe" else ""
    val noun = if (refund) "refund" else "payment"

    FormDialog(
        if (original == null) "Record a $noun" else "Edit $noun",
        onSave = {
            tried = true
            if (error.isEmpty()) {
                val saved = Payment(original?.id ?: 0, summary.invoice.id, date, if (refund) -cents else cents, method)
                write { invoices().save(saved) }
                onClose()
            }
        },
        onClose = onClose,
        onDelete = if (original == null) null else ({ write { invoices().delete(original) }; onClose() }),
    ) {
        MoneyField("Amount", cents, { cents = it }, help = help, error = if (tried) error else "")
        DateField(if (refund) "Date refunded" else "Date received", date, { date = it })
        ChoiceChips(method, (METHODS + method).distinct(), { it }, { method = it })
    }
}
