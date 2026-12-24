package app.harpy.feature.tax

import app.harpy.data.IncomeType
import app.harpy.data.Settings
import app.harpy.domain.asLongDate
import app.harpy.domain.tenthsText
import app.harpy.domain.toDate
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/*
 * One zip for the accountant: the year on a page as a PDF, every record as a spreadsheet, and the
 * receipt photos, named so each one can be matched to its row.
 */

data class SummaryLine(val label: String, val cents: Long, val total: Boolean = false)
data class SummarySection(val title: String, val lines: List<SummaryLine>, val note: String = "")

/** What the PDF and the first sheet both show. */
data class SummaryDocument(val title: String, val business: List<String>, val sections: List<SummarySection>, val notes: List<String>)

private class ExportExpense(val entry: ExpenseEntry, val photo: File?, val photoName: String)

/**
 * Writes the zip to [target]. [receiptFile] finds a photo from the name saved with the expense, and
 * [renderPdf] turns the summary into a PDF.
 */
fun writeAccountantExport(target: File, tax: TaxYear, settings: Settings, today: Long, receiptFile: (String) -> File, renderPdf: (SummaryDocument) -> ByteArray) {
    val label = tax.year.label
    var photos = 0
    val expenses = tax.allExpenses.map { entry ->
        val saved = entry.expense.receiptFile ?: return@map ExportExpense(entry, null, "No receipt")
        val photo = receiptFile(File(saved).name)
        if (!photo.isFile) return@map ExportExpense(entry, null, "Photo missing")
        photos++
        val name = listOf("R%03d".format(photos), "${entry.expense.date.toDate()}", safeName(entry.expense.supplier).take(40)).filter { it.isNotBlank() }.joinToString(" ").trim()
        ExportExpense(entry, photo, name + "." + photo.extension.ifBlank { "jpg" })
    }
    val document = tax.document(settings, today, photosMissing = expenses.count { it.photo == null && it.entry.expense.receiptFile != null })
    try {
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            fun add(path: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
            add("Tax summary $label.pdf", renderPdf(document))
            add("Tax records $label.xlsx", workbook(sheets(tax, document, expenses)))
            expenses.forEach { expense ->
                if (expense.photo == null) return@forEach
                zip.putNextEntry(ZipEntry("Receipts/${expense.photoName}"))
                expense.photo.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    } catch (e: IOException) {
        target.delete()
        throw e
    }
}

private fun safeName(text: String): String = text.replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").replace(Regex("\\s+"), " ").trim().trimEnd('.')

fun TaxYear.document(settings: Settings, today: Long, photosMissing: Int = 0): SummaryDocument {
    val sections = buildList {
        add(
            SummarySection(
                "Income",
                listOf(
                    SummaryLine("Events", incomeFrom(IncomeType.EVENTS)), SummaryLine("Lessons", incomeFrom(IncomeType.LESSONS)),
                    SummaryLine("Total income", incomeCents, total = true),
                ),
                "Payments received during the year, on the day they were received." + if (gstCollectedCents != 0L) " GST has been taken out." else "",
            ),
        )
        add(
            SummarySection(
                "Running costs",
                categories.map { SummaryLine(it.category.label, it.netCents) } + SummaryLine("Total running costs", expensesCents, total = true),
                "The business-use part of each expense." + if (gstPaidCents != 0L) " GST that can be claimed has been taken out." else "",
            ),
        )
        add(
            SummarySection(
                "Car travel",
                cars.map { SummaryLine(it.describe(), it.claimCents) } + SummaryLine("Total car travel", carCents, total = true),
                "Cents per kilometre method, for up to 5,000 business km per car. The rate covers fuel, servicing, insurance and depreciation.",
            ),
        )
        add(SummarySection("Result", listOf(SummaryLine("Income less running costs and car travel", profitCents, total = true)), if (equipment.isEmpty()) "" else "Harps and equipment are not taken off here."))
        if (equipment.isNotEmpty()) {
            add(
                SummarySection(
                    "Harps and equipment",
                    equipment.map { SummaryLine(listOf(it.expense.supplier.ifBlank { "Equipment" }, it.expense.date.asLongDate()).joinToString(", "), it.netCents) } +
                        SummaryLine("Total harps and equipment", equipmentCents, total = true),
                    "Kept apart because these may have to be claimed over several years.",
                ),
            )
        }
        if (hasGst) {
            add(
                SummarySection(
                    "GST",
                    listOf(
                        SummaryLine("GST in payments received", gstCollectedCents), SummaryLine("GST claimed on expenses", gstPaidCents),
                        SummaryLine("Difference", gstCollectedCents - gstPaidCents, total = true),
                    ),
                ),
            )
        }
    }
    val notes = buildList {
        if (today in year) add("The year isn't over. These are the records up to ${today.asLongDate()}.")
        if (cars.isNotEmpty() && !carRate.confirmed) add("The car rate of ${carRate.cents}c per km is not confirmed for ${year.label}. Check it with the ATO.")
        if (cars.isNotEmpty() && carRate.isOwn) add("The car rate of ${carRate.cents}c per km was entered by hand.")
        if (withoutReceipt > 0) add("${count(withoutReceipt, "expense has", "expenses have")} no receipt photo. The spreadsheet shows which.")
        if (photosMissing > 0) add("${count(photosMissing, "receipt photo", "receipt photos")} could not be found on the phone. The spreadsheet shows which.")
        add("Prepared with Harpy on ${today.asLongDate()} from the business's own records. It is not tax advice.")
    }
    return SummaryDocument(
        "Tax summary ${year.label}",
        listOf(
            settings.businessName, settings.abn.trim().let { if (it.isEmpty()) "" else "ABN $it" },
            "${year.firstDay.asLongDate()} to ${year.lastDay.asLongDate()}",
        ).filter { it.isNotBlank() },
        sections, notes,
    )
}

/** "Subaru Outback, 615 km at 91c". */
fun CarClaim.describe(): String =
    "$car, " + (if (overCap) "${tenthsText(claimedTenths)} of ${tenthsText(drivenTenths)} km" else "${tenthsText(drivenTenths)} km") + " at ${centsPerKm}c"

fun count(number: Int, one: String, many: String) = "$number ${if (number == 1) one else many}"

private fun sheets(tax: TaxYear, document: SummaryDocument, expenses: List<ExportExpense>): List<Sheet> {
    fun text(value: String, bold: Boolean = false) = Cell.Text(value, bold)
    fun money(cents: Long) = Cell.Money(cents)
    fun total(cents: Long) = Cell.ColumnTotal(Cell.Money(cents, bold = true))

    /** Leaves out the total when there is nothing above it to add up. */
    fun table(name: String, widths: List<Int>, heading: List<String>, rows: List<List<Cell>>, totals: List<Cell>) =
        Sheet(name, widths, listOf(heading.map { text(it) }) + rows + if (rows.isEmpty()) emptyList() else listOf(totals), headingRow = 0)

    val summary = Sheet(
        "Summary", listOf(58, 18),
        buildList {
            add(listOf(text(document.title, bold = true)))
            document.business.forEach { add(listOf(text(it))) }
            document.sections.forEach { section ->
                add(emptyList())
                add(listOf(text(section.title, bold = true)))
                section.lines.forEach { add(listOf(text(it.label, it.total), Cell.Money(it.cents, it.total))) }
                if (section.note.isNotBlank()) add(listOf(text(section.note)))
            }
            add(emptyList())
            add(listOf(text("Notes", bold = true)))
            document.notes.forEach { add(listOf(text(it))) }
        },
    )
    val income = table(
        "Income", listOf(14, 12, 28, 10, 16, 16, 12, 16),
        listOf("Received", "Invoice", "Client", "Type", "Method", "Amount received", "GST", "Income"),
        tax.income.map {
            listOf(
                Cell.Date(it.payment.date), text(it.invoice.number), text(it.clientName), text(it.invoice.incomeType.label), text(it.payment.method),
                money(it.payment.amountCents), money(it.gstCents), money(it.netCents),
            )
        },
        listOf(text("Total", bold = true), Cell.Empty, Cell.Empty, Cell.Empty, Cell.Empty, total(tax.receivedCents), total(tax.gstCollectedCents), total(tax.incomeCents)),
    )
    fun expenseTable(name: String, list: List<ExportExpense>) = table(
        name, listOf(14, 28, 24, 14, 14, 14, 14, 44, 40),
        listOf("Date", "Supplier", "Category", "Amount paid", "Business use", "GST claimed", "Deduction", "Receipt", "Notes"),
        list.map {
            val expense = it.entry.expense
            listOf(
                Cell.Date(expense.date), text(expense.supplier), text(expense.category.label), money(expense.amountCents), Cell.Percent(expense.businessPercent),
                money(expense.gstCents), money(it.entry.netCents), text(it.photoName), text(expense.notes),
            )
        },
        listOf(
            text("Total", bold = true), Cell.Empty, Cell.Empty, total(list.sumOf { it.entry.expense.amountCents }), Cell.Empty,
            total(list.sumOf { it.entry.expense.gstCents }), total(list.sumOf { it.entry.netCents }),
        ),
    )
    val (equipment, running) = expenses.partition { it.entry in tax.equipment }
    val trips = table(
        "Trips", listOf(14, 32, 24, 28, 22, 12),
        listOf("Date", "Purpose", "From", "To", "Car", "Km"),
        tax.trips.map { listOf(Cell.Date(it.date), text(it.purpose), text(it.fromPlace), text(it.toPlace), text(it.car), Cell.Number(it.kmTenths / 10.0)) },
        listOf(text("Total", bold = true), Cell.Empty, Cell.Empty, Cell.Empty, Cell.Empty, Cell.ColumnTotal(Cell.Number(tax.trips.sumOf { it.kmTenths } / 10.0, bold = true))),
    )
    return listOfNotNull(summary, income, expenseTable("Running costs", running), if (equipment.isEmpty()) null else expenseTable("Equipment", equipment), trips)
}
