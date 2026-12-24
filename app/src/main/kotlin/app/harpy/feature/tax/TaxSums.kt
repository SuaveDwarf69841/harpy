package app.harpy.feature.tax

import app.harpy.data.Equipment
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.Payment
import app.harpy.data.Trip
import app.harpy.domain.CAR_CAP_TENTHS
import app.harpy.domain.FinancialYear
import app.harpy.domain.byCar
import app.harpy.domain.deductibleCents
import app.harpy.domain.gstIn

/*
 * Everything the Tax screen and the accountant's export add up. Both read the same TaxYear, so the
 * screen, the PDF and the spreadsheet can't disagree.
 */

/** Cents per kilometre set by the ATO, by the year the financial year ends in. Check every July. */
private val ATO_KM_RATES = sortedMapOf(2024 to 85, 2025 to 88, 2026 to 88, 2027 to 91)

/** @property confirmed false when the ATO rate for that year isn't built in, so the nearest one stands in. */
data class CarRate(val cents: Int, val isOwn: Boolean, val confirmed: Boolean)

/** The rate built into the app, ignoring any the harpist has entered. */
fun atoCarRate(year: FinancialYear): CarRate {
    val known = ATO_KM_RATES[year.endYear]
    val cents = known ?: if (year.endYear < ATO_KM_RATES.firstKey()) ATO_KM_RATES.getValue(ATO_KM_RATES.firstKey()) else ATO_KM_RATES.getValue(ATO_KM_RATES.lastKey())
    return CarRate(cents, isOwn = false, confirmed = known != null)
}

fun HarpyData.carRate(year: FinancialYear): CarRate =
    kmRates.firstOrNull { it.financialYear == year.endYear }?.let { CarRate(it.cents, isOwn = true, confirmed = true) } ?: atoCarRate(year)

data class CarClaim(val car: String, val drivenTenths: Long, val centsPerKm: Int) {
    val claimedTenths: Long get() = minOf(drivenTenths, CAR_CAP_TENTHS)
    val claimCents: Long get() = Math.floorDiv(claimedTenths * centsPerKm + 5, 10L)
    val overCap: Boolean get() = drivenTenths > CAR_CAP_TENTHS
}

/** The cents-per-kilometre claim for each car driven that year. Names that differ only in capitals or spaces are one car. */
fun HarpyData.carClaims(year: FinancialYear): List<CarClaim> {
    val rate = carRate(year).cents
    return trips.filter { it.date in year }.byCar()
        .map { CarClaim(it.car.ifBlank { "Car not named" }, it.tenths, rate) }
        .filter { it.drivenTenths > 0 }
}

/** One payment received. [gstCents] is the GST inside it, which is owed to the ATO and isn't income. */
data class IncomeEntry(val payment: Payment, val invoice: Invoice, val clientName: String, val gstCents: Long) {
    val netCents: Long get() = payment.amountCents - gstCents
}

data class CategoryTotal(val category: ExpenseCategory, val netCents: Long, val count: Int)

