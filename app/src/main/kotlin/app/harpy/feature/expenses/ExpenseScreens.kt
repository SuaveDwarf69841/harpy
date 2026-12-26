package app.harpy.feature.expenses

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.harpy.data.Equipment
import app.harpy.data.EquipmentKind
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.categoryName
import app.harpy.data.ownWords
import app.harpy.data.pastEquipmentKinds
import app.harpy.data.pastExpenseCategories
import app.harpy.domain.FinancialYear
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.businessCents
import app.harpy.domain.deductibleCents
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.OtherField
import app.harpy.ui.Panel
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.catchUp
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings
import kotlinx.coroutines.launch

@Composable
fun HarpyScope.ExpensesScreen(first: FinancialYear? = null) {
    var endYear by rememberSaveable { mutableIntStateOf((first ?: FinancialYear.of(today)).endYear) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var missingOnly by rememberSaveable { mutableStateOf(false) }

    val year = FinancialYear(endYear)
    val inYear = data.expenses.filter { it.date in year }
    val gear = data.equipment.filter { it.boughtDate != null && it.boughtDate in year }
    val missing = inYear.count { it.receiptFile == null }
    val shown = inYear.filter { (category == null || it.categoryName.equals(category, ignoreCase = true)) && (!missingOnly || it.receiptFile == null) }

    Screen(
        "Expenses", ::back,
        floatingAction = { AddButton("Add expense") { go(Routes.editExpense()) } },
    ) { padding ->
        LazyColumn(contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                YearField(year, yearsWith(data.expenses.map { it.date } + data.equipment.mapNotNull { it.boughtDate }, today)) {
                    endYear = it.endYear; category = null; missingOnly = false
                }
            }
            item {
                QuickActions(
                    listOf(QuickAction("Trip log", Icons.Outlined.DirectionsCar) { go(Routes.inYear(Routes.TRIPS, endYear)) }, QuickAction("Equipment", Icons.Outlined.Inventory2) { go(Routes.EQUIPMENT) }),
                )
            }
            if (inYear.isNotEmpty() || gear.isNotEmpty()) item { YearTotals(inYear, gear) }
            val bills = if (today in year) data.billsDue(today) else emptyList()
            if (bills.isNotEmpty()) {
                item { SectionTitle("Due again") }
                items(bills, key = { "bill ${it.last.id}" }) { BillRow(it) }
            }
            if (inYear.isEmpty()) {
                item { EmptyState("No expenses in ${year.label}", "Add strings, repairs, insurance and anything else you buy for the business, with a photo of each receipt.") }
                return@LazyColumn
            }
            val categories = (inYear.sortedBy { it.category }.map { it.categoryName } + listOfNotNull(category)).distinctBy { it.lowercase() }
            if (categories.size > 1 || missing > 0 || missingOnly) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (missing > 0 || missingOnly) FilterChip(missingOnly, { missingOnly = !missingOnly }, { Text("No receipt ($missing)") })
                        categories.forEach { option -> FilterChip(option.equals(category, ignoreCase = true), { category = option.takeUnless { it.equals(category, ignoreCase = true) } }, { Text(option) }) }
                    }
                }
            }
            if (shown.isEmpty()) item { EmptyState("Nothing to show", "No expense matches both of the filters you chose.") }
            // The table is already sorted, newest first, and grouping keeps that order.
            shown.groupBy { it.date.monthLabel() }.forEach { (month, expenses) ->
                item(key = month) {
                    SectionTitle(month) { Text(expenses.sumOf { it.amountCents }.asMoney(), style = MaterialTheme.typography.titleSmall) }
                }
                items(expenses, key = { it.id }) { ExpenseRow(it) }
            }
        }
    }
}

