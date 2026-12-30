package app.harpy.feature.tax

import app.harpy.data.Equipment
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.HomeHours
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.OtherIncome
import app.harpy.data.OtherIncomeKind
import app.harpy.data.Payment
import app.harpy.data.Trip
import app.harpy.data.categoryName
import app.harpy.data.kindName
import app.harpy.domain.CAR_CAP_TENTHS
import app.harpy.domain.FinancialYear
import app.harpy.domain.byCar
import app.harpy.domain.deductibleCents
import app.harpy.domain.gstIn
import app.harpy.feature.clients.madeOutTo
import app.harpy.feature.invoices.creditLabel
import java.util.SortedMap

/*
 * Everything the Tax screen and the accountant's export add up. Both read the same TaxYear, so the
 * screen, the PDF and the spreadsheet can't disagree.
 */

/** Cents per kilometre set by the ATO, by the year the financial year ends in. Check every July. */
private val ATO_KM_RATES = sortedMapOf(2024 to 85, 2025 to 88, 2026 to 88, 2027 to 91)

/** Cents an hour for working from home under the ATO's fixed rate method. Check every July. */
private val ATO_HOME_RATES = sortedMapOf(2023 to 67, 2024 to 67, 2025 to 70, 2026 to 70)

/** @property confirmed false when the ATO rate for that year isn't built in, so the nearest one stands in. */
data class YearRate(val cents: Int, val isOwn: Boolean, val confirmed: Boolean)

private fun SortedMap<Int, Int>.rateFor(year: FinancialYear): YearRate {
    val known = get(year.endYear)
    return YearRate(known ?: getValue(if (year.endYear < firstKey()) firstKey() else lastKey()), isOwn = false, confirmed = known != null)
}

/** The rates built into the app, ignoring any the harpist has entered. */
fun atoCarRate(year: FinancialYear): YearRate = ATO_KM_RATES.rateFor(year)
fun atoHomeRate(year: FinancialYear): YearRate = ATO_HOME_RATES.rateFor(year)

fun HarpyData.carRate(year: FinancialYear): YearRate =
    kmRates.firstOrNull { it.financialYear == year.endYear }?.let { YearRate(it.cents, isOwn = true, confirmed = true) } ?: atoCarRate(year)

fun HarpyData.homeRate(year: FinancialYear): YearRate =
    detailsFor(year).homeRateCents?.let { YearRate(it, isOwn = true, confirmed = true) } ?: atoHomeRate(year)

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

/**
 * What the hours worked at home come to in a year. The ATO's rate already covers phone and internet,
 * so while it is claimed those bills can't be, and they are left out of the running costs.
 * @property isClaimed false when the harpist claims home costs another way
 */
data class HomeClaim(val minutes: Int, val rate: YearRate, val isClaimed: Boolean) {
    val claimCents: Long get() = if (isClaimed) Math.floorDiv(minutes.toLong() * rate.cents * 2 + 60, 120L) else 0

    /** Whether an expense is inside the hourly rate already. */
    fun covers(expense: Expense): Boolean = isClaimed && minutes > 0 && expense.category == ExpenseCategory.PHONE
}

fun HarpyData.homeClaim(year: FinancialYear): HomeClaim =
    HomeClaim(homeHours.filter { it.date in year }.sumOf { it.minutes }, homeRate(year), detailsFor(year).claimHomeHours)

/**
 * One amount received: a [payment] on an [invoice], or [other] income that had no invoice.
 * @property gstCents the GST inside it, which is owed to the ATO and isn't income
 * @property source what it is listed under, such as "Lessons"
 * @property method how it was paid, or which invoice the credit came from or went to
 */
data class IncomeEntry(
    val date: Long, val amountCents: Long, val gstCents: Long, val source: String, val payer: String,
    val payment: Payment? = null, val invoice: Invoice? = null, val other: OtherIncome? = null, val method: String = "",
) {
    val netCents: Long get() = amountCents - gstCents
}

data class SourceTotal(val source: String, val netCents: Long)

/** @property name what the harpist called it, for an "Other" that they described. Each of those has a total of its own. */
data class CategoryTotal(val category: ExpenseCategory, val netCents: Long, val count: Int, val name: String = category.label)

