package app.harpy.feature.tax

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harpy.data.KmRate
import app.harpy.data.Settings
import app.harpy.domain.FinancialYear
import app.harpy.domain.asDuration
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.deductibleCents
import app.harpy.domain.toDate
import app.harpy.platform.Receipts
import app.harpy.platform.newShareFile
import app.harpy.platform.shareFile
import app.harpy.ui.ChoiceField
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.strings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Income and expenses for a financial year, GST tracker and accountant export. */
@Composable
fun HarpyScope.TaxScreen() {
    val years = remember(data, today) { data.taxYears(today) }
    var endYear by rememberSaveable { mutableIntStateOf(startingYear(years, today).endYear) }
    val year = FinancialYear(endYear)
    val tax = remember(data, year) { data.taxYear(year) }

    Screen("Tax") { padding ->
        ScrollBody(padding) {
            ChoiceField("Financial year", year, (years + year).distinct(), { if (today in it) "${it.label}, so far" else it.label }, { endYear = it.endYear })
            val gst = data.gstTurnover(today)
            if (tax.isEmpty) {
                EmptyState("Nothing recorded for ${year.label}", "Payments you receive, expenses and trips are added up here for tax time.", "Add expense") { go(Routes.editExpense()) }
                TaxLinks(year)
            } else {
                if (today in year) SetAsideCard(remember(data, today) { data.setAside(today) })
                ChecklistRow(year)
                YearResult(tax)
                TaxLinks(year)
                val statements = remember(data, year, today) { data.basQuarters(year, today) }
                ExportButton(tax, statements, data.settings, today)
                // A warning goes near the top. Until there is one, the tracker stays out of the way below.
                if (gst != null && gst.level != GstLevel.CLEAR) GstTracker(gst, today)
                BasSection(statements, tax, data.settings, today)
                Costs(tax)
                EquipmentClaims(tax)
                CarTravel(tax)
                HoursAtHome(tax)
                ReturnSection(tax)
            }
            if (gst != null && (tax.isEmpty || gst.level == GstLevel.CLEAR)) GstTracker(gst, today)
            Text(
                "Harpy adds up your records. Your accountant decides what you can claim.",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** From July to October people are doing last year's return, so start there if it has records. */
internal fun startingYear(years: List<FinancialYear>, today: Long): FinancialYear {
    val current = FinancialYear.of(today)
    val last = FinancialYear(current.endYear - 1)
    return if (today.toDate().monthValue in 7..10 && last in years) last else current
}

@Composable
private fun YearResult(tax: TaxYear) = Panel {
    tax.sources.forEach { FactRow(it.source, it.netCents.asMoney()) }
    if (tax.equipmentIncomeCents != 0L) FactRow("Equipment sold", tax.equipmentIncomeCents.asMoney())
    FactRow(if (tax.hasGst) "Income, without GST" else "Income received", (tax.incomeCents + tax.equipmentIncomeCents).asMoney(), strong = true)
    FactRow("Running costs", (-tax.expensesCents).asMoney())
    FactRow("Car travel", (-tax.carCents).asMoney())
    if (tax.homeCents != 0L) FactRow("Hours at home", (-tax.homeCents).asMoney())
    if (tax.equipmentCents != 0L) FactRow("Harps and equipment", (-tax.equipmentCents).asMoney())
    FactRow("Income less costs", tax.profitCents.asMoney(), strong = true)
}

@Composable
internal fun ExportButton(tax: TaxYear, statements: List<Bas>, settings: Settings, today: Long) = SendButton(
    "Send to accountant", "One file with your totals, lists and receipts as a PDF, and the lists as a spreadsheet.", "Tax records ${tax.year.label}", tax,
) { context ->
    context.newShareFile("${settings.businessName.ifBlank { "Harpy" }} tax ${tax.year.label}.zip").also { file ->
        writeAccountantExport(file, tax, statements, settings, today, { Receipts.file(context, it) }) { taxPdf(context, it) }
    }
}

/** Sends the figures and records behind one activity statement. */
@Composable
internal fun QuarterButton(tax: TaxYear, bas: Bas, settings: Settings, today: Long) = SendButton(
    "Send this quarter", "The same kind of file, with only what was received and paid in these three months.", "BAS ${bas.quarter.label}", bas, filled = false,
) { context ->
    context.newShareFile("${settings.businessName.ifBlank { "Harpy" }} BAS ${bas.quarter.label}.zip").also { file ->
        writeQuarterExport(file, tax, bas, settings, today, { Receipts.file(context, it) }) { taxPdf(context, it) }
    }
}

/** Makes a file away from the main thread, then offers it to other apps. A warning about it goes once [records] change. */
@Composable
private fun SendButton(label: String, note: String, subject: String, records: Any, filled: Boolean = true, make: (Context) -> File) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var message by remember(records) { mutableStateOf("") }
    val onClick: () -> Unit = {
        working = true
        message = ""
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { make(context.applicationContext) }
                if (file.length() > EMAIL_LIMIT_BYTES) {
                    message = "This export is ${Formatter.formatShortFileSize(context, file.length())}, which may be too big to email. Saving it to a shared drive will work."
                }
                context.shareFile(file, "application/zip", subject)
            } catch (_: IOException) {
                message = "The export couldn't be made. Check that this phone has free space, then try again."
            } finally {
                working = false
            }
        }
    }
    val content: @Composable RowScope.() -> Unit = {
        if (working) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        Text(if (working) "Preparing the export" else label)
    }
    val shape = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (filled) Button(onClick, shape, enabled = !working, content = content) else OutlinedButton(onClick, shape, enabled = !working, content = content)
        Note(message.ifBlank { note })
    }
}