@Composable
private fun YearTotals(expenses: List<Expense>, gear: List<Equipment>) = Panel {
    val gst = expenses.sumOf { it.gstCents } + gear.sumOf { it.gstCents }
    FactRow("Business expenses", expenses.sumOf { it.deductibleCents }.asMoney(), strong = true)
    if (gear.isNotEmpty()) FactRow("Equipment bought", gear.sumOf { it.businessCents - it.gstCents }.asMoney())
    if (gst > 0) FactRow("GST to claim back", gst.asMoney())
    if (expenses.any { it.businessPercent < 100 } || gear.any { it.businessPercent < 100 }) SmallNote("Counts only the business share of each one.")
}

/** "Strings Direct, $184.50". */
private val Expense.title: String get() = "${supplier.ifBlank { categoryName }}, ${amountCents.asMoney()}"

@Composable
internal fun HarpyScope.ExpenseRow(expense: Expense) = ListRow(
    expense.supplier.ifBlank { expense.categoryName },
    detail = listOfNotNull(
        expense.date.asShortDate(today),
        expense.categoryName.takeIf { expense.supplier.isNotBlank() },
        "${expense.businessPercent}% business".takeIf { expense.businessPercent < 100 },
    ).joinToString(", "),
    trailing = expense.amountCents.asMoney(),
    trailingDetail = if (expense.receiptFile == null) "No receipt" else "",
    trailingDetailColor = MaterialTheme.strings.warning,
    onClick = { go(Routes.editExpense(expense.id)) },
)

/** Opens a copy of the last one, which only needs its price checked. */
@Composable
private fun HarpyScope.BillRow(bill: RegularBill) = ListRow(
    bill.last.supplier,
    detail = "${bill.howOften.label}, last on ${bill.last.date.asShortDate(today)}",
    trailing = "Add", trailingDetail = bill.last.amountCents.asMoney(),
    onClick = { go(Routes.editExpense(likeId = bill.last.id, date = bill.due)) },
)

/**
 * Includes the receipt photo and business-use percentage. The other values start off a new expense:
 * [cents] is an amount from a bank statement, [likeId] is an earlier one to copy, and [shared] is the address of a photo or PDF that another app
 * sent here. With a [fix], saving goes on to the next expense that needs it.
 */
