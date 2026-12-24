package app.harpy.feature.tax

import app.harpy.data.DepreciationRules
import app.harpy.data.Equipment
import app.harpy.data.HarpyData
import app.harpy.domain.FinancialYear
import app.harpy.domain.businessCents
import app.harpy.domain.percentOf
import kotlin.math.roundToLong

/*
 * What can be claimed for harps and other gear in a year. It is an estimate for the accountant to
 * check. Two sets of ATO rules are covered, and a business uses one for everything it owns:
 *
 * - Small business rules: anything under $20,000 is claimed in full in the first year it is used.
 *   Dearer things go into one pool, claimed at 15% in their first year and 30% after that. Once
 *   the pool is under $20,000 before the year's claim, the rest is claimed at once.
 * - Effective life: each thing is claimed over the years it is expected to last.
 *
 * Something used privately first loses value over that time too, and only what was left on the first
 * day of business use can be claimed. Working that out needs its effective life under both.
 */

private const val WRITE_OFF_LIMIT_CENTS = 20_000_00L

/** The $20,000 limit began on 1 July 2023. Before that the rules changed almost yearly, so the app won't guess. */
private const val FIRST_YEAR = 2024

/** Under the effective life rules, a business can claim anything up to $100 straight away. */
private const val SMALL_PURCHASE_CENTS = 100_00L

/** What has to be filled in before an item can be claimed. */
enum class Missing { LIFE, LAST_VALUE }

/**
 * One item in one year. All amounts are the business share, without GST that was claimed back.
 * @property incomeCents money from a sale that has to be added to income
 */
data class ItemClaim(
    val item: Equipment,
    val openingCents: Long,
    val addedCents: Long,
    val soldForCents: Long,
    val claimCents: Long,
    val incomeCents: Long,
    val closingCents: Long,
    val missing: Missing? = null,
)

data class Depreciation(val year: FinancialYear, val rules: DepreciationRules, val items: List<ItemClaim>) {
    val claimCents: Long get() = items.sumOf { it.claimCents }
    val incomeCents: Long get() = items.sumOf { it.incomeCents }
    val closingCents: Long get() = items.sumOf { it.closingCents }
    val toFillIn: List<ItemClaim> get() = items.filter { it.missing != null }
}

/** Every item owned for the business during [year], with its claim, and any sold earlier that still has a part in the pool. */
fun HarpyData.depreciation(year: FinancialYear): Depreciation {
    val rules = settings.depreciation
    val claims = if (rules == DepreciationRules.SMALL_BUSINESS) smallBusinessClaims(year) else effectiveLifeClaims(year, rules == DepreciationRules.PRIME_COST)
    val shown = equipment.filter {
        it.startYear != null && it.startYear!! <= year.endYear && ((it.soldDate ?: Long.MAX_VALUE) >= year.firstDay || (claims[it.id]?.openingCents ?: 0L) != 0L)
    }
    return Depreciation(year, rules, shown.map { item -> claims[item.id] ?: ItemClaim(item, 0, 0, 0, 0, 0, 0, item.missingFor(rules)) })
}

/** First day it was used, or ready to use, for the business. */
private val Equipment.usedFrom: Long? get() = businessFrom ?: boughtDate

/** Value left at the end of a year before Harpy took over the sums. */
private val Equipment.broughtIn: Boolean get() = lastValueCents != null && lastValueYear != null

/** The first year Harpy works out a claim for. Null when there is nothing to claim, such as a borrowed harp. */
private val Equipment.startYear: Int?
    get() = when {
        broughtIn -> lastValueYear!! + 1
        amountCents <= 0 || businessPercent <= 0 -> null
        else -> usedFrom?.let { FinancialYear.of(it).endYear }
    }

/** The first year with a claim that Harpy can work out. */
internal fun HarpyData.firstClaimYear(): Int? = equipment.mapNotNull { it.startYear }.filter { it >= FIRST_YEAR }.minOrNull()

/** The business share of the price, less GST claimed back. */
private val Equipment.costCents: Long get() = businessCents - gstCents
private val Equipment.saleCents: Long get() = percentOf(soldCents - soldGstCents, businessPercent)

/** Used at home before the business, by the harpist's own record. */
internal val Equipment.privateFirst: Boolean get() = !broughtIn && boughtDate != null && businessFrom != null && businessFrom > boughtDate

/** [value] is left when business use begins. [yearBase] is what that year's diminishing value is worked out on. */
private data class Start(val value: Long, val yearBase: Long)

private fun Equipment.start(primeCost: Boolean): Start {
    if (!privateFirst) return Start(costCents, costCents)
    var opening = costCents
    for (endYear in FinancialYear.of(boughtDate!!).endYear..startYear!!) {
        val now = FinancialYear(endYear)
        val days = minOf(businessFrom!! - 1, now.lastDay) - maxOf(boughtDate, now.firstDay) + 1
        val left = maxOf(0, opening - wear(if (primeCost) costCents else opening, days, primeCost))
        if (endYear == startYear) return Start(left, opening)
        opening = left
    }
    return Start(opening, opening)
}

/** The ATO divides by 365 in every year, leap years too. */
private fun Equipment.wear(base: Long, days: Long, primeCost: Boolean): Long = (base * days / 365.0 * (if (primeCost) 1 else 2) / lifeYears!!).roundToLong()

