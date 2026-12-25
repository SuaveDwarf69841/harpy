package app.harpy.feature.tax

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.domain.percentOf
import app.harpy.feature.expenses.PurchaseGap
import app.harpy.feature.expenses.purchasesWith
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipInputStream
import kotlin.math.roundToLong

/**
 * Makes up a lot of businesses and checks that every place a figure is shown comes to the same
 * amount: the Tax screen, the activity statements, the tax return lines and the accountant's file.
 */
class TaxAgreementTest {
    private val today = LocalDate.of(2026, 12, 24).toEpochDay()
    private val years = (2024..2027).map(::FinancialYear)

    /** Runs [check] on every made-up business in every year, naming the one that goes wrong. */
    private fun everywhere(check: (data: HarpyData, year: FinancialYear, where: String) -> Unit) =
        (1..150).forEach { seed -> madeUpBusiness(seed, today, years).let { data -> years.forEach { check(data, it, "business $seed in ${it.label}") } } }

    @Test fun theProfitIsWhatTheRecordsSay() = everywhere { data, year, where ->
        val tax = data.taxYear(year)
        val received = data.payments.filter { it.date in year }.sumOf { it.amountCents } + data.otherIncome.filter { it.date in year }.sumOf { it.amountCents }
        assertEquals(where, received, tax.receivedCents)
        val minutes = data.homeHours.filter { it.date in year }.sumOf { it.minutes }
        val claimed = data.detailsFor(year).claimHomeHours
        val rate = data.detailsFor(year).homeRateCents ?: if (year.endYear <= 2024) 67 else 70
        val home = if (claimed) (minutes * rate / 60.0).roundToLong() else 0
        val running = data.expenses.filter { it.date in year && !(claimed && minutes > 0 && it.category == ExpenseCategory.PHONE) }.sumOf { percentOf(it.amountCents, it.businessPercent) - it.gstCents }
        val km = data.trips.filter { it.date in year }.groupBy { it.car.trim().lowercase() }.values.map { car -> minOf(car.sumOf { it.kmTenths }, 50_000L) }
        val perKm = data.kmRates.firstOrNull { it.financialYear == year.endYear }?.cents ?: mapOf(2024 to 85, 2025 to 88, 2026 to 88, 2027 to 91).getValue(year.endYear)
        val car = km.sumOf { (it * perKm / 10.0).roundToLong() }
        val gear = data.depreciation(year)
        assertEquals(where, tax.receivedCents - tax.income.sumOf { it.gstCents } + gear.incomeCents - running - car - home - gear.claimCents, tax.profitCents)
    }

    @Test fun creditThatMovedIsNotCountedAgain() = everywhere { data, year, where ->
        val (tax, without) = data.taxYear(year) to data.copy(payments = data.payments.filter { it.creditInvoiceId == null }).taxYear(year)
        assertEquals(where, without.receivedCents, tax.receivedCents)
        // GST follows the invoice that the money ends up on, so it only stays the same when nothing has any.
        if (data.invoices.none { it.includesGst }) assertEquals(where, without.profitCents, tax.profitCents)
    }

    @Test fun theReturnTheSummaryAndTheScreenAgree() = everywhere { data, year, where ->
        val tax = data.taxYear(year)
        val lines = tax.returnLines()
        assertEquals(where, tax.profitCents, lines.resultCents)
        val sections = tax.document(data.settings, today).sections
        sections.filter { it.lines.size > 1 }.forEach { section -> assertEquals("$where, ${section.title}", section.lines.last().cents, section.lines.dropLast(1).sumOf { if (it.label == "GST on purchases") -it.cents else it.cents }) }
        val totals = sections.associate { it.title to it.lines.last().cents }
        val costs = (totals - setOf("Income", "Result", "GST")).values.sum()
        assertEquals(where, tax.profitCents, totals.getValue("Income") - costs)
        assertEquals(where, tax.profitCents, totals.getValue("Result"))
        assertEquals(where, tax.withoutReceipt, data.purchasesWith(PurchaseGap.RECEIPT, year).size)
    }

    @Test fun theStatementsCoverAllTheGst() = everywhere { data, year, where ->
        val tax = data.taxYear(year)
        val statements = data.basQuarters(year, today)
        assertEquals(where, tax.gstCollectedCents, statements.sumOf { it.gstOnSalesCents })
        assertEquals(where, tax.gstPaidCents, statements.sumOf { it.gstOnPurchasesCents })
        val sales = statements.sumOf { bas -> tax.income.filter { it.date in bas.quarter }.sumOf { it.amountCents } + tax.sold.filter { it.soldDate!! in bas.quarter }.sumOf { it.soldCents } }
        assertEquals(where, sales, statements.sumOf { it.salesCents })
    }