/** Gmail and Outlook refuse attachments from about 20 to 25 MB. */
private const val EMAIL_LIMIT_BYTES = 18_000_000L

@Composable
private fun HarpyScope.Costs(tax: TaxYear) {
    if (tax.expenses.isEmpty()) return
    SectionTitle("Running costs") { TextButton(onClick = { go(Routes.inYear(Routes.EXPENSES, tax.year.endYear)) }) { Text("Expenses") } }
    Panel {
        tax.categories.forEach { FactRow(it.name, it.netCents.asMoney()) }
        FactRow("Total", tax.expensesCents.asMoney(), strong = true)
        val covered = tax.coveredExpenses
        if (covered.isNotEmpty()) Note("${covered.sumOf { it.deductibleCents }.asMoney()} of phone and internet isn't in this total, because the hourly rate for working at home already covers it.", MaterialTheme.strings.warning)
        Note(if (tax.gstPaidCents == 0L) "The business-use part of each expense." else "The business-use part of each expense, less GST you can claim.")
    }
}

@Composable
private fun HarpyScope.CarTravel(tax: TaxYear) {
    SectionTitle("Car travel") { TextButton(onClick = { go(Routes.inYear(Routes.TRIPS, tax.year.endYear)) }) { Text("Trips") } }
    Panel {
        if (tax.cars.isEmpty()) Note("No trips logged for ${tax.year.label}.")
        tax.cars.forEach { car ->
            FactRow(car.describe(), car.claimCents.asMoney())
            if (car.overCap) Note("You can claim up to 5,000 km for each car this way. A logbook may let you claim more.")
        }
        val year = tax.year
        RateRow(
            year, tax.carRate, atoCarRate(year), "km",
            onSave = { cents -> write { tax().save(KmRate(year.endYear, cents)) } }, onForget = { write { tax().delete(KmRate(year.endYear, tax.carRate.cents)) } },
        )
    }
}