private fun Equipment.missingFor(rules: DepreciationRules): Missing? = when {
    startYear == null -> null
    startYear!! < FIRST_YEAR -> Missing.LAST_VALUE
    (rules != DepreciationRules.SMALL_BUSINESS || privateFirst) && (lifeYears ?: 0) <= 0 -> Missing.LIFE
    else -> null
}

/**
 * The pool is kept as a share for each item, so the screen can say what each one is worth. The
 * rates are the same for every share, so the shares always add up to the pool. After a sale an
 * item's share can be above or below zero, because the ATO only takes the sale price off the pool.
 */
private fun HarpyData.smallBusinessClaims(year: FinancialYear): Map<Long, ItemClaim> {
    val items = equipment.filter { it.startYear != null && it.missingFor(DepreciationRules.SMALL_BUSINESS) == null }
    val pool = mutableMapOf<Long, Long>()
    var claims = emptyMap<Long, ItemClaim>()
    for (endYear in (items.minOfOrNull { it.startYear!! } ?: return emptyMap())..year.endYear) {
        val now = FinancialYear(endYear)
        val soldNow = items.filter { it.soldDate != null && it.soldDate in now }.associate { it.id to it.saleCents }
        items.filter { it.broughtIn && it.startYear == endYear }.forEach { pool[it.id] = it.lastValueCents!! }
        val opening = pool.toMap()
        val (writtenOff, pooled) = items.filter { !it.broughtIn && it.startYear == endYear }.partition { it.amountCents - it.gstCents < WRITE_OFF_LIMIT_CENTS }
        val added = pooled.associate { it.id to it.start(primeCost = false).value }

        val beforeClaim = (opening.keys + added.keys).associateWith { id -> (opening[id] ?: 0) + (added[id] ?: 0) - (soldNow[id] ?: 0) }
        val total = beforeClaim.values.sum()
        val claimed = when {
            // Sales took more off the pool than was in it. The extra is income.
            total < 0 -> emptyMap()
            total < WRITE_OFF_LIMIT_CENTS -> beforeClaim
            else -> beforeClaim.keys.associateWith { id -> percentOf(opening[id] ?: 0, 30) + percentOf(added[id] ?: 0, 15) }
        }
        claims = items.mapNotNull { item ->
            val id = item.id
            val sale = soldNow[id] ?: 0
            when {
                id in beforeClaim -> ItemClaim(
                    item, opening[id] ?: 0, added[id] ?: 0, sale, claimed[id] ?: 0,
                    incomeCents = if (total < 0) -beforeClaim.getValue(id) else 0,
                    closingCents = if (total < 0) 0 else beforeClaim.getValue(id) - (claimed[id] ?: 0),
                )
                item in writtenOff -> item.start(primeCost = false).value.let { ItemClaim(item, 0, it, sale, it, incomeCents = sale, closingCents = 0) }
                // Already claimed in full in an earlier year.
                item.startYear!! <= endYear && (item.soldDate ?: Long.MAX_VALUE) >= now.firstDay -> ItemClaim(item, 0, 0, sale, 0, incomeCents = sale, closingCents = 0)
                else -> null
            }
        }.associateBy { it.item.id }
        pool.clear()
        claims.values.filter { it.closingCents != 0L }.forEach { pool[it.item.id] = it.closingCents }
    }
    return claims
}

private fun HarpyData.effectiveLifeClaims(year: FinancialYear, primeCost: Boolean): Map<Long, ItemClaim> =
    equipment.filter { it.startYear != null && it.startYear!! <= year.endYear && it.missingFor(DepreciationRules.DIMINISHING) == null }
        .mapNotNull { it.effectiveLifeClaim(year, primeCost) }.associateBy { it.item.id }

private fun Equipment.effectiveLifeClaim(year: FinancialYear, primeCost: Boolean): ItemClaim? {
    val start = if (broughtIn) Start(0, 0) else start(primeCost)
    var left = if (broughtIn) lastValueCents!! else 0L
    val fullCost = if (costCents > 0) costCents else left
    for (endYear in startYear!!..year.endYear) {
        val now = FinancialYear(endYear)
        val opening = left
        val isFirst = !broughtIn && endYear == startYear
        val added = if (isFirst) start.value else 0
        val from = if (isFirst) usedFrom!! else now.firstDay
        val end = minOf(soldDate ?: Long.MAX_VALUE, now.lastDay)
        if (end < now.firstDay) return null
        val value = opening + added
        val days = (end - from + 1).coerceIn(0, 366)
        val wear = when {
            added > 0 && amountCents <= SMALL_PURCHASE_CENTS -> value
            primeCost -> wear(fullCost, days, primeCost = true)
            else -> wear(if (isFirst) start.yearBase else value, days, primeCost = false)
        }.coerceIn(0, maxOf(0, value))
        left = value - wear
        val sold = soldDate != null && soldDate in now
        if (endYear < year.endYear) {
            if (sold) return null
            continue
        }
        if (!sold) return ItemClaim(this, opening, added, 0, wear, 0, left)
        // A sale squares things up: a loss is claimed, a gain is income.
        val gain = saleCents - left
        return ItemClaim(this, opening, added, saleCents, wear + maxOf(0, -gain), maxOf(0, gain), 0)
    }
    return null
}
