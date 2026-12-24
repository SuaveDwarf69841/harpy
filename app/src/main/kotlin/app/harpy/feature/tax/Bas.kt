package app.harpy.feature.tax

import app.harpy.data.HarpyData
import app.harpy.domain.FinancialYear
import app.harpy.domain.toDate
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/*
 * Figures for a quarterly business activity statement, on a cash basis: a sale counts when the
 * money arrives and a purchase when it is paid for. These are the three boxes a small business
 * fills in: G1, 1A and 1B.
 */

/** [number] 1 is July to September, the first quarter of the financial year. */
data class Quarter(val year: FinancialYear, val number: Int) {
    private val start: LocalDate get() = year.firstDay.toDate().plusMonths(3L * (number - 1))
    val firstDay: Long get() = start.toEpochDay()
    val lastDay: Long get() = start.plusMonths(3).toEpochDay() - 1

    /** "October to December 2026" */
    val label: String get() = "${start.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} to ${start.plusMonths(2).month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${start.year}"

    /**
     * The 28th of the month after, except that October to December has until 28 February. A weekend
     * moves it to Monday. Public holidays differ by state and aren't counted, so it is never late.
     */
    val dueDay: Long
        get() {
            val due = start.plusMonths(if (number == 2) 4 else 3).withDayOfMonth(28)
            return when (due.dayOfWeek) {
                DayOfWeek.SATURDAY -> due.plusDays(2)
                DayOfWeek.SUNDAY -> due.plusDays(1)
                else -> due
            }.toEpochDay()
        }

    operator fun contains(day: Long): Boolean = day in firstDay..lastDay

    companion object {
        fun of(day: Long): Quarter = FinancialYear.of(day).let { year -> Quarter(year, (1..4).first { day <= Quarter(year, it).lastDay }) }
    }
}

/** The form takes whole dollars with the cents left off, so what is owed is worked out from those. */
data class Bas(val quarter: Quarter, val salesCents: Long, val gstOnSalesCents: Long, val gstOnPurchasesCents: Long) {
    /** Total sales, GST included. */
    val g1: Long get() = salesCents / 100

    /** GST on sales. */
    val a1: Long get() = gstOnSalesCents / 100

    /** GST on purchases. */
    val b1: Long get() = gstOnPurchasesCents / 100

    /** In dollars. Negative is a refund. */
    val toPay: Long get() = a1 - b1
    val toPayCents: Long get() = toPay * 100
}

fun HarpyData.bas(quarter: Quarter): Bas {
    val received = incomeEntries().filter { it.date in quarter }
    val gearSold = equipment.filter { it.soldDate != null && it.soldDate in quarter }
    return Bas(
        quarter,
        salesCents = received.sumOf { it.amountCents } + gearSold.sumOf { it.soldCents },
        gstOnSalesCents = received.sumOf { it.gstCents } + gearSold.sumOf { it.soldGstCents },
        gstOnPurchasesCents = expenses.filter { it.date in quarter }.sumOf { it.gstCents } + purchases().filter { it.boughtDate!! in quarter }.sumOf { it.gstCents },
    )
}

/**
 * The quarters of [year] that need a statement, newest first and none in the future. Harpy doesn't
 * know the day the business registered, so it starts from the first quarter with any GST in it.
 */
fun HarpyData.basQuarters(year: FinancialYear, today: Long): List<Bas> {
    val current = Quarter.of(today)
    val firstGstDay = listOfNotNull(
        incomeEntries().filter { it.gstCents != 0L }.minOfOrNull { it.date },
        expenses.filter { it.gstCents != 0L }.minOfOrNull { it.date },
        purchases().filter { it.gstCents != 0L }.minOfOrNull { it.boughtDate!! },
        equipment.filter { it.soldGstCents != 0L }.mapNotNull { it.soldDate }.minOrNull(),
    ).minOrNull()
    val first = firstGstDay ?: if (settings.gstRegistered) current.firstDay else return emptyList()
    return (4 downTo 1).map { Quarter(year, it) }.filter { it.lastDay >= first && it.firstDay <= today }.map(::bas)
        .filter { settings.gstRegistered || it.gstOnSalesCents != 0L || it.gstOnPurchasesCents != 0L }
}

/** The statement for the quarter that has just ended, until its due date passes. Null when not registered. */
fun HarpyData.basToLodge(today: Long): Bas? {
    if (!settings.gstRegistered) return null
    val last = Quarter.of(Quarter.of(today).firstDay - 1)
    return basQuarters(last.year, today).firstOrNull { it.quarter == last && today <= it.quarter.dueDay }
}
