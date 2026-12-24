package app.harpy.feature.tax

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DepreciationTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private fun business(vararg items: Equipment, rules: DepreciationRules = DepreciationRules.SMALL_BUSINESS) =
        HarpyData(equipment = items.toList(), settings = Settings(depreciation = rules))

    private fun HarpyData.claims(vararg years: Int) = years.map { depreciation(FinancialYear(it)).claimCents }
    private val dearHarp = Equipment(1, name = "Pedal harp", boughtDate = day(2025, 3, 1), amountCents = 50_000_00)

    @Test fun underTheLimitIsClaimedInTheFirstYear() {
        val data = business(Equipment(1, name = "Lever harp", boughtDate = day(2026, 9, 1), amountCents = 5_500_00, gstCents = 400_00, businessPercent = 80))
        assertEquals("80% of the price, less GST claimed back", listOf(0L, 4_000_00L, 0L), data.claims(2026, 2027, 2028))
        assertEquals(19_999_99L, business(dearHarp.copy(amountCents = 19_999_99)).claims(2025).single())
        assertEquals("$20,000 exactly goes in the pool", 3_000_00L, business(dearHarp.copy(amountCents = 20_000_00)).claims(2025).single())
        assertEquals("the limit is without GST that was claimed back", 19_000_00L, business(dearHarp.copy(amountCents = 20_900_00, gstCents = 1_900_00)).claims(2025).single())
        assertEquals("only the business share goes in the pool", 4_500_00L, business(dearHarp.copy(businessPercent = 60)).claims(2025).single())
        assertEquals("a pool that starts under the limit is claimed at once", 15_000_00L, business(dearHarp.copy(amountCents = 30_000_00, businessPercent = 50)).claims(2025).single())
    }

    @Test fun dearerThingsArePooledUntilThePoolIsSmall() {
        // 50,000, then 42,500, 29,750 and 20,825, and what is left is under $20,000 the year after.
        assertEquals(listOf(7_500_00L, 12_750_00L, 8_925_00L, 6_247_50L, 14_577_50L, 0L), business(dearHarp).claims(2025, 2026, 2027, 2028, 2029, 2030))
        assertEquals(50_000_00L, business(dearHarp).claims(2025, 2026, 2027, 2028, 2029).sum())
    }

    @Test fun carriesOnFromTheAccountantsFigure() {
        val harp = dearHarp.copy(boughtDate = day(2019, 1, 1), lastValueCents = 30_000_00, lastValueYear = 2026)
        assertEquals(listOf(0L, 9_000_00L, 6_300_00L, 14_700_00L), business(harp).claims(2026, 2027, 2028, 2029))
        assertTrue("claimed in full already", business(harp.copy(lastValueCents = 0)).depreciation(FinancialYear(2027)).let { it.claimCents == 0L && it.toFillIn.isEmpty() })
    }

    @Test fun gearFromBeforeTheLimitNeedsItsLastValue() {
        val old = business(dearHarp.copy(boughtDate = day(2023, 6, 30)))
        assertEquals(Missing.LAST_VALUE, old.depreciation(FinancialYear(2027)).items.single().missing)
        assertEquals(listOf(0L), old.claims(2027))
        assertNull(business(dearHarp.copy(boughtDate = day(2023, 7, 1))).depreciation(FinancialYear(2027)).items.single().missing)
        assertNull("bought earlier but first used for work later", business(dearHarp.copy(boughtDate = day(2020, 1, 1), businessFrom = day(2024, 8, 1), lifeYears = 20)).depreciation(FinancialYear(2027)).items.single().missing)
    }

    @Test fun privateUseFirstLowersWhatIsLeftToClaim() {
        val harp = dearHarp.copy(boughtDate = day(2024, 7, 1), amountCents = 10_000_00, lifeYears = 10, businessFrom = day(2026, 7, 1))
        // Two years at 10% of the price, or at 20% of what is left.
        assertEquals(listOf(0L, 1_000_00L), business(harp, rules = DepreciationRules.PRIME_COST).claims(2026, 2027))
        assertEquals(8_000_00L, business(harp, rules = DepreciationRules.PRIME_COST).depreciation(FinancialYear(2027)).items.single().addedCents)
        assertEquals(listOf(0L, 1_280_00L), business(harp, rules = DepreciationRules.DIMINISHING).claims(2026, 2027))
        assertEquals("written off, but only what was left", listOf(0L, 6_400_00L), business(harp).claims(2026, 2027))
        assertEquals("15% of the $32,000 left", 4_800_00L, business(harp.copy(amountCents = 50_000_00)).claims(2027).single())
        // Business use from 1 January is 181 days, on the value at the start of that financial year.
        val midYear = harp.copy(businessFrom = day(2027, 1, 1))
        assertEquals(495_89L, business(midYear, rules = DepreciationRules.PRIME_COST).claims(2027).single())
        assertEquals(634_74L, business(midYear, rules = DepreciationRules.DIMINISHING).claims(2027).single())
        val unknown = business(harp.copy(lifeYears = null)).depreciation(FinancialYear(2027))
        assertEquals(listOf(Missing.LIFE), unknown.items.map { it.missing })
        assertEquals("used for work from the day it was bought", null, business(harp.copy(lifeYears = null, businessFrom = harp.boughtDate)).depreciation(FinancialYear(2025)).items.single().missing)
    }

    @Test fun sellingSomethingWrittenOffIsIncome() {
        val data = business(Equipment(1, name = "Amp", boughtDate = day(2025, 9, 1), amountCents = 800_00, businessPercent = 50, soldDate = day(2026, 11, 1), soldCents = 330_00, soldGstCents = 30_00))
        assertEquals(listOf(400_00L, 0L), data.claims(2026, 2027))
        val sale = data.depreciation(FinancialYear(2027))
        assertEquals("half of the price without GST", 150_00L, sale.incomeCents)
        assertEquals(150_00L, data.taxYear(FinancialYear(2027)).profitCents)
        assertTrue("gone the year after", data.depreciation(FinancialYear(2028)).items.isEmpty())
    }

    @Test fun sellingFromThePoolComesOffThePool() {
        val second = Equipment(2, name = "Second harp", boughtDate = day(2025, 4, 1), amountCents = 40_000_00)
        // The pool is 76,500 after the first year. Selling for 30,000 leaves 46,500, and 30% of the opening pool is claimed.
        val sold = business(dearHarp, second.copy(soldDate = day(2026, 1, 1), soldCents = 30_000_00))
        assertEquals(listOf(13_500_00L, 22_950_00L), sold.claims(2025, 2026))
        assertEquals(23_550_00L, sold.depreciation(FinancialYear(2026)).closingCents)
        // Selling the only thing in it for more than is left makes the extra income.
        val gain = business(dearHarp.copy(soldDate = day(2026, 1, 1), soldCents = 45_000_00)).depreciation(FinancialYear(2026))
        assertEquals(listOf(0L, 2_500_00L, 0L), listOf(gain.claimCents, gain.incomeCents, gain.closingCents))
        val loss = business(dearHarp.copy(soldDate = day(2026, 1, 1), soldCents = 40_000_00)).depreciation(FinancialYear(2026))
        assertEquals(listOf(2_500_00L, 0L, 0L), listOf(loss.claimCents, loss.incomeCents, loss.closingCents))
    }

    @Test fun whatIsLeftOfASoldHarpIsStillClaimedLater() {
        val harp = Equipment(1, name = "Grand", boughtDate = day(2024, 8, 1), amountCents = 80_000_00, soldDate = day(2025, 9, 1), soldCents = 10_000_00)
        // 80,000 less 15%, then less the sale and 30% of 68,000, then 30% of 37,600, then the rest, because 26,320 is still over the limit.
        assertEquals(listOf(12_000_00L, 20_400_00, 11_280_00, 7_896_00, 18_424_00, 0), business(harp).claims(2025, 2026, 2027, 2028, 2029, 2030))
        val both = business(harp.copy(soldCents = 75_000_00), Equipment(2, name = "Concert", boughtDate = day(2024, 8, 1), amountCents = 80_000_00))
        assertEquals("a good price lowers the claim for the other one", listOf(24_000_00L, 40_800_00), both.claims(2025, 2026))
        assertEquals(-8_220_00L, both.depreciation(FinancialYear(2027)).items.first { it.item.id == 1L }.claimCents)
        assertEquals("30% of the 20,200 in the whole pool", 6_060_00L, both.claims(2027).single())
    }

    @Test fun primeCostIsEvenAndDiminishingValueStartsHigher() {
        val harp = dearHarp.copy(boughtDate = day(2025, 7, 1), amountCents = 10_000_00, lifeYears = 10)
        assertEquals(listOf(1_000_00L, 1_000_00L), business(harp, rules = DepreciationRules.PRIME_COST).claims(2026, 2027))
        assertEquals(listOf(2_000_00L, 1_600_00L), business(harp, rules = DepreciationRules.DIMINISHING).claims(2026, 2027))
        assertEquals("it never goes past the price", 10_000_00L, business(harp, rules = DepreciationRules.PRIME_COST).claims(*(2026..2040).toList().toIntArray()).sum())
        assertEquals("73 of 365 days", 200_00L, business(harp.copy(boughtDate = day(2026, 4, 19)), rules = DepreciationRules.PRIME_COST).claims(2026).single())
    }

    @Test fun effectiveLifeNeedsALifeAndClaimsSmallThingsAtOnce() {
        val data = business(dearHarp, Equipment(2, name = "Stand", boughtDate = day(2025, 3, 1), amountCents = 100_00, lifeYears = 5), rules = DepreciationRules.PRIME_COST)
        assertEquals(100_00L, data.claims(2025).single())
        assertEquals(listOf("Pedal harp"), data.depreciation(FinancialYear(2025)).toFillIn.map { it.item.name })
    }

    @Test fun effectiveLifeSalesAreSquaredUp() {
        fun sold(cents: Long) = business(
            dearHarp.copy(boughtDate = day(2025, 7, 1), amountCents = 10_000_00, lifeYears = 10, soldDate = day(2026, 6, 30), soldCents = cents), rules = DepreciationRules.PRIME_COST,
        ).depreciation(FinancialYear(2026))
        assertEquals(listOf(3_000_00L, 0L), sold(7_000_00).let { listOf(it.claimCents, it.incomeCents) })
        assertEquals(listOf(1_000_00L, 500_00L), sold(9_500_00).let { listOf(it.claimCents, it.incomeCents) })
    }

    @Test fun borrowedGearHasNoClaim() {
        assertTrue(business(Equipment(1, name = "Borrowed harp"), Equipment(2, name = "Free", boughtDate = day(2026, 8, 1))).depreciation(FinancialYear(2027)).items.isEmpty())
    }

    @Test fun yearsWithAClaimAreListed() {
        assertEquals(listOf(2027, 2026, 2025), business(dearHarp).taxYears(day(2026, 12, 24)).map { it.endYear })
        assertEquals(listOf(2027), business(dearHarp.copy(boughtDate = null)).taxYears(day(2026, 12, 24)).map { it.endYear })
    }
}