    /** Whatever goes in has to come out as a claim or a sale, or still be there at the end. */
    @Test fun noValueOfAHarpIsLostOrClaimedTwice() = everywhere { data, year, where ->
        val now = data.depreciation(year).items
        assertEquals(where, now.sumOf { it.closingCents }, now.sumOf { it.openingCents + it.addedCents - it.soldForCents - it.claimCents + it.incomeCents })
        if (year == years.last()) return@everywhere
        val next = data.depreciation(FinancialYear(year.endYear + 1)).items.associateBy { it.item.id }
        now.filter { it.closingCents != 0L }.forEach { assertEquals("$where, ${it.item.name}", it.closingCents, next[it.item.id]?.openingCents) }
    }

    @Test fun everyColumnInTheSpreadsheetAddsUp() = everywhere { data, year, where ->
        val file = File.createTempFile("export", ".zip")
        val tax = data.taxYear(year)
        writeAccountantExport(file, tax, data.basQuarters(year, today), data.settings, today, { File("none", it) }) { TaxPdf(ByteArray(0)) }
        val book = ZipInputStream(file.inputStream()).use { zip -> generateSequence { zip.nextEntry }.first { it.name.endsWith(".xlsx") }; zip.readBytes() }
        file.delete()
        val parts = ZipInputStream(book.inputStream()).use { zip -> generateSequence { zip.nextEntry }.map { it.name to zip.readBytes().decodeToString() }.toMap() }
        val names = Regex("<sheet name=\"([^\"]+)\"").findAll(parts.getValue("xl/workbook.xml")).map { it.groupValues[1] }.toList()
        val totals = names.flatMapIndexed { i, name -> columnTotals("$where, $name", parts.getValue("xl/worksheets/sheet${i + 1}.xml")).map { (column, value) -> "$name $column" to value } }.toMap()
        assertEquals(where, tax.incomeCents, totals["Income H"] ?: 0L)
        assertEquals(where, tax.expensesCents, totals["Running costs G"] ?: 0L)
        assertEquals(where, tax.equipmentCents, totals["Equipment J"] ?: 0L)
    }

    /** What is behind each statement comes to its three figures, before the cents are left off. */
    @Test fun aQuartersListsAddUpToItsStatement() = everywhere { data, year, where ->
        val tax = data.taxYear(year)
        data.basQuarters(year, today).forEach { bas ->
            val quarter = QuarterRecords(tax, bas)
            val received = quarter.received().rows.drop(1).dropLast(1)
            val paid = quarter.paid(FiledReceipts((quarter.expenses.map(::purchaseOf) + quarter.bought.map(::purchaseOf)), { File("none", it) }, inPdf = true)).rows.drop(1).dropLast(1)
            assertEquals(where, bas.salesCents, received.sumOf { (it[5] as Cell.Money).cents })
            assertEquals(where, bas.gstOnSalesCents, received.sumOf { (it[6] as Cell.Money).cents })
            assertEquals(where, bas.gstOnPurchasesCents, paid.sumOf { (it[5] as Cell.Money).cents })
            quarter.document(data.settings, today).sections.drop(1).forEach { section ->
                assertEquals("$where, ${section.title}", section.lines.last().cents, section.lines.dropLast(1).sumOf { it.cents })
            }
        }
    }

    /** Checks each total against the cells its formula covers, and returns them in cents. */
    private fun columnTotals(where: String, sheet: String): Map<String, Long> {
        val cells = Regex("""<c r="([A-Z]+)(\d+)" s="\d+">(?:<f>SUM\([A-Z]+(\d+):[A-Z]+(\d+)\)</f>)?<v>([^<]+)</v>""").findAll(sheet).map { it.groupValues }.toList()
        val values = cells.associate { (_, column, row, _, _, value) -> (column to row.toInt()) to value.toDouble() }
        return cells.filter { it[3].isNotEmpty() }.associate { (_, column, _, from, to, value) ->
            val sum = (from.toInt()..to.toInt()).sumOf { values[column to it] ?: 0.0 }
            assertEquals("$where, column $column", value.toDouble(), sum, 0.0001)
            column to (value.toDouble() * 100).roundToLong()
        }
    }

    private operator fun <T> List<T>.component6(): T = get(5)
}
