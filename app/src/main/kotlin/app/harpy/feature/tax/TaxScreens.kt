package app.harpy.feature.tax

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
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
import app.harpy.data.IncomeType
import app.harpy.data.KmRate
import app.harpy.data.Settings
import app.harpy.domain.FinancialYear
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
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
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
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
            } else {
                if (today in year) SetAsideCard(remember(data, today) { data.setAside(today) })
                YearResult(tax)
                val statements = remember(data, year, today) { data.basQuarters(year, today) }
                ExportButton(tax, statements, data.settings, today)
                // A warning goes near the top. Until there is one, the tracker stays out of the way below.
                if (gst != null && gst.level != GstLevel.CLEAR) GstTracker(gst, today)
                BeforeYouSend(tax)
                BasSection(statements, today)
                Costs(tax)
                EquipmentClaims(tax)
                CarTravel(tax)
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
    FactRow("Events", tax.incomeFrom(IncomeType.EVENTS).asMoney())
    FactRow("Lessons", tax.incomeFrom(IncomeType.LESSONS).asMoney())
    if (tax.equipmentIncomeCents != 0L) FactRow("Equipment sold", tax.equipmentIncomeCents.asMoney())
    FactRow(if (tax.hasGst) "Income, without GST" else "Income received", (tax.incomeCents + tax.equipmentIncomeCents).asMoney(), strong = true)
    FactRow("Running costs", (-tax.expensesCents).asMoney())
    FactRow("Car travel", (-tax.carCents).asMoney())
    if (tax.equipmentCents != 0L) FactRow("Harps and equipment", (-tax.equipmentCents).asMoney())
    FactRow("Income less costs", tax.profitCents.asMoney(), strong = true)
}

@Composable
private fun ExportButton(tax: TaxYear, statements: List<Bas>, settings: Settings, today: Long) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var message by remember(tax) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            onClick = {
                working = true
                message = ""
                scope.launch {
                    try {
                        val file = withContext(Dispatchers.IO) { makeExport(context.applicationContext, tax, statements, settings, today) }
                        if (file.length() > EMAIL_LIMIT_BYTES) {
                            message = "This export is ${Formatter.formatShortFileSize(context, file.length())}, which may be too big to email. Saving it to a shared drive will work."
                        }
                        context.shareFile(file, "application/zip", "Tax records ${tax.year.label}")
                    } catch (_: IOException) {
                        message = "The export couldn't be made. Check that this phone has free space, then try again."
                    } finally {
                        working = false
                    }
                }
            },
            Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !working,
        ) {
            if (working) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            Text(if (working) "Preparing the export" else "Send to accountant")
        }
        Note(message.ifBlank { "One file with a summary, a spreadsheet and your receipts." })
    }
}

/** Gmail and Outlook refuse attachments from about 20 to 25 MB. */
private const val EMAIL_LIMIT_BYTES = 18_000_000L

private fun makeExport(context: Context, tax: TaxYear, statements: List<Bas>, settings: Settings, today: Long): File {
    val file = context.newShareFile("${settings.businessName.ifBlank { "Harpy" }} tax ${tax.year.label}.zip")
    writeAccountantExport(file, tax, statements, settings, today, { Receipts.file(context, it) }) { summaryPdf(context, it) }
    return file
}

@Composable
private fun HarpyScope.BeforeYouSend(tax: TaxYear) {
    val detail = "Add a photo while you can still find it"
    if (tax.expensesWithoutReceipt > 0) {
        ListRow(count(tax.expensesWithoutReceipt, "expense has no receipt", "expenses have no receipt"), detail = detail, string = MaterialTheme.strings.warning, onClick = { go(Routes.EXPENSES) })
    }
    if (tax.equipmentWithoutReceipt > 0) {
        ListRow(count(tax.equipmentWithoutReceipt, "equipment purchase has no receipt", "equipment purchases have no receipt"), detail = detail, string = MaterialTheme.strings.warning, onClick = { go(Routes.EQUIPMENT) })
    }
}

@Composable
private fun HarpyScope.Costs(tax: TaxYear) {
    if (tax.expenses.isEmpty()) return
    SectionTitle("Running costs") { TextButton(onClick = { go(Routes.EXPENSES) }) { Text("Expenses") } }
    Panel {
        tax.categories.forEach { FactRow(it.category.label, it.netCents.asMoney()) }
        FactRow("Total", tax.expensesCents.asMoney(), strong = true)
        Note(if (tax.gstPaidCents == 0L) "The business-use part of each expense." else "The business-use part of each expense, less GST you can claim.")
    }
}

@Composable
private fun HarpyScope.CarTravel(tax: TaxYear) {
    val rate = tax.carRate
    var editing by rememberSaveable(tax.year.endYear) { mutableStateOf(false) }
    SectionTitle("Car travel") { TextButton(onClick = { go(Routes.TRIPS) }) { Text("Trips") } }
    Panel {
        if (tax.cars.isEmpty()) Note("No trips logged for ${tax.year.label}.")
        tax.cars.forEach { car ->
            FactRow(car.describe(), car.claimCents.asMoney())
            if (car.overCap) Note("You can claim up to 5,000 km for each car this way. A logbook may let you claim more.")
        }
        if (!rate.confirmed) Note("Harpy doesn't have the ${tax.year.label} rate, so this is the closest year's. Check the ATO's rate and change it here.", MaterialTheme.strings.warning)
        if (editing) {
            EditCarRate(tax.year, rate) { editing = false }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (rate.isOwn) "Your rate: ${rate.cents}c per km" else "ATO rate: ${rate.cents}c per km",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { editing = true }) { Text("Change rate") }
            }
        }
    }
}

@Composable
private fun HarpyScope.EditCarRate(year: FinancialYear, rate: CarRate, onDone: () -> Unit) {
    var cents by rememberSaveable { mutableIntStateOf(rate.cents) }
    IntField(
        "Rate for ${year.label}", cents, { cents = it }, range = 0..500, suffix = "c per km",
        help = "The ATO sets one rate for each financial year.", error = if (cents == 0) "Enter the rate in cents" else "",
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
        if (rate.isOwn) TextButton(onClick = { write { tax().delete(KmRate(year.endYear, rate.cents)) }; onDone() }) { Text("Use ${atoCarRate(year).cents}c again") }
        TextButton(onClick = onDone) { Text("Cancel") }
        TextButton(onClick = { write { tax().save(KmRate(year.endYear, cents)) }; onDone() }, enabled = cents > 0) { Text("Save rate") }
    }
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
    }
}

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
