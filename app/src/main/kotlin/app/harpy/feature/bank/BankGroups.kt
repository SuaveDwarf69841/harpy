package app.harpy.feature.bank

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.harpy.data.BankLine
import app.harpy.data.BankLineAnswer
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.ownWords
import app.harpy.data.pastExpenseCategories
import app.harpy.domain.FinancialYear
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.gstIn
import app.harpy.domain.percentOf
import app.harpy.feature.expenses.BusinessShareField
import app.harpy.feature.expenses.SmallNote
import app.harpy.feature.expenses.SupplierAbnField
import app.harpy.feature.expenses.abnOf
import app.harpy.feature.expenses.hint
import app.harpy.feature.expenses.otherCategoryOf
import app.harpy.feature.expenses.suppliers
import app.harpy.feature.expenses.usualShare
import app.harpy.ui.ChoiceField
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.OtherField
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.ScrollColumn
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.TickRow
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import kotlin.math.abs

/** Several lines from one place, such as a monthly subscription, which can be answered or added together. */
@Composable
internal fun HarpyScope.GroupDialog(group: LineGroup, onLine: (BankLine) -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(group.name) },
    text = {
        ScrollColumn {
            if (group.cents < 0) LineChoice("Add several at once") { onClose(); go(Routes.addBankLines(group.lines.first().id)) }
            LineChoice("None are for the business") { answer(group.lines, BankLineAnswer.NOT_BUSINESS); onClose() }
            Text("Or tap one to add it by itself.")
            group.lines.forEach { line -> ListRow(line.date.asShortDate(today), trailing = abs(line.amountCents).asMoney(), onClick = { onLine(line) }) }
        }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
)

/** Every line still to be explained that is from the same place as this one. */
internal fun HarpyData.linesLike(id: Long): List<BankLine> {
    val line = bankLines.firstOrNull { it.id == id } ?: return emptyList()
    return bankCheck(FinancialYear.of(line.date)).toCheck.byPlace().firstOrNull { line in it.lines }?.lines.orEmpty()
}

/** What the new expenses have in common. Their dates and amounts come from the bank. */
internal fun HarpyData.usualExpense(line: BankLine): Expense {
    val supplier = supplierOn(line)
    val category = categoryOn(line).takeIf { it != ExpenseCategory.EQUIPMENT } ?: ExpenseCategory.OTHER
    return Expense(date = line.date, supplier = supplier, category = category, otherCategory = otherCategoryOf(supplier), businessPercent = usualShare(supplier), supplierAbn = abnOf(supplier))
}

/** An expense for each line, with everything else from [like]. With [gst], the whole price of each has GST in it. */
internal fun List<BankLine>.toExpenses(like: Expense, gst: Boolean): List<Expense> = map { line ->
    val cents = -line.amountCents
    like.copy(date = line.date, amountCents = cents, gstCents = if (gst) gstIn(percentOf(cents, like.businessPercent)) else 0)
}

/** Makes an expense from each of the lines that are like line [id]. */
@Composable
fun HarpyScope.AddBankLinesScreen(id: Long) {
    // Kept from the start, because a line stops needing an answer the moment its expense is saved.
    val ids = rememberSaveable { data.linesLike(id).map { it.id } }
    val lines = data.bankLines.filter { it.id in ids }
    if (lines.isEmpty()) return

    val registered = data.settings.gstRegistered
    val usual by rememberDraft { data.usualExpense(lines.first()) }
    var draft by rememberDraft { usual }
    val usualGst = rememberSaveable { registered && data.suppliers().firstOrNull { it.supplier.equals(usual.supplier, ignoreCase = true) }?.gstCents != 0L }
    var gst by rememberSaveable { mutableStateOf(usualGst) }
    var leftOut by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var problem by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val chosen = lines.filter { it.id !in leftOut }
    val total = chosen.sumOf { -it.amountCents }

    fun save() {
        problem = if (chosen.isEmpty()) "Tick at least one." else if (draft.businessPercent == 0) "The business share is a number from 1 to 100." else ""
        if (saving || problem.isNotEmpty()) return
        saving = true
        val expenses = chosen.toExpenses(draft.copy(
            supplier = draft.supplier.trim(), supplierAbn = draft.supplierAbn.trim(), otherCategory = ownWords(draft.category == ExpenseCategory.OTHER, draft.otherCategory),
        ), gst)
        write(then = { _: Unit -> back() }, refused = { saving = false }) { expenses.forEach { expenses().save(it) } }
    }

    Screen(
        "New expenses", rememberDiscardGuard(draft != usual || gst != usualGst || leftOut.isNotEmpty(), ::back),
        bottomBar = { SaveBar(if (chosen.size == 1) "Save 1 expense" else "Save ${chosen.size} expenses", problem) { save() } },
    ) { padding ->
        ScrollBody(padding) {
            Text("${total.asMoney()} in all. Each keeps the date and the amount from your bank.", style = MaterialTheme.typography.bodyLarge)
            Field("Bought from", draft.supplier, { draft = draft.copy(supplier = it) }, capitals = KeyboardCapitalization.Words)
            ChoiceField("Category", draft.category, ExpenseCategory.entries - ExpenseCategory.EQUIPMENT, { it.label }, { draft = draft.copy(category = it) })
            if (draft.category == ExpenseCategory.OTHER) OtherField("What kind of expense", draft.otherCategory, { draft = draft.copy(otherCategory = it) }, data.pastExpenseCategories(), example = "harp transport")
            if (draft.category.hint.isNotBlank()) SmallNote(draft.category.hint)
            BusinessShareField(total, draft.businessPercent, error = "") { draft = draft.copy(businessPercent = it) }
            if (registered) {
                SwitchRow("The prices include GST", gst, { gst = it }, help = "Turn this off for anything without GST, such as many things from overseas")
                SupplierAbnField(draft.supplierAbn, chosen.maxOfOrNull { -it.amountCents } ?: 0, gst) { draft = draft.copy(supplierAbn = it) }
            }
            SectionTitle("Which ones")
            lines.forEach { line -> TickRow(abs(line.amountCents).asMoney(), line.date.asLongDate(), line.id !in leftOut) { leftOut = if (it) leftOut - line.id else leftOut + line.id } }
            SmallNote("Clear the tick on any that aren't for the business. They stay on the list, and you can answer them there.")
        }
    }
}
