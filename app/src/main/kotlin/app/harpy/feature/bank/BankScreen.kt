package app.harpy.feature.bank

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.harpy.data.BankLine
import app.harpy.data.BankLineAnswer
import app.harpy.data.Payment
import app.harpy.domain.FinancialYear
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.feature.expenses.SmallNote
import app.harpy.feature.expenses.YearField
import app.harpy.feature.expenses.yearsWith
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollColumn
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.listPadding
import app.harpy.ui.strings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.abs

/** Finds payments and expenses that are on a bank statement and not in Harpy. */
@Composable
fun HarpyScope.BankCheckScreen(startYear: Int) {
    var endYear by rememberSaveable { mutableIntStateOf(startYear) }
    val year = FinancialYear(endYear)
    val check = remember(data, year) { data.bankCheck(year) }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var showAnswered by rememberSaveable { mutableStateOf(false) }
    var showMissing by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }

    Screen("Bank statement check", ::back) { padding ->
        LazyColumn(contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { YearField(year, (yearsWith(data.bankLines.map { it.date } + data.payments.map { it.date } + data.expenses.map { it.date }, today) + year).distinct().sortedByDescending { it.endYear }) { endYear = it.endYear } }
            if (check.lines.isEmpty()) {
                item {
                    EmptyState(
                        "No statement for ${year.label}",
                        "Harpy compares your bank's list of transactions with your records, and shows you anything you forgot to write down. On your bank's website, look for Export or Download and choose CSV.",
                    )
                }
            } else {
                item { Covered(check) }
            }
            item { AddStatement(first = check.lines.isEmpty()) { newest -> endYear = newest.endYear } }
            if (check.lines.isEmpty()) return@LazyColumn

            val (received, paid) = check.toCheck.partition { it.amountCents > 0 }
            toCheck("Money in", received, onLine = { open = it.id }, onGroup = { group = it.name })
            toCheck("Money out", paid, onLine = { open = it.id }, onGroup = { group = it.name })

            if (check.notOnStatement.isNotEmpty()) {
                item {
                    SectionTitle("In Harpy but not on the statement") { TextButton(onClick = { showMissing = !showMissing }) { Text(if (showMissing) "Hide" else "Show ${check.notOnStatement.size}") } }
                }
                if (showMissing) {
                    item { SmallNote("That's fine for anything paid another way, such as from a different account. If not, check its amount and date, and that it wasn't added twice.") }
                    items(check.notOnStatement) { record ->
                        ListRow(record.title, detail = record.date.asShortDate(today), trailing = abs(record.cents).asMoney(), trailingDetail = if (record.cents > 0) "in" else "out", onClick = { go(record.route) })
                    }
                }
            }
            if (check.answered.isNotEmpty()) {
                item { SectionTitle("Not for Harpy") { TextButton(onClick = { showAnswered = !showAnswered }) { Text(if (showAnswered) "Hide" else "Show ${check.answered.size}") } } }
                if (showAnswered) items(check.answered, key = { "answered ${it.id}" }) { line -> LineRow(line) { open = line.id } }
            }
            item { TextButton(onClick = { removing = true }) { Text("Remove these statement lines", color = MaterialTheme.colorScheme.error) } }
        }
    }

    val places = check.toCheck.byPlace()
    places.firstOrNull { it.name == group && it.lines.size > 1 }?.let { GroupDialog(it, onLine = { line -> open = line.id }) { group = null } }
    check.lines.firstOrNull { it.id == open }?.let { line -> LineDialog(line, matched = line !in check.toCheck && line !in check.answered) { open = null } }
    if (removing) {
        ConfirmDialog(
            "Remove the lines for ${year.label}?", "Your own records don't change. Harpy forgets which lines you said weren't for the business. $DELETED_NOTE", "Remove",
            onConfirm = { removing = false; delete("Bank statement lines for ${year.label}") { bank().remove(year.firstDay, year.lastDay) } }, onDismiss = { removing = false },
        )
    }
}

