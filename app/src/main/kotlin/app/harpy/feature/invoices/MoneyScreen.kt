package app.harpy.feature.invoices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.HistoryEdu
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.harpy.data.BookingType
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.domain.FinancialYear
import app.harpy.domain.InvoiceState
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.summarise
import app.harpy.domain.toDate
import app.harpy.domain.unpaidInvoices
import app.harpy.ui.ChoiceChips
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.Figure
import app.harpy.ui.HarpyScope
import app.harpy.ui.LimitTextSize
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.SectionTitle
import app.harpy.ui.fieldColors
import app.harpy.ui.listPadding
import app.harpy.ui.strings
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Show(val label: String) { ALL("All"), INVOICES("Invoices"), QUOTES("Quotes"), DRAFTS("Drafts") }

/** From this many documents on, there is a search box and a heading for each month. */
private const val MANY = 9

private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

@Composable
internal fun InvoiceState.color(): Color = when (this) {
    InvoiceState.OVERDUE -> MaterialTheme.colorScheme.error
    InvoiceState.UNPAID, InvoiceState.PART_PAID, InvoiceState.EXPIRED -> MaterialTheme.strings.warning
    InvoiceState.PAID, InvoiceState.ACCEPTED -> MaterialTheme.strings.good
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** What is owed and what came in, then all quotes and invoices. Links to the rest of the money side. */
@Composable
fun HarpyScope.MoneyScreen() {
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    var search by rememberSaveable { mutableStateOf("") }
    val summaries = remember(data, today) { data.invoices.map { data.summarise(it, today) } }
    val unpaid = remember(data, today) { data.unpaidInvoices(today) }
    val toBill = remember(data, today) { data.lessonsToBill(today) }
    val nobodys = remember(data, today) { data.lessonsWithoutClient(today).size }
    val many = summaries.size >= MANY
    val listed = summaries.filter {
        when (show) {
            Show.ALL -> true
            Show.INVOICES -> it.invoice.kind == DocumentKind.INVOICE
            Show.QUOTES -> it.invoice.kind == DocumentKind.QUOTE
            Show.DRAFTS -> it.invoice.status == DocumentStatus.DRAFT
        }
    }.filter { !many || data.matches(it, search) }

    val list = rememberLazyListState()
    // Bring the search box to the top, so what it finds isn't under the keyboard.
    var searching by remember { mutableStateOf(false) }
    if (searching) {
        LaunchedEffect(Unit) {
            // The cards at the top, who owes money with its title, what came in, and the title above the search box.
            list.animateScrollToItem(2 + (if (unpaid.isEmpty()) 0 else unpaid.size + 1) + (if (data.payments.isEmpty()) 0 else 1) + 1)
        }
    }

    Screen("Money", floatingAction = { if (!searching) NewButton() }) { padding ->
        LazyColumn(Modifier.fillMaxSize().imePadding(), list, contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                    Owed(unpaid)
                    if (toBill.isNotEmpty() || nobodys > 0) {
                        val names = toBill.map { it.client.name } + if (nobodys > 0) listOf("$nobodys with no client") else emptyList()
                        ListRow(
                            "${lessonCount(toBill.sumOf { it.lessons.size } + nobodys)} to invoice", detail = if (names.size <= 3) names.asSentence() else "${names.take(2).joinToString()} and ${names.size - 2} more",
                            string = MaterialTheme.strings.of(BookingType.LESSON), onClick = { go(Routes.LESSONS_TO_BILL) },
                        )
                    }
                }
            }
            item {
                QuickActions(
                    listOf(
                        QuickAction("Expenses", Icons.AutoMirrored.Outlined.ReceiptLong) { go(Routes.EXPENSES) },
                        QuickAction("Trips", Icons.Outlined.DirectionsCar) { go(Routes.TRIPS) },
                        QuickAction("Prices", Icons.Outlined.Sell) { go(Routes.PACKAGES) },
                        QuickAction("Contracts", Icons.Outlined.HistoryEdu) { go(Routes.CONTRACTS) },
                    ),
                )
            }
            if (data.invoices.isEmpty()) {
                item {
                    EmptyState("No quotes or invoices yet", "Make a quote for a new client, or go straight to an invoice.", "New invoice") { go(Routes.editInvoice()) }
                }
                return@LazyColumn
            }
            if (unpaid.isNotEmpty()) item { SectionTitle("Who owes you") }
            items(unpaid, key = { "due${it.invoice.id}" }) { UnpaidRow(it) }
            if (data.payments.isNotEmpty()) item { Received() }

            item { SectionTitle("Quotes and invoices") }
            if (many) item { SearchBox(search, { search = it }) { searching = it } }
            item { ChoiceChips(show, Show.entries, { it.label }, { show = it }) }
            if (listed.isEmpty()) {
                item { Text(if (search.isBlank()) "None to show." else "Nothing matches “${search.trim()}”.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            listed.groupBy { if (many) YearMonth.from(it.invoice.issueDate.toDate()) else null }.forEach { (month, documents) ->
                if (month != null) {
                    item(key = "month$month") {
                        Text(month.format(MONTH_YEAR), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(documents, key = { it.invoice.id }) { DocumentRow(it) }
            }
        }
    }
}

@Composable
private fun HarpyScope.Owed(unpaid: List<InvoiceSummary>) = Panel {
    val overdue = unpaid.filter { it.state == InvoiceState.OVERDUE }
    Figure("Owed to you", unpaid.sumOf { it.owingCents }.asMoney())
    when {
        overdue.isNotEmpty() -> Text("${overdue.sumOf { it.nextDue!!.cents }.asMoney()} is overdue", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
        unpaid.isNotEmpty() -> Text("Nothing is overdue", color = MaterialTheme.colorScheme.onSurfaceVariant)
        data.invoices.any { it.kind == DocumentKind.INVOICE && it.status == DocumentStatus.SENT } -> Text("Everyone has paid", color = MaterialTheme.strings.good)
    }
}

/** This financial year's payments by month. Touch a month to see its amount. */
@Composable
private fun HarpyScope.Received() = Panel(Modifier.padding(top = 8.dp)) {
    val year = FinancialYear.of(today)
    val months = remember(data.payments, data.otherIncome, year) { data.receivedByMonth(year) }
    var picked by rememberSaveable(year) { mutableIntStateOf(months.indexOfFirst { it.month == YearMonth.from(today.toDate()) }.coerceAtLeast(0)) }
    val most = months.maxOf { it.cents }.coerceAtLeast(1)

    Figure("Received in ${year.label}", months.sumOf { it.cents }.asMoney())
    Box(Modifier.padding(top = 8.dp)) { FactRow(months[picked].month.format(MONTH_YEAR), months[picked].cents.asMoney()) }
    Row(Modifier.fillMaxWidth()) {
        months.forEachIndexed { i, month ->
            val color = MaterialTheme.colorScheme.primary.copy(alpha = if (i == picked) 1f else 0.6f)
            Column(
                Modifier.weight(1f).selectable(i == picked, role = Role.RadioButton) { picked = i }
                    .semantics { contentDescription = "${month.month.format(MONTH_YEAR)}, ${month.cents.asMoney()}" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().height(88.dp), contentAlignment = Alignment.BottomCenter) {
                    val share = month.cents.coerceAtLeast(0) / most.toFloat()
                    if (share > 0) {
                        Box(
                            Modifier.widthIn(max = 24.dp).fillMaxWidth(0.72f).fillMaxHeight(share).heightIn(min = 3.dp)
                                .background(color, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline))
                LimitTextSize(1.2f) {
                    Text(
                        month.month.month.name.take(1), Modifier.padding(vertical = 4.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall,
                        color = if (i == picked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchBox(text: String, onChange: (String) -> Unit, onFocus: (Boolean) -> Unit) = TextField(
    text, onChange, Modifier.fillMaxWidth().onFocusChanged { onFocus(it.isFocused) },
    placeholder = { Text("Search names, numbers, amounts") }, singleLine = true, colors = fieldColors(),
    leadingIcon = { Icon(Icons.Filled.Search, null) },
    trailingIcon = if (text.isEmpty()) null else ({ IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, "Clear search") } }),
)

@Composable
private fun HarpyScope.NewButton() {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        ExtendedFloatingActionButton(text = { Text("New") }, icon = { Icon(Icons.Filled.Add, "New") }, onClick = { open = true })
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem({ Text("Invoice", style = MaterialTheme.typography.bodyLarge) }, onClick = { open = false; go(Routes.editInvoice()) })
            DropdownMenuItem({ Text("Quote", style = MaterialTheme.typography.bodyLarge) }, onClick = { open = false; go(Routes.editInvoice(quote = true)) })
            DropdownMenuItem({ Text("Contract", style = MaterialTheme.typography.bodyLarge) }, onClick = { open = false; go(Routes.editContract()) })
        }
    }
}

@Composable
internal fun HarpyScope.DocumentRow(summary: InvoiceSummary) {
    val invoice = summary.invoice
    ListRow(
        data.client(invoice.clientId)?.name.orEmpty(), detail = "${invoice.number}, ${invoice.issueDate.asShortDate(today)}",
        trailing = summary.totalCents.asMoney(), trailingDetail = summary.state.label, trailingDetailColor = summary.state.color(),
        onClick = { go(Routes.invoice(invoice.id)) },
    )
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
