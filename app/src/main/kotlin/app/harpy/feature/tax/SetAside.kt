package app.harpy.feature.tax

import app.harpy.data.HarpyData
import app.harpy.data.Payment
import app.harpy.data.TaxYearDetails
import app.harpy.domain.FinancialYear
import app.harpy.feature.invoices.keptFrom

/*
 * How much of the money coming in to keep for the ATO. The tax is worked out on what the business
 * has made so far this year, on top of any wages, so what is set aside always covers the bill to
 * date. It is an estimate, and every screen that shows it says so.
 */

/**
 * @property incomeTaxCents tax and Medicare levy caused by the business so far this year
 * @property gstCents GST for statements that aren't due yet
 * @property nextPercent how much of the next dollar of profit goes in income tax
 * @property mayMissSales Harpy has none from early in the year, so the harpist may have some to add
 */
data class SetAside(
    val year: FinancialYear,
    val incomeTaxCents: Long,
    val alreadyPaidCents: Long,
    val gstCents: Long,
    val nextPercent: Int,
    val hasRates: Boolean,
    val mayMissSales: Boolean = false,
) {
    val stillToPayCents: Long get() = maxOf(0, incomeTaxCents - alreadyPaidCents)
    val totalCents: Long get() = stillToPayCents + maxOf(0, gstCents)
}

fun HarpyData.detailsFor(year: FinancialYear): TaxYearDetails =
    taxYearDetails.firstOrNull { it.financialYear == year.endYear } ?: TaxYearDetails(year.endYear)

/** Tax on [profitCents] of business profit, over and above the tax on other income. */
private fun HarpyData.taxOnProfit(year: FinancialYear, profitCents: Long): Long {
    val other = detailsFor(year).otherIncomeCents
    return yearlyTax(year, other, profitCents) - yearlyTax(year, other, 0)
}

fun HarpyData.setAside(today: Long): SetAside {
    val year = FinancialYear.of(today)
    val profit = maxOf(0, taxYear(year).profitCents)
    val tax = taxOnProfit(year, profit)
    return SetAside(
        year, tax, detailsFor(year).taxPaidCents,
        gstCents = listOfNotNull(basToLodge(today), if (settings.gstRegistered) bas(Quarter.of(today)) else null).sumOf { it.toPayCents },
        nextPercent = ((taxOnProfit(year, profit + SAMPLE_CENTS) - tax) * 100.0 / SAMPLE_CENTS).let { kotlin.math.ceil(it - 0.01).toInt() },
        hasRates = hasTaxRates(year),
        mayMissSales = startsOn(year.firstDay, today) != null,
    )
}

/** Big enough to smooth out rounding, small enough not to cross into another rate. */
private const val SAMPLE_CENTS = 1_000_00L

/** What to keep from one payment: its GST, and the income tax it adds to this year's bill. */
data class PaymentShare(val taxCents: Long, val gstCents: Long) {
    val totalCents: Long get() = taxCents + gstCents
}

/** Null for a refund, for credit that was counted when it first came in, or for a payment from another financial year. */
fun HarpyData.setAsideFrom(payment: Payment, today: Long): PaymentShare? {
    val year = FinancialYear.of(today)
    if (payment.amountCents <= 0 || payment.creditInvoiceId != null || payment.date !in year) return null
    val entry = incomeEntries().firstOrNull { it.payment?.id == payment.id } ?: return null
    // Whatever an agency or a card reader kept of it is an expense already.
    val kept = keptFrom(payment)
    val cents = entry.netCents - kept.sumOf { it.amountCents - it.gstCents }
    val profit = maxOf(0, taxYear(year).profitCents)
    return PaymentShare(taxOnProfit(year, profit) - taxOnProfit(year, maxOf(0, profit - cents)), entry.gstCents - kept.sumOf { it.gstCents })
}
