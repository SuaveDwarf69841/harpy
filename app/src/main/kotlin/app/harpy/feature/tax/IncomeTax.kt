package app.harpy.feature.tax

import app.harpy.domain.FinancialYear

/*
 * An estimate of a sole trader's income tax, for putting money aside. It covers an Australian
 * resident for the whole year: the ordinary rates, the Medicare levy, and the low income and small
 * business offsets. It leaves out study loans, the Medicare levy surcharge and family thresholds.
 */

/** A rate in percent on every dollar above [above], up to the next one. */
private data class Bracket(val above: Long, val percent: Int)

private fun brackets(lowest: Int) = listOf(Bracket(18_200, lowest), Bracket(45_000, 30), Bracket(135_000, 37), Bracket(190_000, 45))

/** Resident rates set by the ATO, by the year the financial year ends in. Check every July. */
private val RESIDENT_RATES = sortedMapOf(2025 to brackets(16), 2026 to brackets(16), 2027 to brackets(15))

/** Below this income there is no Medicare levy. The 2025-26 figure: each year's is only set the following May. */
private const val MEDICARE_FREE_CENTS = 28_011_00L

private const val SMALL_BUSINESS_OFFSET_PERCENT = 16
private const val SMALL_BUSINESS_OFFSET_MOST = 1_000_00L

fun hasTaxRates(year: FinancialYear): Boolean = year.endYear in RESIDENT_RATES

/**
 * Income tax and Medicare levy for the year on [otherCents], such as wages, plus [businessCents] of
 * profit. A year without its own rates uses the nearest one; see [hasTaxRates].
 */
fun yearlyTax(year: FinancialYear, otherCents: Long, businessCents: Long): Long {
    val taxable = maxOf(0, otherCents) + maxOf(0, businessCents)
    if (taxable == 0L) return 0
    val rates = RESIDENT_RATES[year.endYear] ?: RESIDENT_RATES.getValue(if (year.endYear < RESIDENT_RATES.firstKey()) RESIDENT_RATES.firstKey() else RESIDENT_RATES.lastKey())
    val basic = rates.mapIndexed { i, bracket ->
        val top = rates.getOrNull(i + 1)?.let { it.above * 100 } ?: Long.MAX_VALUE
        maxOf(0, minOf(taxable, top) - bracket.above * 100) * bracket.percent / 100
    }.sum()
    // The offset is on the business's share of the tax.
    val businessShare = maxOf(0, businessCents).toDouble() / taxable
    val smallBusinessOffset = minOf(SMALL_BUSINESS_OFFSET_MOST, (basic * businessShare * SMALL_BUSINESS_OFFSET_PERCENT / 100).toLong())
    return maxOf(0, basic - lowIncomeOffset(taxable) - smallBusinessOffset) + medicareLevy(taxable)
}

/** $700 up to $37,500, then less by 5c a dollar to $45,000 and 1.5c a dollar until it runs out. */
private fun lowIncomeOffset(taxable: Long): Long = when {
    taxable <= 37_500_00 -> 700_00
    taxable <= 45_000_00 -> 700_00 - (taxable - 37_500_00) * 5 / 100
    else -> maxOf(0, 325_00 - (taxable - 45_000_00) * 15 / 1_000)
}

/** 2% of everything, phased in at 10% of the part above the low-income threshold. */
private fun medicareLevy(taxable: Long): Long = minOf(taxable * 2 / 100, maxOf(0, taxable - MEDICARE_FREE_CENTS) * 10 / 100)