data class TaxYear(
    val year: FinancialYear,
    val income: List<IncomeEntry>,
    /** Running costs. Harps and other gear are in [depreciation] instead. */
    val expenses: List<Expense>,
    /** Gear bought or sold this year, for its GST and receipts. What can be claimed for it is in [depreciation]. */
    val bought: List<Equipment>,
    val sold: List<Equipment>,
    val depreciation: Depreciation,
    val trips: List<Trip>,
    val cars: List<CarClaim>,
    val carRate: CarRate,
) {
    fun incomeFrom(type: IncomeType): Long = income.filter { it.invoice.incomeType == type }.sumOf { it.netCents }

    /** Payments for the harpist's work. Selling old gear is separate, in [equipmentIncomeCents]. */
    val incomeCents: Long get() = income.sumOf { it.netCents }
    val receivedCents: Long get() = income.sumOf { it.payment.amountCents }
    val categories: List<CategoryTotal>
        get() = expenses.groupBy { it.category }.map { (category, list) -> CategoryTotal(category, list.sumOf { it.deductibleCents }, list.size) }
            .sortedBy { it.category.ordinal }
    val expensesCents: Long get() = expenses.sumOf { it.deductibleCents }
    val equipmentCents: Long get() = depreciation.claimCents
    val equipmentIncomeCents: Long get() = depreciation.incomeCents
    val carCents: Long get() = cars.sumOf { it.claimCents }
    val profitCents: Long get() = incomeCents + equipmentIncomeCents - expensesCents - carCents - equipmentCents

    val gstCollectedCents: Long get() = income.sumOf { it.gstCents } + sold.sumOf { it.soldGstCents }
    val gstPaidCents: Long get() = expenses.sumOf { it.gstCents } + bought.sumOf { it.gstCents }
    val hasGst: Boolean get() = gstCollectedCents != 0L || gstPaidCents != 0L
    val isEmpty: Boolean
        get() = income.isEmpty() && expenses.isEmpty() && bought.isEmpty() && sold.isEmpty() && trips.isEmpty() && equipmentCents == 0L && depreciation.toFillIn.isEmpty()

    val expensesWithoutReceipt: Int get() = expenses.count { it.receiptFile == null }
    val equipmentWithoutReceipt: Int get() = bought.count { it.receiptFile == null }
    val withoutReceipt: Int get() = expensesWithoutReceipt + equipmentWithoutReceipt
}

fun HarpyData.taxYear(year: FinancialYear): TaxYear = TaxYear(
    year,
    income = incomeEntries().filter { it.payment.date in year }.sortedWith(compareBy({ it.payment.date }, { it.payment.id })),
    expenses = expenses.filter { it.date in year }.sortedWith(compareBy({ it.date }, { it.id })),
    bought = purchases().filter { it.boughtDate!! in year }.sortedWith(compareBy({ it.boughtDate }, { it.id })),
    sold = equipment.filter { it.soldDate != null && it.soldDate in year },
    depreciation = depreciation(year),
    trips = trips.filter { it.date in year }.sortedWith(compareBy({ it.date }, { it.id })),
    cars = carClaims(year),
    carRate = carRate(year),
)

/** Gear that was paid for on a known day, which leaves out anything borrowed. */
internal fun HarpyData.purchases(): List<Equipment> = equipment.filter { it.boughtDate != null && it.amountCents > 0 && it.businessPercent > 0 }

/** Every payment and refund from the start, with the GST inside it. */
internal fun HarpyData.incomeEntries(): List<IncomeEntry> = invoices.flatMap(::incomeFrom)

/**
 * GST is worked out on the running total of an invoice's payments, so a deposit and a balance
 * always add up to the GST printed on the invoice, to the cent.
 */
private fun HarpyData.incomeFrom(invoice: Invoice): List<IncomeEntry> {
    var paid = 0L
    return paymentsOf(invoice.id).sortedWith(compareBy({ it.date }, { it.id })).map { payment ->
        val before = paid
        paid += payment.amountCents
        IncomeEntry(payment, invoice, client(invoice.clientId)?.name.orEmpty(), if (invoice.includesGst) gstIn(paid) - gstIn(before) else 0)
    }
}

/** Years with anything in them, plus the current one, newest first. Gear can have a claim in every year from its first. */
fun HarpyData.taxYears(today: Long): List<FinancialYear> {
    val current = FinancialYear.of(today).endYear
    val days = payments.map { it.date } + expenses.map { it.date } + trips.map { it.date } + purchases().map { it.boughtDate!! } + equipment.mapNotNull { it.soldDate }
    val firstClaim = firstClaimYear() ?: current
    return (days.map { FinancialYear.of(it).endYear } + (firstClaim..current) + current).distinct().sortedDescending().map(::FinancialYear)
}
