package app.harpy.feature.income

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.HarpyData
import app.harpy.data.OtherIncome
import app.harpy.data.OtherIncomeKind
import app.harpy.data.kindName
import app.harpy.data.ownWords
import app.harpy.data.pastIncomeKinds
import app.harpy.domain.FinancialYear
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.gstIn
import app.harpy.feature.expenses.AddButton
import app.harpy.feature.expenses.SmallNote
import app.harpy.feature.expenses.Suggestions
import app.harpy.feature.expenses.YearField
import app.harpy.feature.expenses.yearsWith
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
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SwitchRow
import app.harpy.ui.catchUp
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft

/** Business income that never had an invoice, such as tips on the day and royalties. */
@Composable
fun HarpyScope.OtherIncomeScreen(first: FinancialYear? = null) {
    var endYear by rememberSaveable { mutableIntStateOf((first ?: FinancialYear.of(today)).endYear) }
    val year = FinancialYear(endYear)
    val shown = data.otherIncome.filter { it.date in year }
    Screen("Tips and other income", ::back, floatingAction = { AddButton("Add income") { go(Routes.editOtherIncome()) } }) { padding ->
        LazyColumn(contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { YearField(year, yearsWith(data.otherIncome.map { it.date }, today)) { endYear = it.endYear } }
            if (shown.isEmpty()) {
                item { EmptyState("None in ${year.label}", "Add tips, royalties, prizes and anything else you earn from the harp without an invoice. It all counts at tax time.") }
                return@LazyColumn
            }
            item { Panel { FactRow("Received in ${year.label}", shown.sumOf { it.amountCents }.asMoney(), strong = true) } }
            items(shown, key = { it.id }) { income ->
                ListRow(
                    income.payer.ifBlank { income.kindName },
                    detail = listOfNotNull(income.date.asShortDate(today), income.kindName.takeIf { income.payer.isNotBlank() }).joinToString(", "),
                    trailing = income.amountCents.asMoney(), onClick = { go(Routes.editOtherIncome(income.id)) },
                )
            }
        }
    }
}

/** [cents] and [date] start off a new one, such as an amount found on a bank statement. */
@Composable
fun HarpyScope.EditOtherIncomeScreen(id: Long, date: Long? = null, cents: Long? = null) {
    val stored = data.otherIncome.firstOrNull { it.id == id }
    if (id != 0L && stored == null) return
    val original by rememberDraft { stored ?: OtherIncome(date = date ?: today, amountCents = cents ?: 0, kind = data.usualIncomeKind(), otherKind = data.usualOtherIncome()) }
    var draft by rememberDraft { original }
    // Kept apart from the amount, so that it follows when the amount is corrected.
    val hadGst = original.gstCents != 0L
    var withGst by rememberSaveable { mutableStateOf(hadGst) }
    var checked by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    fun save() {
        checked = true
        if (saving || draft.amountCents == 0L) return
        saving = true
        val now = catchUp(original, draft, stored)
        val hasGst = if (stored != null && withGst == hadGst) stored.gstCents != 0L else withGst
        val edited = now.copy(payer = now.payer.trim(), notes = now.notes.trim(), gstCents = if (hasGst) gstIn(now.amountCents) else 0, otherKind = ownWords(now.kind == OtherIncomeKind.OTHER, now.otherKind))
        write(then = { _: Unit -> back() }, refused = { saving = false }) { tax().save(edited) }
    }

    Screen(
        if (id == 0L) "New income" else "Edit income", rememberDiscardGuard(draft != original || withGst != hadGst, ::back),
        actions = { if (id != 0L) IconButton(onClick = { asking = true }) { Icon(Icons.Outlined.Delete, "Delete income") } },
        bottomBar = { SaveBar("Save income") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            if (id == 0L) SmallNote("For money that isn't on an invoice in Harpy. Record a client's payment on their invoice instead, so it's only counted once.")
            MoneyField(
                "Amount received", draft.amountCents, { draft = draft.copy(amountCents = it) },
                error = if (checked && draft.amountCents == 0L) "Enter what you received" else "",
            )
            ChoiceField("What it was", draft.kind, OtherIncomeKind.entries, { it.label }, { draft = draft.copy(kind = it) })
            if (draft.kind == OtherIncomeKind.OTHER) OtherField(
                "What kind of income", draft.otherKind, { draft = draft.copy(otherKind = it) }, data.pastIncomeKinds(), otherwise = OtherIncomeKind.OTHER.label, example = "arranging music",
            )
            Field("Who paid it", draft.payer, { draft = draft.copy(payer = it) }, capitals = KeyboardCapitalization.Words, help = if (draft.kind == OtherIncomeKind.TIPS) "Or where you were playing" else "")
            if (id == 0L && draft.payer.isBlank()) Suggestions(data.pastPayers(draft.kind), { it }) { draft = draft.copy(payer = it) }
            DateField("Date received", draft.date, { draft = draft.copy(date = it) })
            if (draft.date > today) SmallNote("This date hasn't happened yet.")
            if (data.settings.gstRegistered || hadGst) {
                SwitchRow(
                    "It includes GST", withGst, { withGst = it },
                    help = if (withGst) "${gstIn(draft.amountCents).asMoney()} of this is GST you owe the ATO" else "Turn on for royalties and hire charged with GST. A tip nobody had to pay usually has none.",
                )
            }
            Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 2)
        }
    }

    if (asking) {
        ConfirmDialog(
            "Delete this income?", "The ATO asks you to keep records for 5 years, so only delete a mistake. $DELETED_NOTE", "Delete",
            onConfirm = {
                asking = false
                delete("${original.kindName}, ${original.amountCents.asMoney()}", then = ::back) { tax().delete(original) }
            },
            onDismiss = { asking = false },
        )
    }
}

/** The kind used last, because most people only have one or two. */
internal fun HarpyData.usualIncomeKind(): OtherIncomeKind = otherIncome.maxByOrNull { it.id }?.kind ?: OtherIncomeKind.TIPS

/** What the last one was called, when it was an "Other" with a name. */
private fun HarpyData.usualOtherIncome(): String = otherIncome.maxByOrNull { it.id }?.let { ownWords(it.kind == OtherIncomeKind.OTHER, it.otherKind) }.orEmpty()

/** Who has paid for [kind] before, most recent first. */
internal fun HarpyData.pastPayers(kind: OtherIncomeKind): List<String> =
    otherIncome.filter { it.kind == kind && it.payer.isNotBlank() }.map { it.payer }.distinctBy { it.lowercase() }.take(3)
