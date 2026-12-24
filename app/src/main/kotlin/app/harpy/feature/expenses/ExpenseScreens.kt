package app.harpy.feature.expenses

import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.domain.FinancialYear
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.businessCents
import app.harpy.domain.deductibleCents
import app.harpy.domain.gstIn
import app.harpy.platform.Receipts
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun HarpyScope.ExpensesScreen() {
    var endYear by rememberSaveable { mutableIntStateOf(FinancialYear.of(today).endYear) }
    var category by rememberSaveable { mutableStateOf<ExpenseCategory?>(null) }
    var missingOnly by rememberSaveable { mutableStateOf(false) }

    val year = FinancialYear(endYear)
    val inYear = data.expenses.filter { it.date in year }
    val missing = inYear.count { it.receiptFile == null }
    val shown = inYear.filter { (category == null || it.category == category) && (!missingOnly || it.receiptFile == null) }

    Screen(
        "Expenses", ::back,
        actions = { IconButton(onClick = { go(Routes.TRIPS) }) { Icon(Icons.Outlined.DirectionsCar, "Trip log") } },
        floatingAction = { AddButton("Add expense") { go(Routes.editExpense()) } },
    ) { padding ->
        LazyColumn(contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                YearField(year, yearsWith(data.expenses.map { it.date }, today)) { endYear = it.endYear; category = null; missingOnly = false }
            }
            if (inYear.isEmpty()) {
                item { EmptyState("No expenses in ${year.label}", "Add strings, repairs, insurance and anything else you buy for the business, with a photo of each receipt.") }
                return@LazyColumn
            }
            item { YearTotals(inYear) }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (missing > 0 || missingOnly) FilterChip(missingOnly, { missingOnly = !missingOnly }, { Text("No receipt ($missing)") })
                    ExpenseCategory.entries.filter { option -> option == category || inYear.any { it.category == option } }.forEach { option ->
                        FilterChip(category == option, { category = option.takeIf { it != category } }, { Text(option.label) })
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
private fun YearTotals(expenses: List<Expense>) = Panel {
    val (equipment, running) = expenses.partition { it.category == ExpenseCategory.EQUIPMENT }
    val gst = expenses.sumOf { it.gstCents }
    FactRow("Business expenses", running.sumOf { it.deductibleCents }.asMoney(), strong = true)
    if (equipment.isNotEmpty()) FactRow("Harps and equipment", equipment.sumOf { it.deductibleCents }.asMoney())
    if (gst > 0) FactRow("GST to claim back", gst.asMoney())
    if (expenses.any { it.businessPercent < 100 }) SmallNote("Counts only the business share of each expense.")
}

@Composable
private fun HarpyScope.ExpenseRow(expense: Expense) = ListRow(
    expense.supplier.ifBlank { expense.category.label },
    detail = listOfNotNull(
        expense.date.asShortDate(today),
        expense.category.label.takeIf { expense.supplier.isNotBlank() },
        "${expense.businessPercent}% business".takeIf { expense.businessPercent < 100 },
    ).joinToString(", "),
    trailing = expense.amountCents.asMoney(),
    trailingDetail = if (expense.receiptFile == null) "No receipt" else "",
    trailingDetailColor = MaterialTheme.strings.warning,
    onClick = { go(Routes.editExpense(expense.id)) },
)

/** Includes the receipt photo and business-use percentage. The other values start off a new expense. */
@Composable
fun HarpyScope.EditExpenseScreen(id: Long, category: ExpenseCategory? = null, supplier: String? = null, date: Long? = null) {
    val stored = data.expenses.firstOrNull { it.id == id }
    if (id != 0L && stored == null) return

    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val registered = data.settings.gstRegistered
    val original by rememberDraft { stored ?: Expense(date = date ?: today, category = category ?: ExpenseCategory.STRINGS, supplier = supplier.orEmpty()) }
    var draft by rememberDraft { original }
    val originalGst = if (id == 0L && registered) GstOnReceipt.ALL else original.gstOnReceipt()
    var gst by rememberSaveable { mutableStateOf(originalGst) }
    var receiptGst by rememberSaveable { mutableLongStateOf(original.receiptGstCents()) }

    var checked by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var filledIn by rememberSaveable { mutableIntStateOf(0) }
    var photoError by rememberSaveable { mutableStateOf("") }
    var photoJob by remember { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }

    val amountError = if (checked && draft.amountCents == 0L) "Enter what you paid" else ""
    val shareError = if (checked && draft.businessPercent == 0) "Enter a number from 1 to 100" else ""
    val gstError = if (gst == GstOnReceipt.SOME && receiptGst > gstIn(draft.amountCents)) "GST can't be more than ${gstIn(draft.amountCents).asMoney()} on this price" else ""

    /** Removes a photo added on this screen. The one that was already saved stays until the change is saved. */
    fun dropNewPhoto() {
        val name = draft.receiptFile ?: return
        // Uses write only because it outlives the screen.
        if (name != original.receiptFile) write { Receipts.delete(context, name) }
    }

    fun addPhoto(picture: Uri, cameraFile: String?) {
        photoError = ""
        photoJob = scope.launch {
            val name = Receipts.import(context, picture)
            if (name == null) photoError = "That photo couldn't be read. Try another one." else {
                dropNewPhoto()
                draft = draft.copy(receiptFile = name)
            }
            cameraFile?.let { Receipts.delete(context, it) }
            photoJob = null
        }
    }

    fun save() {
        checked = true
        if (saving || draft.amountCents == 0L || draft.businessPercent == 0 || gstError.isNotEmpty()) return
        saving = true
        scope.launch {
            photoJob?.join()
            if (photoError.isNotEmpty()) {
                // Don't save without the receipt until the person has seen that it failed.
                saving = false
                return@launch
            }
            val edited = draft.copy(supplier = draft.supplier.trim(), notes = draft.notes.trim()).withGst(gst, receiptGst)
            write(then = { _: Long -> back() }) {
                expenses().save(edited).also { original.receiptFile?.takeIf { it != edited.receiptFile }?.let { Receipts.delete(context, it) } }
            }
        }
    }

    val dirty = draft != original || gst != originalGst || receiptGst != original.receiptGstCents()
    Screen(
        if (id == 0L) "New expense" else "Edit expense",
        rememberDiscardGuard(dirty) { dropNewPhoto(); back() },
        actions = { if (id != 0L) IconButton(onClick = { asking = true }) { Icon(Icons.Outlined.Delete, "Delete expense") } },
        bottomBar = { SaveBar("Save expense") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            ReceiptPhotoField(
                draft.receiptFile, adding = photoJob != null, error = photoError, onPicked = ::addPhoto,
                onRemove = { dropNewPhoto(); draft = draft.copy(receiptFile = null) },
            )
            MoneyField("Amount paid", draft.amountCents, { draft = draft.copy(amountCents = it) }, error = amountError, help = if (registered) "Including GST" else "")
            Field("Bought from", draft.supplier, { draft = draft.copy(supplier = it) }, capitals = KeyboardCapitalization.Words)
            if (id == 0L) {
                Suggestions(data.pastSuppliers(draft.supplier), { it.supplier }) { past ->
                    draft = draft.copy(supplier = past.supplier, category = past.category, businessPercent = past.businessPercent)
                    filledIn++
                }
            }
            DateField("Date", draft.date, { draft = draft.copy(date = it) })
            if (draft.date > today) SmallNote("This date hasn't happened yet.")
            ChoiceField("Category", draft.category, ExpenseCategory.entries, { it.label }, { draft = draft.copy(category = it) })
            if (draft.category.hint.isNotBlank()) SmallNote(draft.category.hint)
            key(filledIn) {
                IntField(
                    "Business share", draft.businessPercent, { draft = draft.copy(businessPercent = it) }, range = 0..100, suffix = "%", error = shareError,
                    help = if (draft.businessPercent in 1..99) "${draft.businessCents.asMoney()} of this is for the business" else "Lower this if you also use it privately",
                )
            }
            // An expense entered while registered keeps its GST after registration ends.
            if (registered || original.gstCents > 0) {
                SectionTitle("GST")
                ChoiceChips(gst, GstOnReceipt.entries, { it.label }, { gst = it })
                if (gst == GstOnReceipt.SOME) MoneyField("GST on the receipt", receiptGst, { receiptGst = it }, error = gstError)
                if (gst != GstOnReceipt.NONE) {
                    SmallNote("You can claim back ${draft.withGst(gst, receiptGst).gstCents.asMoney()}." + if (draft.amountCents > TAX_INVOICE_OVER_CENTS) " Over $82.50, you need a tax invoice to claim it." else "")
                }
            }
            Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 2)
        }
    }

    if (asking) {
        ConfirmDialog(
            "Delete this expense?", "Its receipt photo goes too. The ATO asks you to keep records for 5 years, so only delete a mistake.",
            confirm = "Delete", onDismiss = { asking = false },
            onConfirm = {
                asking = false
                dropNewPhoto()
                write(then = { _: Unit -> back() }) {
                    expenses().delete(original)
                    original.receiptFile?.let { Receipts.delete(context, it) }
                }
            },
        )
    }
}

/** Purchases above this need a tax invoice before the GST can be claimed back. Checked December 2026. */
private const val TAX_INVOICE_OVER_CENTS = 8_250L

@Composable
internal fun YearField(year: FinancialYear, years: List<FinancialYear>, onChange: (FinancialYear) -> Unit) =
    ChoiceField("Financial year", year, years, { it.label }, onChange)

/** The label is on the icon as well, because this button hides its text from screen readers. */
@Composable
internal fun AddButton(label: String, onClick: () -> Unit) =
    ExtendedFloatingActionButton(text = { Text(label) }, icon = { Icon(Icons.Outlined.Add, label) }, onClick = onClick)

@Composable
internal fun SmallNote(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Earlier entries that fill in the form with one tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Suggestions(options: List<T>, text: (T) -> String, onPick: (T) -> Unit) {
    if (options.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option -> SuggestionChip(onClick = { onPick(option) }, label = { Text(text(option), maxLines = 1) }) }
    }
}
