package app.harpy.feature.tax

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.domain.gstIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TaxSumsTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private val year = FinancialYear(2027)

    @Test fun incomeIsCountedWhenPaidAndSplitByType() {
        val data = HarpyData(
            invoices = listOf(
                Invoice(1, status = DocumentStatus.SENT, clientId = 1, issueDate = day(2026, 6, 1), dueDate = 0),
                Invoice(2, status = DocumentStatus.SENT, incomeType = IncomeType.LESSONS, clientId = 1, issueDate = day(2026, 8, 1), dueDate = 0),
            ),
            payments = listOf(
                Payment(1, 1, day(2026, 6, 30), 30_000), // last day of the year before
                Payment(2, 1, day(2026, 7, 1), 70_000),
                Payment(3, 2, day(2027, 6, 30), 5_500),
                Payment(4, 2, day(2027, 7, 1), 5_500), // first day of the year after
            ),
        )
        val tax = data.taxYear(year)
        assertEquals(70_000L, tax.incomeFrom(IncomeType.EVENTS))
        assertEquals(5_500L, tax.incomeFrom(IncomeType.LESSONS))
        assertEquals(75_500L, tax.incomeCents)
        assertEquals(30_000L, data.taxYear(FinancialYear(2026)).incomeCents)
        assertEquals(listOf(2028, 2027, 2026), data.taxYears(day(2026, 12, 24)).map { it.endYear })
    }

    @Test fun gstInPartPaymentsAddsUpToTheInvoice() {
        val invoice = Invoice(1, status = DocumentStatus.SENT, clientId = 1, issueDate = 0, dueDate = 0, includesGst = true)
        // Each third on its own rounds down, so adding them separately would lose a cent.
        val data = HarpyData(
            invoices = listOf(invoice),
            payments = listOf(Payment(1, 1, day(2026, 6, 30), 3_338), Payment(2, 1, day(2026, 7, 1), 3_338), Payment(3, 1, day(2026, 7, 2), 3_338)),
        )
        val all = data.taxYear(FinancialYear(2026)).gstCollectedCents + data.taxYear(year).gstCollectedCents
        assertEquals(gstIn(10_014), all)
        assertTrue(gstIn(3_338) * 3 != gstIn(10_014))
        assertEquals(10_014 - gstIn(10_014), data.taxYear(FinancialYear(2026)).incomeCents + data.taxYear(year).incomeCents)
    }

    @Test fun onlyTheBusinessPartOfAnExpenseCountsAndEquipmentIsApart() {
        val data = HarpyData(
            expenses = listOf(
                Expense(1, day(2026, 9, 1), "Phone", ExpenseCategory.PHONE, 5_500, gstCents = 200, businessPercent = 40),
                Expense(2, day(2026, 9, 2), "Strings", ExpenseCategory.STRINGS, 18_450, receiptFile = "a.jpg"),
                Expense(4, day(2026, 6, 30), "Last year", ExpenseCategory.STRINGS, 99_900),
            ),
            equipment = listOf(Equipment(1, name = "Harp", boughtDate = day(2026, 9, 3), amountCents = 1_500_000)),
        )
        val tax = data.taxYear(year)
        assertEquals(listOf(CategoryTotal(ExpenseCategory.STRINGS, 18_450, 1), CategoryTotal(ExpenseCategory.PHONE, 2_000, 1)), tax.categories)
        assertEquals(20_450L, tax.expensesCents)
        assertEquals(1_500_000L, tax.equipmentCents)
        assertEquals(-1_520_450L, tax.profitCents)
        assertEquals(200L, tax.gstPaidCents)
        assertEquals(2, tax.withoutReceipt)
    }

    @Test fun aRefundTakesItsIncomeAndGstBackOut() {
        val lessons = Invoice(1, status = DocumentStatus.SENT, incomeType = IncomeType.LESSONS, clientId = 1, issueDate = 0, dueDate = 0, includesGst = true)
        val data = HarpyData(
            invoices = listOf(lessons),
            payments = listOf(Payment(1, 1, day(2026, 6, 20), 110_000), Payment(2, 1, day(2026, 8, 3), -33_000)),
        )
        assertEquals(100_000L, data.taxYear(FinancialYear(2026)).incomeCents)
        val tax = data.taxYear(year)
        assertEquals("it counts in the year it was refunded", -30_000L, tax.incomeFrom(IncomeType.LESSONS))
        assertEquals(-3_000L, tax.gstCollectedCents)
    }

    @Test fun carClaimIsCappedForEachCar() {
        val data = HarpyData(
            trips = listOf(
                Trip(1, day(2026, 7, 1), kmTenths = 30_000, car = "Outback"),
                Trip(2, day(2026, 8, 1), kmTenths = 25_000, car = " outback "),
                Trip(3, day(2026, 9, 1), kmTenths = 1_005, car = "Van"),
                Trip(4, day(2026, 6, 30), kmTenths = 9_000, car = "Van"),
            ),
        )
        val claims = data.carClaims(year)
        assertEquals(2, claims.size)
        assertEquals(55_000L, claims[0].drivenTenths)
        assertTrue(claims[0].overCap)
        assertEquals("5,000 km at 91c", 455_000L, claims[0].claimCents)
        assertEquals("100.5 km at 91c is $91.455", 9_146L, claims[1].claimCents)
        assertEquals(464_146L, data.taxYear(year).carCents)
    }

    @Test fun carRates() {
        assertEquals(listOf(85, 88, 88, 91), (2024..2027).map { atoCarRate(FinancialYear(it)).cents })
        assertTrue(atoCarRate(year).confirmed)
        assertFalse("the 2027-28 rate has not been set", atoCarRate(FinancialYear(2028)).confirmed)
        assertEquals(YearRate(93, isOwn = true, confirmed = true), HarpyData(kmRates = listOf(KmRate(2028, 93))).carRate(FinancialYear(2028)))
    }

    @Test fun taxTimeOpensOnTheYearJustEnded() {
        val years = listOf(FinancialYear(2028), FinancialYear(2027))
        assertEquals(2027, startingYear(years, day(2027, 7, 1)).endYear)
        assertEquals(2027, startingYear(years, day(2027, 10, 31)).endYear)
        assertEquals(2028, startingYear(years, day(2027, 11, 1)).endYear)
        assertEquals("nothing recorded last year", 2028, startingYear(years.take(1), day(2027, 8, 1)).endYear)
        assertEquals(2027, startingYear(years, day(2027, 6, 30)).endYear)
    }

    // GST registration

    private val today = day(2026, 12, 24)
    private var nextId = 0L

    private fun business(vararg sales: Pair<Invoice, Long>, bookings: List<Booking> = emptyList(), registered: Boolean = false) = HarpyData(
        settings = Settings(gstRegistered = registered), bookings = bookings,
        invoices = sales.map { it.first }, invoiceLines = sales.mapIndexed { i, (invoice, cents) -> InvoiceLine(i + 1L, invoice.id, "x", 1, cents) },
    )

    private fun invoice(issued: Long, booking: Long? = null, status: DocumentStatus = DocumentStatus.SENT, kind: DocumentKind = DocumentKind.INVOICE, gst: Boolean = false) =
        Invoice(++nextId, kind, "$nextId", status, clientId = 1, bookingId = booking, issueDate = issued, dueDate = issued, includesGst = gst)

    @Test fun turnoverUsesWholeCalendarMonths() {
        val turnover = business(
            invoice(day(2025, 12, 31)) to 1, // twelve months back, too old
            invoice(day(2026, 1, 1)) to 10,
            invoice(day(2026, 12, 31)) to 100, // later this month counts in both
            invoice(day(2027, 1, 1)) to 1_000,
            invoice(day(2027, 11, 30)) to 10_000,
            invoice(day(2027, 12, 1)) to 100_000, // too far ahead
        ).gstTurnover(today)!!
        assertEquals(110L, turnover.pastCents)
        assertEquals(11_100L, turnover.bookedCents)
        assertEquals(GstLevel.CLEAR, turnover.level)
    }

    @Test fun salesCountOnTheDayOfTheWork() {
        val bookings = listOf(
            Booking(1, date = day(2027, 3, 6)), Booking(2, date = day(2027, 4, 3)), Booking(3, date = day(2027, 5, 1)),
            Booking(4, date = day(2027, 6, 5), status = BookingStatus.CANCELLED),
        )
        val turnover = business(
            invoice(today, booking = 1) to 1,
            invoice(today, booking = 1, kind = DocumentKind.QUOTE, status = DocumentStatus.ACCEPTED) to 10, // replaced by the invoice above
            invoice(today, booking = 2, kind = DocumentKind.QUOTE, status = DocumentStatus.ACCEPTED) to 100,
            invoice(today, booking = 2, status = DocumentStatus.DRAFT) to 1_000,
            invoice(today, booking = 3, kind = DocumentKind.QUOTE) to 10_000, // not accepted yet
            invoice(today, booking = 4, kind = DocumentKind.QUOTE, status = DocumentStatus.ACCEPTED) to 100_000,
            invoice(today, status = DocumentStatus.VOID) to 1_000_000,
            bookings = bookings,
        ).gstTurnover(today)!!
        assertEquals(0L, turnover.pastCents)
        assertEquals(101L, turnover.bookedCents)
    }

    @Test fun aQuoteStopsCountingOnceItsInvoiceIsSent() {
        val quote = invoice(today, booking = 1, kind = DocumentKind.QUOTE, status = DocumentStatus.ACCEPTED)
        val bookings = listOf(Booking(1, date = day(2027, 3, 6)))
        assertEquals(10L, business(quote to 10, bookings = bookings).gstTurnover(today)!!.bookedCents)
        val made = invoice(day(2027, 1, 9)).copy(quoteId = quote.id)
        assertEquals(12L, business(quote to 10, made to 12, bookings = bookings).gstTurnover(today)!!.bookedCents)
    }

    @Test fun salesFromBeforeHarpyAreMissed() {
        val wedding = Booking(1, date = day(2027, 2, 13))
        val movedIn = business(invoice(day(2026, 3, 1), booking = 1) to 85_000, invoice(day(2026, 10, 3)) to 60_000, bookings = listOf(wedding))
        assertEquals("a deposit for later says nothing about the months before", day(2026, 10, 3), movedIn.gstTurnover(today)!!.startsOn)
        assertTrue(movedIn.setAside(today).mayMissSales)
        val filledIn = movedIn.copy(otherIncome = listOf(OtherIncome(1, day(2026, 1, 31), amountCents = 300_000)))
        assertNull(filledIn.gstTurnover(today)!!.startsOn)
        assertFalse(filledIn.setAside(today).mayMissSales)
        assertNull("nothing to go by yet", HarpyData().gstTurnover(today)!!.startsOn)
    }

    @Test fun aDepositKeptFromAVoidInvoiceIsStillASale() {
        val void = invoice(day(2026, 8, 1), status = DocumentStatus.VOID)
        val data = business(void to 100_000).copy(payments = listOf(Payment(1, void.id, day(2026, 8, 2), 30_000)))
        assertEquals(30_000L, data.gstTurnover(today)!!.pastCents)
        assertEquals(30_000L, data.taxYear(year).incomeCents)
    }

    @Test fun warnsNearTheThresholdAndGivesADeadlineOnceReached() {
        val near = business(invoice(day(2026, 8, 1)) to 6_000_000).gstTurnover(today)!!
        assertEquals(GstLevel.NEAR, near.level)
        assertEquals("You're $15,000.00 away. Once either total reaches $75,000, you have 21 days to register.", gstAdvice(near, today))

        val reached = business(invoice(day(2026, 8, 1)) to 6_000_000, invoice(day(2026, 12, 14)) to 1_500_000).gstTurnover(today)!!
        assertEquals(GstLevel.REACHED, reached.level)
        assertEquals(day(2026, 12, 14), reached.reachedOn)
        assertEquals("Your sales reached $75,000 on 14 December 2026. Register by 4 January 2027. Then turn on GST in Settings.", gstAdvice(reached, today))
        assertTrue(gstAdvice(reached, day(2027, 1, 5)).contains("ended on 4 January 2027"))

        val under = business(invoice(day(2026, 8, 1)) to 7_499_999).gstTurnover(today)!!
        assertEquals(GstLevel.NEAR, under.level)
    }

    @Test fun reachingItEarlierInTheYearStillCountsAfterOldSalesDropOff() {
        // March 2026 looked back to April 2025, so these two were $80,000 together.
        val turnover = business(invoice(day(2025, 4, 10)) to 4_000_000, invoice(day(2026, 3, 7)) to 4_000_000).gstTurnover(today)!!
        assertEquals(4_000_000L, turnover.pastCents)
        assertEquals(day(2026, 3, 7), turnover.reachedOn)
        assertEquals(GstLevel.REACHED, turnover.level)
    }

    @Test fun bookedWorkAloneCanReachTheThreshold() {
        val turnover = business(invoice(today, booking = 1) to 8_000_000, bookings = listOf(Booking(1, date = day(2027, 5, 1)))).gstTurnover(today)!!
        assertEquals(GstLevel.REACHED, turnover.level)
        assertNull(turnover.reachedOn)
    }

    @Test fun gstIsLeftOutOfTurnoverAndRegisteredBusinessesAreNotTracked() {
        assertEquals(10_000L, business(invoice(today, gst = true) to 11_000).gstTurnover(today)!!.pastCents)
        assertNull(business(invoice(today) to 9_000_000, registered = true).gstTurnover(today))
    }
}
