package app.harpy.feature.tax

import androidx.room.withTransaction
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.KmRate
import app.harpy.domain.FinancialYear

/*
 * A finished year can be locked, so that its figures still match the tax return years later. The
 * check is made on the figures themselves, after a change and before it is kept. That way it covers
 * every form there is, and still lets an old invoice be paid in a later year.
 */

/** A change was refused because it would alter [year], which is locked. */
class YearLocked(val year: FinancialYear) : Exception("${year.label} is locked")

fun HarpyData.isLocked(year: FinancialYear): Boolean = taxYearDetails.any { it.locked && it.financialYear == year.endYear }
fun HarpyData.isLocked(day: Long): Boolean = isLocked(FinancialYear.of(day))

/** Locks [year]. A rate that Harpy only guessed is kept with it, or an update that knows the real one would change the figures. */
suspend fun HarpyDb.lock(year: FinancialYear) = withTransaction {
    val data = load()
    val car = data.carRate(year)
    if (!car.confirmed) tax().save(KmRate(year.endYear, car.cents))
    val home = data.homeRate(year)
    val details = data.detailsFor(year)
    tax().save(details.copy(locked = true, homeRateCents = if (home.confirmed) details.homeRateCents else home.cents))
}

suspend fun HarpyDb.unlock(year: FinancialYear) = tax().save(load().detailsFor(year).copy(locked = false))

/**
 * Runs [block] and keeps what it did, unless that changed the figures of a locked year.
 * @throws YearLocked after putting everything back as it was
 */
suspend fun <T> HarpyDb.keepingLockedYears(block: suspend HarpyDb.() -> T): T =
    watchingLockedYears(block) { changed -> throw YearLocked(changed.first()) }

/** Runs [block] and keeps what it did. [onChange] is told, before that, about any locked years whose figures it changed. */
internal suspend fun <T> HarpyDb.watchingLockedYears(block: suspend HarpyDb.() -> T, onChange: (List<FinancialYear>) -> Unit): T {
    if (tax().taxYears().none { it.locked }) return block()
    return withTransaction {
        val before = load()
        val result = block()
        val after = load()
        before.taxYearDetails.map { FinancialYear(it.financialYear) }
            .filter { before.isLocked(it) && after.isLocked(it) && before.figures(it) != after.figures(it) }
            .let { if (it.isNotEmpty()) onChange(it) }
        result
    }
}

/** Everything that the tax return and its proof depend on, and nothing else: a client may still change their name. */
private fun HarpyData.figures(year: FinancialYear): List<Any?> {
    val tax = taxYear(year)
    return listOf(
        detailsFor(year),
        tax.income.map { listOf(it.payment?.id, it.other?.id, it.date, it.amountCents, it.gstCents, it.source) },
        tax.expenses,
        tax.bought.map { listOf(it.id, it.supplier, it.supplierAbn, it.boughtDate, it.amountCents, it.gstCents, it.businessPercent, it.receiptFile) },
        tax.sold.map { listOf(it.id, it.soldDate, it.soldCents, it.soldGstCents) },
        tax.depreciation.items.map { listOf(it.item.id, it.openingCents, it.claimCents, it.incomeCents, it.closingCents) },
        tax.trips.map { it.copy(bookingId = null) },
        tax.cars, tax.carRate,
        homeHours.filter { it.date in year }.map { it.copy(bookingId = null) }.sortedBy { it.id }, tax.home,
    )
}
