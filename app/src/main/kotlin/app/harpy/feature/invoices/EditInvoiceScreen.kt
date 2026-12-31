package app.harpy.feature.invoices

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.DocumentStatus
import app.harpy.data.IncomeType
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.domain.drivenKmTenths
import app.harpy.domain.gstIn
import app.harpy.domain.timeBlock
import app.harpy.feature.clients.nameAndBusiness
import app.harpy.feature.paper.PaperScreen
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.DateField
import app.harpy.ui.FactRow
import app.harpy.ui.Field
import app.harpy.ui.FieldPair
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.KmField
import app.harpy.ui.LabelledText
import app.harpy.ui.MoneyField
import app.harpy.ui.Panel
import app.harpy.ui.QuickAction
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.TickRow
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft

/** [id] 0 is a new document, filled in from the booking when there is one. */
@Composable
fun HarpyScope.EditInvoiceScreen(id: Long, quote: Boolean, bookingId: Long?, clientId: Long?, toBill: Boolean = false) {
    val stored = data.invoice(id)
    if (id != 0L && stored == null) return

    val original by rememberDraft { if (stored == null) data.newInvoiceForm(quote, bookingId, clientId, today, toBill) else data.invoiceFormFor(stored) }
    var form by rememberDraft { original }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val problems = form.problems(data.numberProblem(form))
    val shown = if (tried) problems else FormProblems()
    val noun = if (form.isQuote) "quote" else "invoice"

    fun save() {
        tried = true
        if (problems.first != null || saving) return
        saving = true
        val finished = catchUp(original, form, stored?.let(data::invoiceFormFor))
        val invoice = finished.savedInvoice()
        val lines = finished.savedLines()
        val covers = finished.covers
        val kept = data.keptUnderNewNumber(invoice)
        write(then = { saved: Long -> if (id == 0L) replaceWith(Routes.invoice(saved)) else back() }, refused = { saving = false }) { saveInvoice(invoice, lines, covers, kept) }
    }

    val saveLabel = if (form.invoice.status == DocumentStatus.DRAFT) "Save draft" else "Save"
    var previewing by rememberSaveable { mutableStateOf(false) }
    // Keeps the place in the form while the preview covers it.
    val places = rememberSaveableStateHolder()
    if (previewing) {
        BackHandler { previewing = false }
        PaperScreen(
            "Preview", remember(data, form) { data.paperFor(form) }, saveLabel, { if (problems.first != null) previewing = false; save() },
            onBack = { previewing = false }, startAsPages = false, toFix = problems.first.orEmpty(),
        )
        return
    }
    places.SaveableStateProvider("form") {
        Screen(
            if (stored == null) "New $noun" else "Edit ${stored.number}",
            rememberDiscardGuard(form != original && !saving, ::back),
            bottomBar = { SaveBar(saveLabel, shown.first.orEmpty(), QuickAction("Preview", Icons.Outlined.Visibility) { previewing = true }) { save() } },
        ) { padding ->
            ScrollBody(padding) {
                if (form.invoice.status == DocumentStatus.SENT) {
                    Hint("You've already sent this $noun. If you change it, send your client the new PDF.")
                }
                ClientAndBooking(form, shown.client) { form = it.withDepositShare() }

                SectionTitle("What it's for")
                form.lines.forEach { line ->
                    key(line.key) {
                        LineEditor(line, shown.lines[line.key].orEmpty(), { form = form.editLine(line.key) { it }.withDepositShare() }) {
                            form = data.withoutLine(form, line).withDepositShare()
                        }
                    }
                }
                AddLineButtons(form) { form = it.withDepositShare() }
                Panel {
                    FactRow("Total", form.totalCents.asMoney(), strong = true)
                    if (form.invoice.includesGst) FactRow("Includes GST of", gstIn(form.totalCents).asMoney())
                }
                val credit = if (form.isQuote) 0 else data.creditsFor(form.invoice.clientId).filter { it.isOwed && it.from.id != form.invoice.id }.sumOf { it.cents }
                if (credit > 0) Hint("${data.client(form.invoice.clientId)?.name.orEmpty()} has ${credit.asMoney()} in credit. You can put it towards this once you've saved it.")
                if (data.settings.gstRegistered || form.invoice.includesGst) {
                    SwitchRow("Prices include GST", form.invoice.includesGst, { form = form.edit { copy(includesGst = it) } })
                }

                CallsAndTimes(form) { form = it }

                Dates(form, shown) { form = it }

                Field("Note to client", form.invoice.notes, { form = form.edit { copy(notes = it) } }, lines = 2, help = "Printed at the bottom")

                SectionTitle("For your tax records")
                ChoiceChips(form.invoice.incomeType, IncomeType.entries, { it.label }, { form = form.edit { copy(incomeType = it) } })
            }
        }
    }
}

