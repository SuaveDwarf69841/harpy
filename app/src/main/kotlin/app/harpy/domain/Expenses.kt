package app.harpy.domain

import app.harpy.data.Expense
import app.harpy.data.Trip

/** The part of the price that was for the business, GST included. */
val Expense.businessCents: Long get() = Math.floorDiv(amountCents * businessPercent * 2 + 100, 200L)

/** What counts as an expense at tax time: the business part, less any GST claimed back. */
val Expense.deductibleCents: Long get() = businessCents - gstCents

/** The cents-per-kilometre method covers at most 5,000 km for each car in a financial year. */
const val CAR_CAP_TENTHS = 50_000L

/** The distance one car was driven for the business. Work it out from one financial year's trips. */
data class CarDistance(val car: String, val tenths: Long) {
    val claimableTenths: Long get() = minOf(tenths, CAR_CAP_TENTHS)
    val overTenths: Long get() = tenths - claimableTenths
}

/** Totals for each car, longest first. "Subaru" and "subaru " are the same car; trips with no car named count together. */
fun List<Trip>.byCar(): List<CarDistance> =
    groupBy { it.car.trim().replace(Regex("\\s+"), " ").lowercase() }
        .map { (_, trips) -> CarDistance(trips.maxBy { it.date }.car.trim(), trips.sumOf { it.kmTenths }) }
        .sortedByDescending { it.tenths }