/** Shown once there are hours, or bills that the hourly rate would replace. */
@Composable
private fun HarpyScope.HoursAtHome(tax: TaxYear) {
    val home = tax.home
    if (home.minutes == 0) return
    val year = tax.year
    val details = data.detailsFor(year)
    SectionTitle("Hours at home") { TextButton(onClick = { go(Routes.inYear(Routes.HOME_HOURS, tax.year.endYear)) }) { Text("Hours") } }
    Panel {
        FactRow("${home.minutes.asDuration()} at ${home.rate.cents}c an hour", home.claimCents.asMoney())
        SwitchRow(
            "Claim the hourly rate", home.isClaimed, { on -> write { tax().save(details.copy(claimHomeHours = on)) } },
            help = "Turn this off if your accountant works out your home costs from the real bills instead.",
        )
        if (home.isClaimed) {
            Note("The rate covers power, internet, phone, stationery and ink, so none of those can be claimed as well. Harpy leaves out your phone and internet expenses. Stationery and ink you have to leave out yourself. Keep one bill for each kind.")
            RateRow(
                year, home.rate, atoHomeRate(year), "hour",
                onSave = { cents -> write { tax().save(details.copy(homeRateCents = cents)) } }, onForget = { write { tax().save(details.copy(homeRateCents = null)) } },
            )
        }
    }
}

/** An ATO rate for the year, with a way to type in another. [per] is what it is paid for. */
@Composable
private fun RateRow(year: FinancialYear, rate: YearRate, builtIn: YearRate, per: String, onSave: (Int) -> Unit, onForget: () -> Unit) {
    var editing by rememberSaveable(year.endYear) { mutableStateOf(false) }
    if (!rate.confirmed) Note("Harpy doesn't have the ${year.label} rate, so this is the closest year's. Check the ATO's rate and change it here.", MaterialTheme.strings.warning)
    if (!editing) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (rate.isOwn) "Your rate: ${rate.cents}c per $per" else "ATO rate: ${rate.cents}c per $per",
                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { editing = true }) { Text("Change rate") }
        }
        return
    }
    var cents by rememberSaveable { mutableIntStateOf(rate.cents) }
    IntField(
        "Rate for ${year.label}", cents, { cents = it }, range = 0..500, suffix = "c per $per",
        help = "The ATO sets one rate for each financial year.", error = if (cents == 0) "Enter the rate in cents" else "",
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
        if (rate.isOwn) TextButton(onClick = { onForget(); editing = false }) { Text("Use ${builtIn.cents}c again") }
        TextButton(onClick = { editing = false }) { Text("Cancel") }
        TextButton(onClick = { onSave(cents); editing = false }, enabled = cents > 0) { Text("Save rate") }
    }
}

@Composable
private fun HarpyScope.ChecklistRow(year: FinancialYear) {
    val left = rememberYearChecks(year).toDo()
    val locked = data.isLocked(year)
    ListRow(
        "Year-end checklist",
        detail = when {
            locked -> "${year.label} is locked"
            left == 0 -> "Nothing left to do"
            else -> count(left, "thing to do", "things to do") + if (today in year) " so far" else " before you send it"
        },
        string = if (left > 0 && !locked) MaterialTheme.strings.warning else MaterialTheme.strings.good, onClick = { go(Routes.yearChecklist(year.endYear)) },
    )
}

@Composable
private fun HarpyScope.TaxLinks(year: FinancialYear) = QuickActions(
    listOf(
        QuickAction("Other income", Icons.Outlined.Savings) { go(Routes.inYear(Routes.OTHER_INCOME, year.endYear)) },
        QuickAction("Home hours", Icons.Outlined.HomeWork) { go(Routes.inYear(Routes.HOME_HOURS, year.endYear)) },
        QuickAction("Bank check", Icons.Outlined.AccountBalance) { go(Routes.bankCheck(year.endYear)) },
    ),
)