/** Long enough for any system's numbers, and short enough for one line on paper. */
private const val MOST_NUMBER = 24

@Composable
internal fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ErrorText(text: String) {
    if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun HarpyScope.ClientAndBooking(form: InvoiceForm, error: String, onChange: (InvoiceForm) -> Unit) {
    val invoice = form.invoice
    // Newest client when "Add a new client" was tapped, so the one just added can be picked on return.
    var newestBefore by rememberSaveable { mutableLongStateOf(-1) }
    LaunchedEffect(data.clients) {
        val added = data.clients.maxOfOrNull { it.id } ?: return@LaunchedEffect
        if (newestBefore >= 0 && added > newestBefore) {
            newestBefore = -1
            onChange(form.edit { copy(clientId = added) })
        }
    }
    val addClient = {
        newestBefore = data.clients.maxOfOrNull { it.id } ?: 0
        go(Routes.editClient())
    }

    if (data.clients.isNotEmpty()) {
        ChoiceField(
            "Client", invoice.clientId, data.clients.map { it.id }, { data.client(it)?.nameAndBusiness.orEmpty() },
            { onChange(data.withClient(form, it)) },
            error = error,
        )
    } else {
        ErrorText(error)
    }
    TextButton(onClick = addClient, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Add a new client") }

    if (data.booking(invoice.bookingId) == null) SeveralBookings(form, onChange)
    if (form.covers.isNotEmpty()) return

    val bookings = data.bookingsToChoose(invoice.clientId, invoice.bookingId)
    if (bookings.isNotEmpty()) {
        ChoiceField(
            "Booking", data.booking(invoice.bookingId), listOf<Booking?>(null) + bookings,
            { if (it == null) "Not for a booking" else "${data.titleOf(it)}, ${it.date.asShortDate(today)}" },
            { onChange(data.withBooking(form, it)) },
        )
    }
    data.goesToAnother(listOfNotNull(data.booking(invoice.bookingId)), invoice.clientId, if (form.isQuote) "quote" else "invoice").let { if (it.isNotEmpty()) Hint(it) }
}

/** Which of the client's bookings the invoice or quote is for, or how many could go on it. Nothing for a client with a single event, as the choice of one booking below is enough. */
@Composable
private fun HarpyScope.SeveralBookings(form: InvoiceForm, onChange: (InvoiceForm) -> Unit) {
    val invoice = form.invoice
    var choosing by rememberSaveable { mutableStateOf(false) }
    val covered = form.covers.mapNotNull(data::booking)
    // Whoever they pay for as well as their own.
    val whose = (listOf(invoice.clientId) + covered.mapNotNull { if (form.isQuote) it.contactId else it.payerId } + data.paysFor(invoice.clientId)).distinct()
    val open = remember(data, whose, invoice.id) { whose.flatMap { if (form.isQuote) data.quotable(it, today) else data.billable(it, today, invoice.id) }.distinct().sortedBy { it.timeBlock().start } }
    val now = remember(data, whose) { if (form.isQuote) emptyList() else whose.flatMap { data.toBillNow(it, today) } }
    if (covered.isEmpty() && open.size < 2 && (form.isQuote || open.none { it.type == BookingType.LESSON })) return

    if (covered.isNotEmpty()) Panel {
        LabelledText("For ${bookingCount(covered)}", covered.map { it.date }.asDates())
        data.goesToAnother(covered, invoice.clientId, if (form.isQuote) "quote" else "invoice").let { if (it.isNotEmpty()) Hint(it) }
        Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { TextButton(onClick = { choosing = true }) { Text("Change") } }
    } else Panel {
        Text(if (form.isQuote) "${bookingCount(open)} coming up" else waitingToBill(now, open.filter { it.date >= today }, open), style = MaterialTheme.typography.titleSmall)
        Text("Choose which ones this is for, and Harpy fills in the dates.", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { choosing = true }, Modifier.align(Alignment.End)) { Text("Choose ${if (open.all { it.type == BookingType.LESSON }) "lessons" else "bookings"}") }
    }
    if (choosing) {
        BookingsDialog(
            (open + covered).distinct(), now, form.isQuote, ticked = covered.ifEmpty { if (form.isQuote) open.filter { it.status == BookingStatus.ENQUIRY }.ifEmpty { open } else now },
            onDone = { choosing = false; onChange(data.withBookings(form, it)) }, onClose = { choosing = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.BookingsDialog(bookings: List<Booking>, now: List<Booking>, forQuote: Boolean, ticked: List<Booking>, onDone: (List<Booking>) -> Unit, onClose: () -> Unit) {
    val first = remember { ticked.map { it.id } }
    var chosen by rememberSaveable { mutableStateOf(first) }
    val (ahead, been) = bookings.sortedBy { it.date }.partition { forQuote || it.date > today }
    // Older ones are only there in case an earlier invoice missed them.
    val (likely, older) = been.partition { it in now || it.id in first || it.date == today }
    FormDialog(
        "Which ${if (bookings.all { it.type == BookingType.LESSON }) "lessons" else "bookings"}?",
        onSave = { onDone(bookings.filter { it.id in chosen }) }, onClose = onClose, save = if (chosen.isNotEmpty()) "Use ${chosen.size}" else if (first.isEmpty()) "Use" else "Use none", canSave = chosen.isNotEmpty() || first.isNotEmpty(),
    ) {
        @Composable
        fun Group(title: String, group: List<Booking>) {
            if (group.isEmpty()) return
            val ids = group.map { it.id }
            if (title.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { chosen = if (chosen.containsAll(ids)) chosen - ids.toSet() else (chosen + ids).distinct() }) { Text(if (chosen.containsAll(ids)) "Untick all" else "Tick all") }
            }
            group.forEach { booking ->
                TickRow("${booking.date.asShortDate(today)}, ${booking.startMinute.asTime()}", data.lineName(booking), booking.id in chosen) { chosen = if (it) chosen + booking.id else chosen - booking.id }
            }
        }
        Group(if (ahead.isEmpty() && older.isEmpty()) "" else "Not invoiced yet", likely)
        // A year of weekly lessons is easier to tick a term at a time.
        val terms = ahead.byTerm()
        if (terms.size < 2) Group(if (forQuote) "Coming up" else "Still to come", ahead)
        else terms.forEach { term -> Group("${term.first().date.asShortDate(today)} to ${term.last().date.asShortDate(today)}", term) }
        Group(if (likely.isEmpty() && ahead.isEmpty()) "" else if (older.all { it.type == BookingType.LESSON }) "Before your last invoice for lessons" else "Others without an invoice", older)
    }
}

@Composable
private fun LineEditor(line: LineForm, error: String, onChange: (LineForm) -> Unit, onRemove: () -> Unit) = Panel {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Field(
            if (line.kind == LineKind.DISCOUNT) "Discount" else "Item", line.description, { onChange(line.copy(description = it)) },
            Modifier.weight(1f), lines = 2, error = error,
        )
        IconButton(onClick = onRemove, Modifier.padding(top = 8.dp)) { Icon(Icons.Outlined.Close, "Remove item") }
    }
    if (line.kind == LineKind.DISCOUNT) {
        MoneyField("Amount off", line.cents, { onChange(line.copy(cents = it)) })
    } else {
        FieldPair(
            { modifier -> IntField("Quantity", line.quantity, { onChange(line.copy(quantity = it)) }, modifier, range = 1..999) },
            { modifier -> MoneyField(if (line.quantity > 1) "Price each" else "Price", line.cents, { onChange(line.copy(cents = it)) }, modifier) },
        )
        if (line.quantity > 1) FactRow("${line.quantity} × ${line.cents.asMoney()}", line.totalCents.asMoney())
    }
}

@Composable
internal fun AddButton(label: String, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("+ $label") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.AddLineButtons(form: InvoiceForm, onChange: (InvoiceForm) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    var travel by rememberSaveable { mutableStateOf(false) }

    val also = remember(data, form) { data.alsoLastTime(form) }
    if (also.isNotEmpty()) Hint("Their last invoice for ${if (form.covers.all { data.booking(it)?.type == BookingType.LESSON }) "lessons" else "bookings"} also had ${also.map { it.description.firstLine() }.asSentence()}.")

    // An untouched first line is only a starting point, so choosing a package takes its place.
    fun add(line: LineForm) = onChange(form.copy(lines = form.lines.filterNot { it.kind == LineKind.ITEM && it.isBlank }).add(line))

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        also.forEach { line -> AddButton(line.description.firstLine()) { onChange(form.add(line)) } }
        Box {
            AddButton("From price list") { choosing = true }
            DropdownMenu(choosing, onDismissRequest = { choosing = false }, Modifier.heightIn(max = 420.dp)) {
                data.packages.forEach { item ->
                    DropdownMenuItem(
                        text = { Text(item.name, style = MaterialTheme.typography.bodyLarge) }, trailingIcon = { Text(item.priceCents.asMoney()) },
                        onClick = { onChange(form.add(item)); choosing = false },
                    )
                }
                if (data.packages.isNotEmpty()) HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(if (data.packages.isEmpty()) "Set up your price list" else "Change your price list", color = MaterialTheme.colorScheme.primary) },
                    onClick = { choosing = false; go(Routes.PACKAGES) },
                )
            }
        }
        AddButton("Item") { onChange(form.add(LineForm(0))) }
        AddButton("Travel") { travel = true }
        if (form.lines.none { it.kind == LineKind.DISCOUNT }) AddButton("Discount") { onChange(form.add(LineForm(0, LineKind.DISCOUNT, "Discount"))) }
    }

    if (travel) TravelDialog(form, { add(it) }) { travel = false }
}

@Composable
private fun HarpyScope.TravelDialog(form: InvoiceForm, onAdd: (LineForm) -> Unit, onClose: () -> Unit) {
    var tenths by rememberSaveable { mutableLongStateOf((form.covers + form.invoice.bookingId).distinct().mapNotNull(data::booking).drivenKmTenths()) }
    var rate by rememberSaveable { mutableLongStateOf(data.settings.travelFeeCentsPerKm) }
    val fee = travelCents(tenths, rate)
    FormDialog("Add travel", onSave = { onAdd(travelLine(tenths, rate)); onClose() }, onClose = onClose, save = "Add", canSave = fee > 0) {
        KmField("Distance, there and back", tenths, { tenths = it })
        MoneyField("Fee per km", rate, { rate = it }, help = if (data.settings.travelFeeCentsPerKm == 0L) "Set your usual fee in Settings" else "")
        FactRow("Travel fee", fee.asMoney(), strong = true)
    }
}

@Composable
private fun HarpyScope.Dates(form: InvoiceForm, shown: FormProblems, onChange: (InvoiceForm) -> Unit) {
    val invoice = form.invoice
    SectionTitle(if (form.isQuote) "Dates and deposit" else "Getting paid")
    DateField(if (form.isQuote) "Quote date" else "Invoice date", invoice.issueDate, { onChange(data.withIssueDate(form, it)) })
    // Harpy numbers a new one itself, so this is only for one that was sent some other way first.
    if (invoice.issueDate < today || invoice.number != data.invoice(invoice.id)?.number.orEmpty()) {
        Field(
            if (form.isQuote) "Quote number" else "Invoice number", invoice.number, { onChange(form.edit { copy(number = it.take(MOST_NUMBER)) }) }, capitals = KeyboardCapitalization.Characters,
            help = if (invoice.id == 0L) "If you sent it before you had Harpy, type the number it had. Leave this empty for the next one." else "", error = shown.number,
        )
    }
    SwitchRow(
        "Ask for a deposit", form.asksDeposit, { onChange(data.withDeposit(form, it)) },
        help = if (form.isQuote) "To hold the date once they accept" else "Paid before the balance",
    )
    if (form.asksDeposit) {
        key(form.depositsFilled) {
            MoneyField("Deposit", invoice.depositCents, { onChange(form.copy(depositPercent = 0).edit { copy(depositCents = it) }) }, error = shown.deposit)
        }
        if (form.totalCents > 0) ChoiceChips(form.depositPercent, DEPOSIT_PERCENTS, { "$it%" }, { onChange(form.withDepositShare(it)) })
        if (!form.isQuote) {
            DateField("Deposit due", invoice.depositDueDate ?: invoice.issueDate, { onChange(form.edit { copy(depositDueDate = it) }) })
            ErrorText(shown.depositDate)
        }
    }
    val dueLabel = when { form.isQuote -> "Quote ends"; form.asksDeposit -> "Balance due"; else -> "Payment due" }
    DateField(dueLabel, invoice.dueDate, { onChange(form.edit { copy(dueDate = it) }) })
    ErrorText(shown.dueDate)
}
