package app.harpy.feature.tax

import app.harpy.data.ExpenseCategory
import app.harpy.domain.asDuration

/*
 * The year's figures under the names that the ATO's form uses, so that they can be copied across.
 * The form is the Business and professional items schedule, item P8. The names and letters were
 * checked against the 2026 instructions in December 2026.
 */

/** The form's year that the letters below come from. */
const val RETURN_FORM_YEAR = 2026

data class ReturnPart(val label: String, val cents: Long)

/** @property letter the box on the form */
data class ReturnLine(val letter: String, val name: String, val parts: List<ReturnPart>, val note: String = "") {
    val cents: Long get() = parts.sumOf { it.cents }
}

data class ReturnLines(val income: List<ReturnLine>, val costs: List<ReturnLine>) {
    /** The same as [TaxYear.profitCents]. */
    val resultCents: Long get() = income.sumOf { it.cents } - costs.sumOf { it.cents }
}

/** New strings and regulation keep the harp working, which is what the form means by repairs. */
private val REPAIRS = setOf(ExpenseCategory.STRINGS, ExpenseCategory.REPAIRS)

fun TaxYear.returnLines(): ReturnLines {
    val (repairs, rest) = categories.partition { it.category in REPAIRS }
    val (musicians, other) = rest.partition { it.category == ExpenseCategory.MUSICIANS }
    val income = ReturnLine(
        "J", "Other business income",
        sources.filter { it.netCents != 0L }.map { ReturnPart(it.source, it.netCents) } + listOfNotNull(ReturnPart("Equipment sold", equipmentIncomeCents).takeIf { it.cents != 0L }),
        "Put anything paid under a voluntary agreement, or with tax taken out, on its own line instead. Your accountant will know.",
    )
    val costs = listOf(
        ReturnLine("F", "Contractor, sub-contractor and commission expenses", musicians.map { ReturnPart(it.category.label, it.netCents) }),
        ReturnLine(
            "M", "Depreciation expenses", depreciation.items.filter { it.claimCents != 0L }.map { ReturnPart(it.item.name.ifBlank { it.item.kind.label }, it.claimCents) },
            "Under the small business rules, the amounts written off and pooled are repeated at item P10.",
        ),
        ReturnLine("N", "Motor vehicle expenses", cars.map { ReturnPart(it.describe(), it.claimCents) }, "Worked out by cents per kilometre, which is code S. The rate covers fuel, servicing and insurance."),
        ReturnLine("O", "Repairs and maintenance", repairs.map { ReturnPart(it.category.label, it.netCents) }),
        ReturnLine(
            "P", "All other expenses",
            other.map { ReturnPart(it.category.label, it.netCents) } +
                listOfNotNull(ReturnPart("Working at home, ${home.minutes.asDuration()} at ${home.rate.cents}c an hour", homeCents).takeIf { homeCents != 0L }),
        ),
    )
    return ReturnLines(listOf(income), costs.filter { it.parts.isNotEmpty() })
}