@Composable
private fun Covered(check: BankCheck) = Panel {
    Text(check.summary(), style = MaterialTheme.typography.titleSmall)
    FactRow("Lines from the bank", "${check.lines.size}")
    FactRow("Match your records", "${check.matched}")
    SmallNote("From ${check.firstDay!!.asLongDate()} to ${check.lastDay!!.asLongDate()}. The statement stays on this phone and in your own backup. It isn't sent to your accountant.")
}

/** Lines from one place are shown together, because a year of groceries is a lot to go through one at a time. */
private fun LazyListScope.toCheck(title: String, lines: List<BankLine>, onLine: (BankLine) -> Unit, onGroup: (LineGroup) -> Unit) {
    if (lines.isEmpty()) return
    val places = lines.byPlace()
    item(key = title) { SectionTitle("$title, not in Harpy") }
    items(places, key = { "$title ${it.lines.first().id}" }) { place ->
        if (place.lines.size == 1) LineRow(place.lines.single()) { onLine(place.lines.single()) }
        else ListRow(place.name, detail = "${place.lines.size} times", trailing = abs(place.cents).asMoney(), onClick = { onGroup(place) })
    }
}

@Composable
private fun LineRow(line: BankLine, onClick: () -> Unit) = ListRow(
    placeName(line.description), detail = line.date.asLongDate(), trailing = abs(line.amountCents).asMoney(), trailingDetail = if (line.amountCents > 0) "in" else "out", onClick = onClick,
)

@Composable
private fun HarpyScope.GroupDialog(group: LineGroup, onLine: (BankLine) -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(group.name) },
    text = {
        ScrollColumn {
            Text("Tap one to add it to Harpy, or say that none of them are for the business.")
            group.lines.forEach { line -> ListRow(line.date.asShortDate(today), trailing = abs(line.amountCents).asMoney(), onClick = { onLine(line) }) }
        }
    },
    confirmButton = { TextButton(onClick = { answer(group.lines, BankLineAnswer.NOT_BUSINESS); onClose() }) { Text("None are for the business") } },
    dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
)

private fun HarpyScope.answer(lines: List<BankLine>, answer: BankLineAnswer) = write { bank().answerAll(lines.map { it.id }, answer) }

/** What one line could be. */
@Composable
private fun HarpyScope.LineDialog(line: BankLine, matched: Boolean, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text("${abs(line.amountCents).asMoney()} ${if (line.amountCents > 0) "in" else "out"}") },
    text = {
        ScrollColumn {
            Text(line.date.asLongDate(), style = MaterialTheme.typography.bodyLarge)
            Text(line.description.ifBlank { "The bank gave no description." }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                matched -> Text("This matches a record in Harpy.")
                line.answer != BankLineAnswer.NONE -> {
                    Text(if (line.answer == BankLineAnswer.NOT_BUSINESS) "You said this isn't for the business." else "You said this is already in Harpy.")
                    LineChoice("Check it again") { answer(listOf(line), BankLineAnswer.NONE); onClose() }
                }
                else -> {
                    if (line.amountCents > 0) MoneyInChoices(line, onClose)
                    else LineChoice("Add an expense") { onClose(); go(Routes.editExpense(category = data.categoryOn(line), supplier = data.supplierOn(line), date = line.date, cents = -line.amountCents)) }
                    LineChoice("It's already in Harpy") { answer(listOf(line), BankLineAnswer.RECORDED); onClose() }
                    LineChoice("Not for the business") { answer(listOf(line), BankLineAnswer.NOT_BUSINESS); onClose() }
                }
            }
        }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
)

@Composable
private fun HarpyScope.MoneyInChoices(line: BankLine, onClose: () -> Unit) {
    data.invoicesPaidBy(line, today).forEach { summary ->
        LineChoice("${data.client(summary.invoice.clientId)?.name.orEmpty()} paid ${summary.invoice.number}") {
            write { invoices().save(Payment(invoiceId = summary.invoice.id, date = line.date, amountCents = line.amountCents)) }
            onClose()
        }
    }
    LineChoice("Add as other income") { onClose(); go(Routes.editOtherIncome(date = line.date, cents = line.amountCents)) }
}