@Composable
fun HarpyScope.EditExpenseScreen(
    id: Long, category: ExpenseCategory? = null, supplier: String? = null, date: Long? = null, likeId: Long? = null, shared: String? = null,
    cents: Long? = null, fix: PurchaseGap? = null,
) {
    val stored = data.expenses.firstOrNull { it.id == id }
    if (id != 0L && stored == null) return

    val scope = rememberCoroutineScope()
    val registered = data.settings.gstRegistered
    val like = data.expenses.firstOrNull { it.id == likeId }
    val original by rememberDraft {
        stored ?: like?.copy(id = 0, date = date ?: today, gstCents = if (registered) like.gstCents else 0, receiptFile = null, notes = "") ?: Expense(date = date ?: today, category = category ?: ExpenseCategory.STRINGS, supplier = supplier.orEmpty(), amountCents = cents ?: 0, supplierAbn = data.abnOf(supplier.orEmpty()), businessPercent = data.usualShare(supplier), otherCategory = data.otherCategoryOf(supplier))
    }
    var draft by rememberDraft { original }
    val originalGst = remember { if (id == 0L && like == null && registered) GstDraft(GstOnReceipt.ALL) else GstDraft.from(original.amountCents, original.businessPercent, original.gstCents) }
    var gst by rememberDraft { originalGst }
    // Only for a purchase that belongs in the equipment register.
    var gear by rememberDraft { Equipment(kind = EquipmentKind.OTHER) }
    var filledIn by rememberSaveable { mutableIntStateOf(0) }

    fun fill(rows: List<ReceiptRow>): ReceiptFacts {
        val read = readReceipt(rows, today, data.suppliers().map { it.supplier })
        val past = data.suppliers().firstOrNull { it.supplier.equals(read.supplier, ignoreCase = true) }
        val new = read.copy(category = past?.category ?: read.category).toFill(
            draft.amountCents.takeIf { it != original.amountCents }, supplierTouched = draft.supplier.isNotBlank(), dayTouched = draft.date != original.date,
            gstTouched = !registered || gst != originalGst, categoryTouched = category != null || like != null || draft.category != original.category,
        )
        // "Strings" is only where a blank form starts, and is a poor guess for a receipt that never mentions them.
        val start = if (new.names.isEmpty() || category != null || like != null || draft.category != original.category) draft.category else ExpenseCategory.OTHER
        draft = draft.copy(
            amountCents = new.amountCents ?: draft.amountCents, date = new.day ?: draft.date, supplier = new.supplier ?: draft.supplier, category = new.category ?: start,
            otherCategory = draft.otherCategory.ifBlank { data.otherCategoryOf(past?.supplier) },
            businessPercent = past?.businessPercent?.takeIf { new.supplier != null && draft.businessPercent == original.businessPercent } ?: draft.businessPercent,
        )
        new.gstCents?.let { gst = GstDraft.printed(draft.amountCents, it) }
        val abn = if (registered && draft.supplierAbn.isBlank()) abnOn(rows, data.settings.abn) ?: data.abnOf(draft.supplier).ifEmpty { null } else null
        if (abn != null) draft = draft.copy(supplierAbn = abn)
        filledIn++
        return new.copy(abn = abn)
    }
    val receipt = rememberReceiptEditor(original.receiptFile, { draft.receiptFile }, { draft = draft.copy(receiptFile = it) }, if (id == 0L) ::fill else null)
    var waiting by rememberSaveable { mutableStateOf(shared) }
    LaunchedEffect(Unit) {
        waiting?.let { receipt.add(it.toUri()) }
        waiting = null
    }

    var checked by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val isGear = draft.category == ExpenseCategory.EQUIPMENT
    val amountError = if (checked && draft.amountCents == 0L) "Enter what you paid" else ""
    val shareError = if (checked && draft.businessPercent == 0) "Enter a number from 1 to 100" else ""
    val nameError = if (checked && gear.name.isBlank()) "Say what you bought" else ""

    val gapsAfter = if (fix == null || stored == null) emptyList() else data.gapsAfter(GapItem(stored.date, false, id), fix)
    fun leave() = when {
        gapsAfter.isNotEmpty() -> replaceWith(gapsAfter.first().route(fix!!))
        // Someone who came from another app is shown where their receipt went.
        shared != null -> replaceWith(if (isGear) Routes.EQUIPMENT else Routes.EXPENSES)
        else -> back()
    }

    fun save() {
        checked = true
        if (saving || draft.amountCents == 0L || draft.businessPercent == 0 || gst.tooMuch(draft.amountCents) || (isGear && gear.name.isBlank())) return
        saving = true
        scope.launch {
            if (!receipt.settled()) {
                saving = false
                return@launch
            }
            val now = catchUp(original, draft, stored)
            val edited = now.copy(
                supplier = now.supplier.trim(), notes = now.notes.trim(), supplierAbn = now.supplierAbn.trim(),
                gstCents = catchUp(originalGst, gst, stored?.let { GstDraft.from(it.amountCents, it.businessPercent, it.gstCents) }).claimable(now.amountCents, now.businessPercent),
                otherCategory = ownWords(now.category == ExpenseCategory.OTHER, now.otherCategory),
            )
            dropFile(
                "Receipt photo, ${original.title}", receipt.leftBehind(edited.receiptFile),
                then = ::leave, refused = { saving = false },
            ) {
                if (isGear) expenses().moveToEquipment(edited, gear.kind, gear.name.trim(), ownWords(gear.kind == EquipmentKind.OTHER, gear.otherKind)) else expenses().save(edited)
            }
        }
    }

    Screen(
        if (id == 0L) "New expense" else "Edit expense",
        rememberDiscardGuard(draft != original || gst != originalGst) { receipt.discard(); back() },
        actions = { if (id != 0L) IconButton(onClick = { asking = true }) { Icon(Icons.Outlined.Delete, "Delete expense") } },
        bottomBar = { SaveBar(if (isGear) "Save to equipment" else if (gapsAfter.isNotEmpty()) "Save and next" else "Save expense") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            if (fix != null) FixingNote(fix, gapsAfter.size)
            ReceiptPhotoField(draft.receiptFile, receipt)
            key(filledIn) {
                MoneyField("Amount paid", draft.amountCents, { draft = draft.copy(amountCents = it) }, error = amountError, help = if (registered) "Including GST" else "")
            }
            Field("Bought from", draft.supplier, { draft = draft.copy(supplier = it) }, capitals = KeyboardCapitalization.Words)
            if (id == 0L && like == null) {
                Suggestions(data.pastSuppliers(draft.supplier), { it.supplier }) { past ->
                    draft = draft.copy(supplier = past.supplier, category = past.category, otherCategory = past.otherCategory, businessPercent = past.businessPercent, supplierAbn = data.abnOf(past.supplier).ifEmpty { draft.supplierAbn })
                    filledIn++
                }
            }
            DateField("Date", draft.date, { draft = draft.copy(date = it) })
            if (draft.date > today) SmallNote("This date hasn't happened yet.")
            ChoiceField("Category", draft.category, ExpenseCategory.entries, { it.label }, { draft = draft.copy(category = it) })
            if (draft.category == ExpenseCategory.OTHER) OtherField("What kind of expense", draft.otherCategory, { draft = draft.copy(otherCategory = it) }, data.pastExpenseCategories(), example = "harp transport")
            if (draft.category.hint.isNotBlank()) SmallNote(draft.category.hint)
            if (isGear) {
                Field("What you bought", gear.name, { gear = gear.copy(name = it) }, error = nameError)
                ChoiceField("Type", gear.kind, EquipmentKind.entries, { it.label }, { gear = gear.copy(kind = it) })
                if (gear.kind == EquipmentKind.OTHER) OtherField("What kind of equipment", gear.otherKind, { gear = gear.copy(otherKind = it) }, data.pastEquipmentKinds(), example = "a tuner")
            }
            key(filledIn) {
                BusinessShareField(draft.amountCents, draft.businessPercent, shareError) { draft = draft.copy(businessPercent = it) }
            }
            // An expense entered while registered keeps its GST after registration ends.
            if (registered || original.gstCents > 0) key(filledIn) { GstSection(gst, draft.amountCents, draft.businessPercent) { gst = it } }
            if (registered || original.supplierAbn.isNotBlank()) SupplierAbnField(draft.supplierAbn, draft.amountCents, gst.on != GstOnReceipt.NONE) { draft = draft.copy(supplierAbn = it) }
            Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 2)
        }
    }

    if (asking) {
        ConfirmDialog(
            "Delete this expense?", "Its receipt photo goes too. The ATO asks you to keep records for 5 years, so only delete a mistake. $DELETED_NOTE",
            confirm = "Delete", onDismiss = { asking = false },
            onConfirm = {
                asking = false
                receipt.discard()
                delete("Expense, ${original.title}", listOfNotNull(receipt.leftBehind(null)), then = ::back) { expenses().delete(original) }
            },
        )
    }
}

@Composable
internal fun YearField(year: FinancialYear, years: List<FinancialYear>, onChange: (FinancialYear) -> Unit) =
    ChoiceField("Financial year", year, (years + year).distinct().sortedByDescending { it.endYear }, { it.label }, onChange)

/** The label is on the icon as well, because this button hides its text from screen readers. */
@Composable
internal fun AddButton(label: String, onClick: () -> Unit) =
    ExtendedFloatingActionButton(text = { Text(label) }, icon = { Icon(Icons.Outlined.Add, label) }, onClick = onClick)