/** The figures again, under the names on the ATO's form. */
@Composable
private fun ReturnSection(tax: TaxYear) {
    var open by rememberSaveable { mutableStateOf(false) }
    val lines = remember(tax) { tax.returnLines() }
    SectionTitle("On the tax return") { TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Show") } }
    if (!open) return Note("Your totals under the names the ATO's form uses.")
    Panel {
        (lines.income + lines.costs).forEach { line ->
            FactRow("${line.letter}  ${line.name}", line.cents.asMoney(), strong = true)
            if (line.parts.size > 1 || line.parts.singleOrNull()?.label != line.name) Note(line.parts.joinToString("\n") { "${it.label}: ${it.cents.asMoney()}" })
            if (line.note.isNotBlank()) Note(line.note)
        }
        FactRow("Income less costs", lines.resultCents.asMoney(), strong = true)
    }
    Note("Item P8 of the Business and professional items schedule. The letters are from the $RETURN_FORM_YEAR form and can change, so go by the names.")
}

@Composable
private fun GstTracker(turnover: GstTurnover, today: Long) {
    val color = when (turnover.level) {
        GstLevel.CLEAR -> MaterialTheme.colorScheme.primary
        GstLevel.NEAR -> MaterialTheme.strings.warning
        GstLevel.REACHED -> MaterialTheme.colorScheme.error
    }
    SectionTitle("GST registration")
    Panel {
        Text(gstHeadline(turnover), style = MaterialTheme.typography.titleSmall, color = if (turnover.level == GstLevel.CLEAR) Color.Unspecified else color)
        gstAdvice(turnover, today).let { if (it.isNotBlank()) Text(it, style = MaterialTheme.typography.bodyMedium) }
        TurnoverBar("Past 12 months", turnover.pastCents, color)
        TurnoverBar("Next 12 months, booked so far", turnover.bookedCents, color)
        Note("Both totals include this month. They count work by the day you do it, not the day you're paid, so they differ from your income above.")
        turnover.startsOn?.let { Note("${firstSaleText(it)} If you had any before that, add them under Tips and other income, or these totals will be too low.") }
    }
}

internal fun firstSaleText(day: Long): String = "The first sale in Harpy is on ${day.asLongDate()}."

internal fun gstHeadline(turnover: GstTurnover): String = when (turnover.level) {
    GstLevel.CLEAR -> "Below the ${GST_THRESHOLD} limit"
    GstLevel.NEAR -> "Getting close to the ${GST_THRESHOLD} limit"
    GstLevel.REACHED -> "You need to register for GST"
}

internal fun gstAdvice(turnover: GstTurnover, today: Long): String {
    val registerBy = turnover.registerBy
    return when (turnover.level) {
        GstLevel.CLEAR -> ""
        GstLevel.NEAR -> "You're ${(GST_THRESHOLD_CENTS - turnover.highestCents).asMoney()} away. Once either total reaches $GST_THRESHOLD, you have $GST_DAYS_TO_REGISTER days to register."
        GstLevel.REACHED -> when {
            turnover.reachedOn == null || registerBy == null ->
                "Your booked work reaches $GST_THRESHOLD over 12 months. That counts too, so register within $GST_DAYS_TO_REGISTER days."
            registerBy < today -> "Your sales reached $GST_THRESHOLD on ${turnover.reachedOn.asLongDate()}. The $GST_DAYS_TO_REGISTER days to register ended on ${registerBy.asLongDate()}, so talk to your accountant now."
            else -> "Your sales reached $GST_THRESHOLD on ${turnover.reachedOn.asLongDate()}. Register by ${registerBy.asLongDate()}."
        } + " Then turn on GST in Settings."
    }
}

private const val GST_THRESHOLD = "$75,000"

@Composable
private fun TurnoverBar(label: String, cents: Long, color: Color) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    FactRow(label, cents.asMoney())
    LinearProgressIndicator(
        progress = { (cents.toFloat() / GST_THRESHOLD_CENTS).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().heightIn(min = 6.dp),
        color = color, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {},
    )
}

@Composable
internal fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(text, style = MaterialTheme.typography.bodySmall, color = color)
