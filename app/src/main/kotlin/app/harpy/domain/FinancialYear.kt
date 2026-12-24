package app.harpy.domain

import java.time.LocalDate

/** Australian financial year, named by the year it ends in: 2027 is 1 July 2026 to 30 June 2027. */
@JvmInline
value class FinancialYear(val endYear: Int) {
    val firstDay: Long get() = LocalDate.of(endYear - 1, 7, 1).toEpochDay()
    val lastDay: Long get() = LocalDate.of(endYear, 6, 30).toEpochDay()

    /** "2026-27" */
    val label: String get() = "${endYear - 1}-${"%02d".format(endYear % 100)}"

    operator fun contains(day: Long): Boolean = day in firstDay..lastDay

    companion object {
        fun of(day: Long): FinancialYear = day.toDate().let { FinancialYear(if (it.monthValue >= 7) it.year + 1 else it.year) }
    }
}