/** Grouped in the usual order. Each "Other" that the harpist described is a group of its own, and what nobody described comes last. */
internal fun List<Expense>.byCategory(): List<List<Expense>> = groupBy { it.category to it.categoryName.lowercase() }.values
    .sortedWith(compareBy({ it.first().category }, { it.first().run { categoryName == category.label } }, { it.first().categoryName.lowercase() }))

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
    val carRate: YearRate,
    /** Oldest first. */
    val homeHours: List<HomeHours>,
    val home: HomeClaim,
) {
    fun incomeFrom(type: IncomeType): Long = income.filter { it.invoice?.incomeType == type }.sumOf { it.netCents }

    /** Events and lessons always, then whatever else there was. */
    val sources: List<SourceTotal>
        get() = IncomeType.entries.map { SourceTotal(it.label, incomeFrom(it)) } +
            income.filter { it.other != null }.groupBy { it.other!!.kind to it.source.lowercase() }.toList()
                .sortedWith(compareBy({ (key, _) -> key.first }, { (_, entries) -> entries.first().other!!.otherKind.isBlank() }, { (key, _) -> key.second }))
                .map { (_, entries) -> SourceTotal(entries.first().source, entries.sumOf { it.netCents }) }

    /** Money for the harpist's work. Selling old gear is separate, in [equipmentIncomeCents]. */
    val incomeCents: Long get() = income.sumOf { it.netCents }
    val receivedCents: Long get() = income.sumOf { it.amountCents }

    /** Phone and internet bills that the rate for working at home already pays for. */
    val coveredExpenses: List<Expense> get() = expenses.filter(home::covers)
    fun deductionFor(expense: Expense): Long = if (home.covers(expense)) 0 else expense.deductibleCents
    val categories: List<CategoryTotal>
        get() = (expenses - coveredExpenses.toSet()).byCategory().map { list -> CategoryTotal(list.first().category, list.sumOf { it.deductibleCents }, list.size, list.first().categoryName) }
    val expensesCents: Long get() = expenses.sumOf(::deductionFor)
    val equipmentCents: Long get() = depreciation.claimCents
    val equipmentIncomeCents: Long get() = depreciation.incomeCents
    val carCents: Long get() = cars.sumOf { it.claimCents }
    val homeCents: Long get() = home.claimCents
    val profitCents: Long get() = incomeCents + equipmentIncomeCents - expensesCents - carCents - homeCents - equipmentCents

    val gstCollectedCents: Long get() = income.sumOf { it.gstCents } + sold.sumOf { it.soldGstCents }
    val gstPaidCents: Long get() = expenses.sumOf { it.gstCents } + bought.sumOf { it.gstCents }
    val hasGst: Boolean get() = gstCollectedCents != 0L || gstPaidCents != 0L
    val isEmpty: Boolean
        get() = income.isEmpty() && expenses.isEmpty() && bought.isEmpty() && sold.isEmpty() && trips.isEmpty() && homeHours.isEmpty() && equipmentCents == 0L && depreciation.toFillIn.isEmpty()

    val expensesWithoutReceipt: Int get() = expenses.count { it.receiptFile == null }
    val equipmentWithoutReceipt: Int get() = bought.count { it.receiptFile == null }
    val withoutReceipt: Int get() = expensesWithoutReceipt + equipmentWithoutReceipt
}

fun HarpyData.taxYear(year: FinancialYear): TaxYear = TaxYear(
    year,
    income = incomeEntries().filter { it.date in year }.sortedWith(compareBy({ it.date }, { it.payment == null }, { it.payment?.id ?: it.other?.id })),
    expenses = expenses.filter { it.date in year }.sortedWith(compareBy({ it.date }, { it.id })),
    bought = purchases().filter { it.boughtDate!! in year }.sortedWith(compareBy({ it.boughtDate }, { it.id })),
    sold = equipment.filter { it.soldDate != null && it.soldDate in year },
    depreciation = depreciation(year),
    trips = trips.filter { it.date in year }.sortedWith(compareBy({ it.date }, { it.id })),
    cars = carClaims(year),
    carRate = carRate(year),
    homeHours = homeHours.filter { it.date in year }.sortedWith(compareBy({ it.date }, { it.id })),
    home = homeClaim(year),
)

/** Gear that was paid for on a known day, which leaves out anything borrowed. */
internal fun HarpyData.purchases(): List<Equipment> = equipment.filter { it.boughtDate != null && it.amountCents > 0 && it.businessPercent > 0 }

/** Everything received and refunded from the start, with the GST inside it. */
internal fun HarpyData.incomeEntries(): List<IncomeEntry> =
    invoices.flatMap(::incomeFrom) + otherIncome.map { IncomeEntry(it.date, it.amountCents, it.gstCents, it.kindName, it.payer, other = it) }

/**
 * GST is worked out on the running total of an invoice's payments, so a deposit and a balance
 * always add up to the GST printed on the invoice, to the cent. Credit that moves to another invoice
 * is on both of them for the same day, so it changes no income, and takes its GST along.
 */
private fun HarpyData.incomeFrom(invoice: Invoice): List<IncomeEntry> {
    var paid = 0L
    return paymentsOf(invoice.id).sortedWith(compareBy({ it.date }, { it.id })).map { payment ->
        val before = paid
        paid += payment.amountCents
        IncomeEntry(
            payment.date, payment.amountCents, if (invoice.includesGst) gstIn(paid) - gstIn(before) else 0,
            invoice.incomeType.label, client(invoice.clientId)?.madeOutTo.orEmpty(), payment, invoice, method = creditLabel(payment) ?: payment.method,
        )
    }
}

/** Years with anything in them, plus the current one, newest first. Gear can have a claim in every year from its first. */
fun HarpyData.taxYears(today: Long): List<FinancialYear> {
    val current = FinancialYear.of(today).endYear
    val days = payments.map { it.date } + expenses.map { it.date } + trips.map { it.date } + purchases().map { it.boughtDate!! } + equipment.mapNotNull { it.soldDate } +
        otherIncome.map { it.date } + homeHours.map { it.date }
    val firstClaim = firstClaimYear() ?: current
    return (days.map { FinancialYear.of(it).endYear } + (firstClaim..current) + current).distinct().sortedDescending().map(::FinancialYear)
}