@Composable
private fun LineChoice(text: String, onClick: () -> Unit) = OutlinedButton(onClick = onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(text, textAlign = TextAlign.Center) }

/** Opens a file, shows what was found in it, and adds it once the harpist agrees. */
@Composable
private fun HarpyScope.AddStatement(first: Boolean, onAdded: (FinancialYear) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var problem by rememberSaveable { mutableStateOf("") }
    var added by rememberSaveable { mutableStateOf("") }
    var found by remember { mutableStateOf<BankFile.Read?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            problem = ""
            added = ""
            scope.launch {
                when (val file = openStatement(context, uri)) {
                    is BankFile.Read -> found = file
                    is BankFile.Problem -> problem = file.message
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Banks and file apps can't agree on what a CSV is called.
        val pick = { picker.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream")) }
        if (first) Button(onClick = pick, Modifier.heightIn(min = 48.dp)) { Text("Choose the CSV file") } else OutlinedButton(onClick = pick, Modifier.heightIn(min = 48.dp)) { Text("Add another statement") }
        if (problem.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (added.isNotEmpty()) Text(added, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.strings.good)
    }
    found?.let { file ->
        FoundDialog(file, onClose = { found = null }) { lines ->
            found = null
            val new = data.newLines(lines, loadedAt = System.currentTimeMillis())
            added = when {
                new.isEmpty() -> "You already had every line in that file."
                new.size < lines.size -> "Added ${new.size} new lines. You already had the other ${lines.size - new.size}."
                else -> "Added ${new.size} ${if (new.size == 1) "line" else "lines"}."
            }
            if (new.isNotEmpty()) write(then = { _: Unit -> onAdded(FinancialYear.of(new.maxOf { it.date })) }) { bank().add(new) }
        }
    }
}

/** The last check before anything is kept, because a bank may have its own idea of which way money goes. */
@Composable
internal fun FoundDialog(file: BankFile.Read, onClose: () -> Unit, onAdd: (List<FileLine>) -> Unit) {
    var swapped by rememberSaveable { mutableStateOf(false) }
    val lines = if (swapped) file.lines.map { it.copy(amountCents = -it.amountCents) } else file.lines
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Is this right?") },
        text = {
            ScrollColumn {
                Text("${lines.size} ${if (lines.size == 1) "line" else "lines"}, from ${lines.minOf { it.date }.asLongDate()} to ${lines.maxOf { it.date }.asLongDate()}.")
                FactRow("Money in", lines.filter { it.amountCents > 0 }.sumOf { it.amountCents }.asMoney())
                FactRow("Money out", lines.filter { it.amountCents < 0 }.sumOf { -it.amountCents }.asMoney())
                lines.take(3).forEach { line ->
                    SmallNote("${line.date.asLongDate()}, ${abs(line.amountCents).asMoney()} ${if (line.amountCents > 0) "in" else "out"}, ${line.description}")
                }
                SwitchRow("Swap money in and out", swapped, { swapped = it }, help = "If the file has them the other way round")
                if (file.skipped > 0) SmallNote("${file.skipped} ${if (file.skipped == 1) "row" else "rows"} had no date or amount and won't be added.")
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(lines) }) { Text("Add them") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

private suspend fun openStatement(context: Context, uri: Uri): BankFile = withContext(Dispatchers.IO) {
    try {
        // One byte over the limit is enough to know that it is too big.
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readNBytesCompat(MOST_BYTES + 1) }
        if (bytes == null) BankFile.Problem.UNREADABLE else readBankFile(bytes)
    } catch (_: IOException) {
        BankFile.Problem.UNREADABLE
    } catch (_: RuntimeException) {
        // Another app hands over the file, and its own failures arrive here as anything at all.
        BankFile.Problem.UNREADABLE
    }
}

/** InputStream.readNBytes only came with Android 13. */
private fun java.io.InputStream.readNBytesCompat(most: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (out.size() < most) {
        val count = read(buffer, 0, minOf(buffer.size, most - out.size()))
        if (count < 0) break
        out.write(buffer, 0, count)
    }
    return out.toByteArray()
}
