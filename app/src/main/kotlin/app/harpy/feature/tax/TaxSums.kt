package app.harpy.feature.tax

import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.Payment
import app.harpy.data.Trip
import app.harpy.domain.FinancialYear
import app.harpy.domain.gstIn

/*
 * Everything the Tax screen and the accountant's export add up. Both read the same TaxYear, so the
 * screen, the PDF and the spreadsheet can't disagree.
 */

/** Cents per kilometre set by the ATO, by the year the financial year ends in. Check every July. */
private val ATO_KM_RATES = sortedMapOf(2024 to 85, 2025 to 88, 2026 to 88, 2027 to 91)

/** Most business kilometres that can be claimed for one car in one year, in tenths. */
const val KM_CAP_TENTHS = 50_000L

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
    val claimedTenths: Long get() = minOf(drivenTenths, KM_CAP_TENTHS)
    val claimCents: Long get() = Math.floorDiv(claimedTenths * centsPerKm + 5, 10L)
    val overCap: Boolean get() = drivenTenths > KM_CAP_TENTHS
}

/** The cents-per-kilometre claim for each car driven that year. Names that differ only in capitals or spaces are one car. */
fun HarpyData.carClaims(year: FinancialYear): List<CarClaim> {
    val rate = carRate(year).cents
    return trips.filter { it.date in year }
        .groupBy { it.car.trim().replace(Regex("\\s+"), " ").lowercase() }
        .map { (_, trips) -> CarClaim(trips.first().car.trim().ifBlank { "Car not named" }, trips.sumOf { it.kmTenths }, rate) }
        .filter { it.drivenTenths > 0 }
        .sortedByDescending { it.drivenTenths }
}

/** One payment received. [gstCents] is the GST inside it, which is owed to the ATO and isn't income. */
data class IncomeEntry(val payment: Payment, val invoice: Invoice, val clientName: String, val gstCents: Long) {
    val netCents: Long get() = payment.amountCents - gstCents
}

/** One expense, with the part that counts for the business. */
data class ExpenseEntry(val expense: Expense) {
    val businessCents: Long get() = Math.floorDiv(expense.amountCents * expense.businessPercent + 50, 100L)

    /** Expense.gstCents is already the claimable part, so it comes off after the business-use percentage. */
    val netCents: Long get() = businessCents - expense.gstCents
}

data class CategoryTotal(val category: ExpenseCategory, val netCents: Long, val count: Int)

data class TaxYear(
    val year: FinancialYear,
    val income: List<IncomeEntry>,
    /** Running costs. Equipment is kept apart because it may have to be claimed over several years. */
    val expenses: List<ExpenseEntry>,
    val equipment: List<ExpenseEntry>,
    val trips: List<Trip>,
    val cars: List<CarClaim>,
    val carRate: CarRate,
) {
    fun incomeFrom(type: IncomeType): Long = income.filter { it.invoice.incomeType == type }.sumOf { it.netCents }
    val incomeCents: Long get() = income.sumOf { it.netCents }
    val receivedCents: Long get() = income.sumOf { it.payment.amountCents }
    val categories: List<CategoryTotal>
        get() = expenses.groupBy { it.expense.category }.map { (category, list) -> CategoryTotal(category, list.sumOf { it.netCents }, list.size) }
            .sortedBy { it.category.ordinal }
    val expensesCents: Long get() = expenses.sumOf { it.netCents }
    val equipmentCents: Long get() = equipment.sumOf { it.netCents }
    val carCents: Long get() = cars.sumOf { it.claimCents }

    /** Income less running costs and car travel, before equipment. */
    val profitCents: Long get() = incomeCents - expensesCents - carCents

    val gstCollectedCents: Long get() = income.sumOf { it.gstCents }
    val gstPaidCents: Long get() = (expenses + equipment).sumOf { it.expense.gstCents }
    val hasGst: Boolean get() = gstCollectedCents != 0L || gstPaidCents != 0L
    val isEmpty: Boolean get() = income.isEmpty() && expenses.isEmpty() && equipment.isEmpty() && trips.isEmpty()

    /** Expenses in date order, equipment included, as the export lists them. */
    val allExpenses: List<ExpenseEntry> get() = (expenses + equipment).sortedWith(compareBy({ it.expense.date }, { it.expense.id }))
    val withoutReceipt: Int get() = (expenses + equipment).count { it.expense.receiptFile == null }
}

fun HarpyData.taxYear(year: FinancialYear): TaxYear {
    val (equipment, running) = expenses.filter { it.date in year }.map(::ExpenseEntry).partition { it.expense.category == ExpenseCategory.EQUIPMENT }
    return TaxYear(
        year,
        income = invoices.flatMap(::incomeFrom).filter { it.payment.date in year }.sortedWith(compareBy({ it.payment.date }, { it.payment.id })),
        expenses = running,
        equipment = equipment,
        trips = trips.filter { it.date in year }.sortedWith(compareBy({ it.date }, { it.id })),
        cars = carClaims(year),
        carRate = carRate(year),
    )
}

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

/** Years with anything in them, plus the current one, newest first. */
fun HarpyData.taxYears(today: Long): List<FinancialYear> =
    (payments.map { it.date } + expenses.map { it.date } + trips.map { it.date } + today)
        .map { FinancialYear.of(it).endYear }.distinct().sortedDescending().map(::FinancialYear)
