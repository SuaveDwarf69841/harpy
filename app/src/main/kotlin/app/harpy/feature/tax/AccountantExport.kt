package app.harpy.feature.tax

import app.harpy.data.DepreciationRules
import app.harpy.data.Equipment
import app.harpy.data.Settings
import app.harpy.data.categoryName
import app.harpy.data.kindName
import app.harpy.data.workName
import app.harpy.domain.asDuration
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.deductibleCents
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

/** Where a purchase's receipt is: [photo] goes into the zip as [name], or [name] says why there isn't one. */
private class ExportReceipt(val photo: File?, val name: String)

private data class Purchase(val date: Long, val supplier: String, val receiptFile: String?)

/**
 * Writes the zip to [target]. [receiptFile] finds a photo from the name saved with the expense, and
 * [renderPdf] turns the summary into a PDF.
 */
fun writeAccountantExport(
    target: File, tax: TaxYear, bas: List<Bas>, settings: Settings, today: Long, receiptFile: (String) -> File, renderPdf: (SummaryDocument) -> ByteArray,
) {
    val label = tax.year.label
    val finder = ReceiptFinder(receiptFile)
    val receipts = (tax.expenses.map { Purchase(it.date, it.supplier, it.receiptFile) } + tax.bought.map(::purchaseOf))
        .sortedBy { it.date }.associateWith(finder::find)
    val document = tax.document(settings, today, photosMissing = receipts.count { (purchase, receipt) -> receipt.photo == null && purchase.receiptFile != null })
    try {
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            fun add(path: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
            add("Tax summary $label.pdf", renderPdf(document))
            add("Tax records $label.xlsx", workbook(sheets(tax, bas, document) { receipts.getValue(it).name }))
            receipts.values.forEach { receipt ->
                if (receipt.photo == null) return@forEach
                zip.putNextEntry(ZipEntry("Receipts/${receipt.name}"))
                receipt.photo.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    } catch (e: IOException) {
        target.delete()
        throw e
    }
}

private fun purchaseOf(item: Equipment) = Purchase(item.boughtDate!!, item.supplier.ifBlank { item.name }, item.receiptFile)

/** Numbers the photos it finds, so each can be matched to its row. */
private class ReceiptFinder(private val receiptFile: (String) -> File) {
    private var found = 0

    fun find(purchase: Purchase): ExportReceipt {
        val saved = purchase.receiptFile ?: return ExportReceipt(null, "No receipt")
        val photo = receiptFile(File(saved).name)
        if (!photo.isFile) return ExportReceipt(null, "Photo missing")
        found++
        val name = listOf("R%03d".format(found), "${purchase.date.toDate()}", safeName(purchase.supplier).take(40)).filter { it.isNotBlank() }.joinToString(" ").trim()
        return ExportReceipt(photo, name + "." + photo.extension.ifBlank { "jpg" })
    }
}

private fun safeName(text: String): String = text.replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").replace(Regex("\\s+"), " ").trim().trimEnd('.')

fun TaxYear.document(settings: Settings, today: Long, photosMissing: Int = 0): SummaryDocument {
    val sections = buildList {
        add(
            SummarySection(
                "Income",
                sources.map { SummaryLine(it.source, it.netCents) } + listOfNotNull(
                    SummaryLine("Equipment sold", equipmentIncomeCents).takeIf { equipmentIncomeCents != 0L },
                    SummaryLine("Total income", incomeCents + equipmentIncomeCents, total = true),
                ),
                "Payments received during the year, on the day they were received, less refunds." + if (gstCollectedCents != 0L) " GST has been taken out." else "",
            ),
        )
        add(
            SummarySection(
                "Running costs",
                categories.map { SummaryLine(it.name, it.netCents) } + SummaryLine("Total running costs", expensesCents, total = true),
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
        if (home.minutes > 0) {
            add(
                SummarySection(
                    "Working at home",
                    if (home.isClaimed) listOf(SummaryLine("${home.minutes.asDuration()} at ${home.rate.cents}c an hour", homeCents, total = true))
                    else listOf(SummaryLine("${home.minutes.asDuration()}, not claimed by the hour", 0)),
                    if (home.isClaimed) "The ATO's fixed rate, which covers power, internet, phone, stationery and computer supplies. The Home hours sheet lists each day."
                    else "The hours are on the Home hours sheet, in case the real costs are worked out instead.",
                ),
            )
        }
        if (depreciation.items.isNotEmpty()) {
            add(
                SummarySection(
                    "Harps and equipment",
                    depreciation.items.filter { it.claimCents != 0L }.map { SummaryLine(it.item.name.ifBlank { it.item.kindName }, it.claimCents) } +
                        SummaryLine("Total claim for equipment", equipmentCents, total = true),
                    "Estimated with ${depreciation.rules.phrase}. The Equipment sheet shows each item's value.",
                ),
            )
        }
        add(SummarySection("Result", listOf(SummaryLine("Income less costs", profitCents, total = true)), "Total income less every cost above."))
        if (hasGst) {
            add(
                SummarySection(
                    "GST",
                    listOf(
                        SummaryLine("GST on sales", gstCollectedCents), SummaryLine("GST on purchases", gstPaidCents),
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
        if (homeCents > 0 && !home.rate.confirmed) add("The home hourly rate of ${home.rate.cents}c is not confirmed for ${year.label}. Check it with the ATO.")
        if (homeCents > 0 && home.rate.isOwn) add("The home hourly rate of ${home.rate.cents}c was entered by hand.")
        if (coveredExpenses.isNotEmpty()) add("${coveredExpenses.sumOf { it.deductibleCents }.asMoney()} of phone and internet is left out of the running costs, because the home hourly rate covers it.")
        depreciation.toFillIn.forEach { add("${it.item.name.ifBlank { it.item.kindName }} is not claimed here, because ${it.missing!!.reason}.") }
        if (withoutReceipt > 0) add("${count(withoutReceipt, "purchase has", "purchases have")} no receipt photo. The spreadsheet shows which.")
        if (photosMissing > 0) add("${count(photosMissing, "receipt photo", "receipt photos")} could not be found on the phone. The spreadsheet shows which.")
        add("Prepared with Harpy on ${today.asLongDate()} from the business's own records. It is not tax advice.")
    }
    return SummaryDocument(
        "Tax summary ${year.label}",
        listOf(
            listOf(settings.businessName, settings.abn.trim().let { if (it.isEmpty()) "" else "ABN $it" }).filter { it.isNotBlank() }.joinToString(", "),
            "${year.firstDay.asLongDate()} to ${year.lastDay.asLongDate()}",
        ).filter { it.isNotBlank() },
        sections, notes,
    )
}

/** Reads after "Estimated with". */
val DepreciationRules.phrase: String
    get() = when (this) {
        DepreciationRules.SMALL_BUSINESS -> "the small business depreciation rules"
        DepreciationRules.DIMINISHING -> "effective life and the diminishing value method"
        DepreciationRules.PRIME_COST -> "effective life and the prime cost method"
    }

/** Reads after "because". */
val Missing.reason: String
    get() = when (this) {
        Missing.LIFE -> "its effective life isn't filled in"
        Missing.LAST_VALUE -> "it was first used before July 2023 and its value on the last tax return isn't filled in"
    }

/** "Subaru Outback, 615 km at 91c". */
fun CarClaim.describe(): String =
    "$car, " + (if (overCap) "${tenthsText(claimedTenths)} of ${tenthsText(drivenTenths)} km" else "${tenthsText(drivenTenths)} km") + " at ${centsPerKm}c"

fun count(number: Int, one: String, many: String) = "$number ${if (number == 1) one else many}"

private fun sheets(tax: TaxYear, bas: List<Bas>, document: SummaryDocument, receiptName: (Purchase) -> String): List<Sheet> {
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
        "Income", listOf(14, 12, 28, 24, 16, 16, 12, 16, 40),
        listOf("Received", "Invoice", "From", "Type", "Method", "Amount received", "GST", "Income", "Notes"),
        tax.income.map {
            listOf(
                Cell.Date(it.date), text(it.invoice?.number.orEmpty()), text(it.payer), text(it.source), text(it.method),
                money(it.amountCents), money(it.gstCents), money(it.netCents), text(it.other?.notes.orEmpty()),
            )
        },
        listOf(text("Total", bold = true), Cell.Empty, Cell.Empty, Cell.Empty, Cell.Empty, total(tax.receivedCents), total(tax.income.sumOf { it.gstCents }), total(tax.incomeCents)),
    )
    val running = table(
        "Running costs", listOf(14, 28, 24, 14, 14, 14, 14, 44, 40, 18),
        listOf("Date", "Supplier", "Category", "Amount paid", "Business use", "GST claimed", "Deduction", "Receipt", "Notes", "Supplier ABN"),
        tax.expenses.map {
            listOf(
                Cell.Date(it.date), text(it.supplier), text(it.categoryName), money(it.amountCents), Cell.Percent(it.businessPercent),
                money(it.gstCents), money(tax.deductionFor(it)), text(receiptName(Purchase(it.date, it.supplier, it.receiptFile))),
                text(listOf(if (tax.home.covers(it)) "Covered by the home hourly rate." else "", it.notes).filter(String::isNotBlank).joinToString(" ")), text(it.supplierAbn),
            )
        },
        listOf(
            text("Total", bold = true), Cell.Empty, Cell.Empty, total(tax.expenses.sumOf { it.amountCents }), Cell.Empty,
            total(tax.expenses.sumOf { it.gstCents }), total(tax.expensesCents),
        ),
    )
    val claims = tax.depreciation.items
    val equipment = table(
        "Equipment", listOf(30, 24, 14, 14, 14, 14, 16, 14, 14, 14, 16, 16, 44),
        listOf(
            "Item", "Supplier", "Bought", "Price paid", "Business use", "GST claimed", "Value at start", "Added", "Sold for", "Claim", "Added to income", "Value at end", "Receipt",
        ),
        claims.map {
            val item = it.item
            listOf(
                text(item.name.ifBlank { item.kindName }), text(item.supplier), item.boughtDate?.let { day -> Cell.Date(day) } ?: Cell.Empty, money(item.amountCents),
                Cell.Percent(item.businessPercent), money(item.gstCents), money(it.openingCents), money(it.addedCents), money(it.soldForCents), money(it.claimCents),
                money(it.incomeCents), money(it.closingCents),
                text(it.missing?.let { missing -> "Not claimed, because ${missing.reason}" } ?: if (item in tax.bought) receiptName(purchaseOf(item)) else ""),
            )
        },
        listOf(
            text("Total", bold = true), Cell.Empty, Cell.Empty, Cell.Empty, Cell.Empty, Cell.Empty, total(claims.sumOf { it.openingCents }), total(claims.sumOf { it.addedCents }),
            total(claims.sumOf { it.soldForCents }), total(tax.equipmentCents), total(tax.equipmentIncomeCents), total(tax.depreciation.closingCents),
        ),
    )
    val statements = table(
        "BAS", listOf(32, 16, 18, 18, 20, 14),
        listOf("Quarter", "Due", "G1 Total sales", "1A GST on sales", "1B GST on purchases", "To pay"),
        bas.sortedBy { it.quarter.number }.map {
            listOf(text(it.quarter.label), Cell.Date(it.quarter.dueDay), money(it.g1 * 100), money(it.a1 * 100), money(it.b1 * 100), money(it.toPayCents))
        },
        listOf(text("Total", bold = true), Cell.Empty, total(bas.sumOf { it.g1 * 100 }), total(bas.sumOf { it.a1 * 100 }), total(bas.sumOf { it.b1 * 100 }), total(bas.sumOf { it.toPayCents })),
    )
    val trips = table(
        "Trips", listOf(14, 32, 24, 28, 22, 12),
        listOf("Date", "Purpose", "From", "To", "Car", "Km"),
        tax.trips.map { listOf(Cell.Date(it.date), text(it.purpose), text(it.fromPlace), text(it.toPlace), text(it.car), Cell.Number(it.kmTenths / 10.0)) },
        listOf(text("Total", bold = true), Cell.Empty, Cell.Empty, Cell.Empty, Cell.Empty, Cell.ColumnTotal(Cell.Number(tax.trips.sumOf { it.kmTenths } / 10.0, bold = true))),
    )
    val hours = table(
        "Home hours", listOf(14, 24, 12, 40),
        listOf("Date", "Work", "Hours", "Notes"),
        tax.homeHours.filter { it.minutes > 0 }.map { listOf(Cell.Date(it.date), text(it.workName), Cell.Number(it.minutes / 60.0), text(it.notes)) },
        listOf(text("Total", bold = true), Cell.Empty, Cell.ColumnTotal(Cell.Number(tax.home.minutes / 60.0, bold = true))),
    )
    return listOfNotNull(
        summary, returnSheet(tax), income, running, equipment.takeIf { claims.isNotEmpty() }, statements.takeIf { bas.isNotEmpty() }, trips, hours.takeIf { tax.home.minutes > 0 },
    )
}

/** The same totals under the names on the ATO's form, with what each is made up of. */
private fun returnSheet(tax: TaxYear): Sheet {
    val lines = tax.returnLines()
    fun row(line: ReturnLine) = listOf(
        Cell.Text(line.letter), Cell.Text(line.name), Cell.Money(line.cents),
        Cell.Text(line.parts.joinToString("; ") { "${it.label} ${it.cents.asMoney()}" }), Cell.Text(line.note),
    )
    return Sheet(
        "Tax return", listOf(8, 28, 16, 70, 70),
        listOf(listOf("Box", "Name on the form", "Amount", "Made up of", "Notes").map { Cell.Text(it) }) +
            listOf(listOf(Cell.Text("Income", bold = true))) + lines.income.map(::row) +
            listOf(listOf(Cell.Text("Expenses", bold = true))) + lines.costs.map(::row) +
            listOf(
                listOf(Cell.Empty, Cell.Text("Income less costs", bold = true), Cell.Money(lines.resultCents, bold = true), Cell.Text("The same as the Result on the Summary sheet")),
                emptyList(),
                listOf(Cell.Empty, Cell.Text("Item P8 of the Business and professional items schedule. The letters are from the $RETURN_FORM_YEAR form, so check them against this year's.")),
            ),
        headingRow = 0,
    )
}
