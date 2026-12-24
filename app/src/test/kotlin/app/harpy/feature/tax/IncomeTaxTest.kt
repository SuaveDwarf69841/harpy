package app.harpy.feature.tax

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class IncomeTaxTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private val year = FinancialYear(2027)
    private val today = day(2026, 12, 24)

    /** Wages get the low income offset but not the small business one, so these show the rates and the levy. */
    @Test fun ratesAndMedicareLevy() {
        fun onWages(dollars: Long, endYear: Int = 2027) = yearlyTax(FinancialYear(endYear), dollars * 100, 0)
        assertEquals(0L, onWages(18_200))
        // The ATO's figures for the tax at each step, plus a levy of 2%.
        assertEquals((4_020 - 325 + 900) * 100L, onWages(45_000))
        assertEquals((31_020 + 2_700) * 100L, onWages(135_000))
        assertEquals((51_370 + 3_800) * 100L, onWages(190_000))
        assertEquals((51_370 + 4_500 + 4_000) * 100L, onWages(200_000))
        assertEquals("16% on the first step the year before", (31_288 + 2_700) * 100L, onWages(135_000, 2026))
        // 15% of $10,800 less $700, then the ATO's own example of the levy phasing in.
        assertEquals(1_620_00L - 700_00 + 98_90, onWages(29_000))
        assertEquals("the low income offset can't go below nothing", 0L, onWages(22_000))
    }

    @Test fun theSmallBusinessOffsetIsOnTheBusinessShareOfTheTax() {
        // Half of $60,000 is from the business: 16% of half the $8,520 tax.
        assertEquals(yearlyTax(year, 60_000_00, 0) - 681_60, yearlyTax(year, 30_000_00, 30_000_00))
        assertEquals("never more than $1,000", yearlyTax(year, 100_000_00, 0) - 1_000_00, yearlyTax(year, 0, 100_000_00))
        assertEquals("a loss earns nothing", yearlyTax(year, 60_000_00, 0), yearlyTax(year, 60_000_00, -5_000_00))
    }

    @Test fun ratesAreOnlyConfirmedForTheYearsBuiltIn() {
        assertTrue(hasTaxRates(year))
        assertFalse(hasTaxRates(FinancialYear(2028)))
        assertEquals("the closest year stands in", yearlyTax(year, 50_000_00, 0), yearlyTax(FinancialYear(2030), 50_000_00, 0))
        assertEquals(yearlyTax(FinancialYear(2025), 50_000_00, 0), yearlyTax(FinancialYear(2020), 50_000_00, 0))
    }

    private fun earning(vararg payments: Payment, gst: Boolean = false, other: Long = 0, paid: Long = 0) = HarpyData(
        settings = Settings(gstRegistered = gst),
        invoices = listOf(Invoice(1, status = DocumentStatus.SENT, clientId = 1, issueDate = 0, dueDate = 0, includesGst = gst)),
        payments = payments.toList(), taxYearDetails = listOf(TaxYearDetails(2027, other, paid), TaxYearDetails(2026, 90_000_00)),
    )

    @Test fun nothingIsSetAsideUnderTheTaxFreeLimit() {
        val aside = earning(Payment(1, 1, day(2026, 8, 1), 10_000_00)).setAside(today)
        assertEquals(0L, aside.totalCents)
        assertEquals(0, aside.nextPercent)
        assertEquals(PaymentShare(0, 0), earning(Payment(1, 1, day(2026, 8, 1), 10_000_00)).let { it.setAsideFrom(it.payments[0], today) })
    }

    @Test fun otherIncomeRaisesTheRateButItsOwnTaxIsLeftOut() {
        val data = earning(Payment(1, 1, day(2026, 8, 1), 10_000_00), other = 60_000_00)
        val aside = data.setAside(today)
        assertEquals(yearlyTax(year, 60_000_00, 10_000_00) - yearlyTax(year, 60_000_00, 0), aside.incomeTaxCents)
        assertTrue("${aside.nextPercent}", aside.nextPercent in 26..32)
        assertEquals("the only payment carries all of it", aside.incomeTaxCents, data.setAsideFrom(data.payments[0], today)!!.taxCents)
    }

    @Test fun instalmentsComeOffAndNeverGoBelowNothing() {
        val payment = Payment(1, 1, day(2026, 8, 1), 60_000_00)
        val owed = earning(payment).setAside(today).totalCents
        assertTrue(owed > 0)
        assertEquals(owed - 1_000_00, earning(payment, paid = 1_000_00).setAside(today).totalCents)
        assertEquals(0L, earning(payment, paid = 50_000_00).setAside(today).totalCents)
        assertEquals(listOf("Nothing more yet", "Nothing yet"), listOf(earning(payment, paid = 50_000_00), earning()).map { it.setAside(today).headline() })
    }

    @Test fun eachPaymentKeepsItsGstUntilTheStatementIsDue() {
        val september = Payment(1, 1, day(2026, 9, 1), 1_100_00)
        val november = Payment(2, 1, day(2026, 11, 5), 2_200_00)
        val data = earning(september, november, gst = true)
        assertEquals("both quarters while the first can still be lodged", 300_00L, data.setAside(day(2026, 10, 28)).gstCents)
        assertEquals(200_00L, data.setAside(today).gstCents)
        assertEquals(PaymentShare(0, 200_00), data.setAsideFrom(november, today))
    }

    @Test fun theAdviceLeavesGstOutOfThePercentage() {
        // 30%, plus 2% Medicare and 1.5% as the low income offset shrinks. The small business offset is already at its most.
        val payment = Payment(1, 1, day(2026, 8, 1), 60_000_00)
        assertEquals("Keep about 34% of your next payment.", earning(payment).setAside(today).nextText(false))
        assertEquals("From your next payment, keep the GST and about 34% of the rest.", earning(payment, gst = true).setAside(today).nextText(true))
        assertEquals("You haven't earned enough this year to owe income tax yet.", earning().setAside(today).nextText(false))
    }

    @Test fun aRefundOrAnotherYearsPaymentKeepsNothing() {
        val data = earning(Payment(1, 1, day(2026, 6, 30), 500_00), Payment(2, 1, day(2026, 7, 9), -100_00))
        assertNull(data.setAsideFrom(data.payments[0], today))
        assertNull(data.setAsideFrom(data.payments[1], today))
        assertEquals(0L, data.setAside(today).totalCents)
    }
}
