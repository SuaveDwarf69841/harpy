package app.harpy.feature.tax

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.feature.expenses.GapItem
import app.harpy.feature.expenses.PurchaseGap
import app.harpy.feature.expenses.ReceiptRow
import app.harpy.feature.expenses.abnOf
import app.harpy.feature.expenses.abnOn
import app.harpy.feature.expenses.gapsAfter
import app.harpy.feature.expenses.purchasesWith
import app.harpy.ui.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Other income, supplier details, the return's own lines and the checklist. */
class YearEndTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private val year = FinancialYear(2026)
    private val may = day(2026, 5, 10)
    private val august = day(2026, 8, 10)

    private fun HarpyData.checks(today: Long = august, backedUpOn: Long? = null) = yearChecks(year, today, 720, backedUpOn)
    private fun List<Check>.titled(start: String) = single { it.title.startsWith(start) }

    @Test fun otherIncomeCountsEverywhere() {
        val data = HarpyData(
            settings = Settings(gstRegistered = true),
            clients = listOf(Client(1, "Ana")),
            invoices = listOf(Invoice(1, clientId = 1, issueDate = may, dueDate = may, status = DocumentStatus.SENT, includesGst = true)), invoiceLines = listOf(InvoiceLine(1, 1, unitCents = 110_000)),
            payments = listOf(Payment(1, 1, may, 110_000)),
            otherIncome = listOf(OtherIncome(1, may, OtherIncomeKind.TIPS, "Garden party", 5_000), OtherIncome(2, may + 1, OtherIncomeKind.ROYALTIES, "Royalty agency", 11_000, 1_000)),
        )
        val tax = data.taxYear(year)
        assertEquals(listOf("Events" to 100_000L, "Lessons" to 0L, "Tips" to 5_000L, "Royalties" to 10_000L), tax.sources.map { it.source to it.netCents })
        assertEquals(115_000L, tax.incomeCents)
        assertEquals(11_000L, tax.gstCollectedCents)
        assertEquals(126_000L, tax.receivedCents)
        val bas = data.basQuarters(year, august).single { may in it.quarter.firstDay..it.quarter.lastDay }
        assertEquals(126_000L to 11_000L, bas.salesCents to bas.gstOnSalesCents)
    }

    @Test fun returnLinesAddUpToTheSameResult() {
        listOf(false, true).forEach { registered ->
            val data = TaxSample.create(may, registered).let { it.copy(otherIncome = listOf(OtherIncome(1, may, amountCents = 4_321)), homeHours = listOf(HomeHours(1, may, 95))) }
            val tax = data.taxYear(year)
            val lines = tax.returnLines()
            assertEquals(tax.profitCents, lines.resultCents)
            assertEquals(tax.incomeCents + tax.equipmentIncomeCents, lines.income.sumOf { it.cents })
            assertEquals(listOf("M", "N", "O", "P"), lines.costs.map { it.letter })
            assertEquals(listOf("Strings"), lines.costs.single { it.letter == "O" }.parts.map { it.label })
        }
        assertTrue(HarpyData().taxYear(year).returnLines().costs.isEmpty())
    }

    @Test fun whatAPurchaseIsMissing() {
        val abn = "51 824 753 556"
        val data = HarpyData(
            expenses = listOf(
                Expense(1, may, "Strings Direct", amountCents = 11_000, gstCents = 1_000, supplierAbn = abn, receiptFile = "a.jpg"),
                Expense(2, may, "Strings Direct", amountCents = 11_000, gstCents = 1_000, receiptFile = "b.jpg"),
                Expense(3, may + 1, "", amountCents = 8_250, gstCents = 750),
                Expense(4, may + 2, "Insurance", amountCents = 90_000, receiptFile = "c.jpg"),
                Expense(5, august, "Next year", amountCents = 90_000),
            ),
            equipment = listOf(Equipment(1, name = "Amp", supplier = "Sound shop", boughtDate = may + 1, amountCents = 60_000, gstCents = 5_454)),
        )
        fun gaps(gap: PurchaseGap) = data.purchasesWith(gap, year).map { it.isEquipment to it.id }
        assertEquals(listOf(false to 3L, true to 1L), gaps(PurchaseGap.RECEIPT))
        assertEquals(listOf(false to 3L), gaps(PurchaseGap.SUPPLIER))
        assertEquals("$82.50 is still allowed without one", listOf(false to 2L, true to 1L), gaps(PurchaseGap.ABN))
        assertEquals(listOf(GapItem(may + 1, true, 1)), data.gapsAfter(GapItem(may, false, 2), PurchaseGap.ABN))
        assertEquals(abn, data.abnOf(" strings direct"))
        assertEquals("", data.abnOf("Insurance"))
        assertEquals("", data.abnOf(""))
    }

    @Test fun theSellersAbnIsReadFromAReceipt() {
        fun read(vararg text: String) = abnOn(text.map { ReceiptRow(it, 20f) }, own = "53 004 085 616")
        assertEquals("51824753556", read("WATTLE AUDIO", "ABN 51 824 753 556", "TOTAL 20.00"))
        assertEquals("51824753556", read("A.B.N: 51824753556"))
        assertEquals("the harpist's own is on it too", "51824753556", read("Bill to Willow Harp ABN 53 004 085 616", "Tax invoice ABN: 51 824 753 556"))
        assertEquals(null, read("ABN 51 824 753 557"))
        assertEquals(null, read("Ph 51 824 753 556"))
    }

    @Test fun anEmptyYearAsksForLittle() {
        val checks = HarpyData().checks()
        assertEquals(listOf("Check your bank statement", "Make a backup"), checks.filter { it.state == CheckState.TO_DO }.map { it.title })
        assertEquals("a year that isn't over needs no backup yet", listOf("Check your bank statement"), HarpyData().checks(today = may).filter { it.state == CheckState.TO_DO }.map { it.title })
    }

    @Test fun theRulesForPerformersArePointedOut() {
        fun notes(earned: Long, spent: Long) = HarpyData(otherIncome = listOf(OtherIncome(1, may, amountCents = earned)), expenses = listOf(Expense(1, may, "Strings Direct", amountCents = spent)))
            .checks().filter { it.route == Routes.TAX }.map { it.state to it.title }
        assertEquals(listOf(CheckState.NOTE to "Ask about income averaging"), notes(300_000, 49_999))
        assertEquals("$2,500 isn't more than $2,500", emptyList<Any>(), notes(300_000, 50_000))
        assertEquals(listOf(CheckState.NOTE to "This year made a loss"), notes(10_000, 10_001))
    }

    @Test fun eachLineSaysWhatIsLeft() {
        val data = HarpyData(
            clients = listOf(Client(1, "Ana")),
            bookings = listOf(
                Booking(1, "Gala", BookingType.EVENT, clientId = 1, date = may, returnKmTenths = 200, travelMinutes = 20),
                Booking(2, "", BookingType.LESSON, clientId = 1, date = may, startMinute = 600, endMinute = 660),
                Booking(3, "Enquiry", BookingType.EVENT, BookingStatus.ENQUIRY, 1, may),
            ),
            invoices = listOf(Invoice(1, clientId = 1, issueDate = may, dueDate = may, status = DocumentStatus.SENT)), invoiceLines = listOf(InvoiceLine(1, 1, unitCents = 50_000)),
            expenses = listOf(Expense(1, may, "Strings Direct", amountCents = 5_000)),
            bankLines = listOf(BankLine(1, may, "STRINGS", -5_000)),
        )
        val checks = data.checks()
        assertEquals("Gala", checks.titled("1 job has no invoice").detail)
        assertEquals(CheckState.NOTE, checks.titled("1 invoice isn't paid yet").state)
        assertEquals(Routes.editExpense(1, fix = "RECEIPT"), checks.titled("1 purchase has no receipt photo").route)
        assertEquals(CheckState.TO_DO, checks.titled("1 booking has no trip").state)
        assertEquals("1 hr of teaching you may be able to claim for.", checks.titled("1 lesson at home isn't counted").detail)
        assertEquals("It's checked up to 10 May 2026.", checks.titled("Add the rest of your bank statement").detail)
        assertEquals(Routes.LESSONS_TO_BILL, checks.titled("1 lesson has no invoice").route)
        assertEquals(7, checks.toDo())

        assertTrue("one played for free needs no invoice", data.copy(bookings = data.bookings.map { it.copy(noCharge = true) }).checks().none { "invoice" in it.title && it.state == CheckState.TO_DO })
        val monthly = data.copy(invoiceBookings = listOf(InvoiceBooking(1, 1), InvoiceBooking(1, 2)))
        assertTrue("nor does one that is billed with others", monthly.checks().none { "no invoice" in it.title })
        val claimsAnotherWay = data.copy(taxYearDetails = listOf(TaxYearDetails(2026, claimHomeHours = false)))
        assertTrue("lessons at home don't matter then", claimsAnotherWay.checks().none { "lesson at home" in it.title })
    }

    @Test fun payingOtherMusiciansHasItsOwnLine() {
        val lines = HarpyData(expenses = listOf(Expense(1, may, "Flute duo", ExpenseCategory.MUSICIANS, 30_000), Expense(2, may, "Web", ExpenseCategory.ADMIN, 1_000))).taxYear(year).returnLines()
        assertEquals(listOf("F" to 30_000L, "P" to 1_000L), lines.costs.map { it.letter to it.cents })
    }

    @Test fun aTidyYearIsAllDone() {
        val data = HarpyData(
            clients = listOf(Client(1, "Ana")),
            bookings = listOf(Booking(1, "Gala", BookingType.EVENT, BookingStatus.COMPLETED, 1, may, returnKmTenths = 200)),
            invoices = listOf(Invoice(1, clientId = 1, bookingId = 1, issueDate = may, dueDate = may, status = DocumentStatus.SENT)), invoiceLines = listOf(InvoiceLine(1, 1, unitCents = 50_000)),
            payments = listOf(Payment(1, 1, may, 50_000)), expenses = listOf(Expense(1, may, "Strings Direct", amountCents = 5_000, receiptFile = "a.jpg")),
            otherIncome = listOf(OtherIncome(1, day(2025, 7, 12), amountCents = 2_000)),
            trips = listOf(Trip(1, may, kmTenths = 200, bookingId = 1)), homeHours = listOf(HomeHours(1, may, 60)),
            bankLines = listOf(BankLine(1, may, "ANA", 50_000), BankLine(2, may, "STRINGS", -5_000), BankLine(3, day(2026, 6, 29), "FOOD", -900, BankLineAnswer.NOT_BUSINESS)),
        )
        val checks = data.checks(backedUpOn = august - 1)
        assertEquals(checks.joinToString("\n") { "${it.state} ${it.title}" }, 0, checks.toDo())
        assertTrue(checks.all { it.state == CheckState.DONE })

        val movedIn = data.copy(otherIncome = emptyList())
        val missing = movedIn.checks().titled("Part of the year may be missing")
        assertEquals("The first sale in Harpy is on 10 May 2026. If you earned anything from 1 July until then, add it here. One total for each month is enough.", missing.detail)
        assertEquals(CheckState.NOTE to Routes.inYear(Routes.OTHER_INCOME, 2026), missing.state to missing.route)
        assertTrue("the year after is whole", movedIn.yearChecks(FinancialYear(2027), august, 720, null).none { it.title == missing.title })
        assertTrue("nothing to go by yet", HarpyData().checks().none { it.title == missing.title })
    }
}
