package app.harpy.feature.tax

import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.domain.gstIn
import app.harpy.domain.isActive
import app.harpy.domain.summarise
import app.harpy.domain.toDate

/*
 * How close the business is to having to register for GST. The ATO looks at two totals, each before
 * GST: this month and the 11 before it, and this month and the 11 after it. Reaching the threshold
 * with either one starts a 21-day limit to register.
 */

const val GST_THRESHOLD_CENTS = 7_500_000L
const val GST_DAYS_TO_REGISTER = 21

/** Our own early warning, at 80% of the threshold. */
private const val GST_NEAR_CENTS = 6_000_000L

/** A gap this long at the start can just be a month without work. */
private const val SLOW_MONTH_DAYS = 31

enum class GstLevel { CLEAR, NEAR, REACHED }

data class GstTurnover(
    val pastCents: Long,
    /** Only work that is already invoiced or accepted, so the real figure is likely to be higher. */
    val bookedCents: Long,
    /** The day in the past 12 months when sales reached the threshold, if they have. */
    val reachedOn: Long?,
    /** The day of the first sale, when that is too late for the past 12 months to be complete. */
    val startsOn: Long? = null,
) {
    val highestCents: Long get() = maxOf(pastCents, bookedCents)
    val level: GstLevel
        get() = when {
            highestCents >= GST_THRESHOLD_CENTS || reachedOn != null -> GstLevel.REACHED
            highestCents >= GST_NEAR_CENTS -> GstLevel.NEAR
            else -> GstLevel.CLEAR
        }
    val registerBy: Long? get() = reachedOn?.plus(GST_DAYS_TO_REGISTER)
}

private data class Sale(val date: Long, val cents: Long)

/** Null when already registered, because there is nothing left to watch for. */
fun HarpyData.gstTurnover(today: Long): GstTurnover? {
    if (settings.gstRegistered) return null
    val sales = sales(today)
    fun total(days: LongRange) = sales.filter { it.date in days }.sumOf { it.cents }

    val past = monthStart(today, -11)..<monthStart(today, 1)
    val reached = sales.filter { it.date in past && it.date <= today }
        .firstOrNull { total(monthStart(it.date, -11)..it.date) >= GST_THRESHOLD_CENTS }
    return GstTurnover(total(past), total(monthStart(today, 0)..<monthStart(today, 12)), reached?.date, startsOn(past.first, today))
}

private fun HarpyData.sales(today: Long): List<Sale> =
    (invoices.flatMap { salesFrom(it, today) } + otherIncome.map { Sale(it.date, it.amountCents - it.gstCents) }).sortedBy { it.date }

/**
 * The day of the first sale, when it is more than a month after [from]. Someone who had a business
 * before they had Harpy has more to add, or the totals since [from] are too low. Null before there are any.
 */
internal fun HarpyData.startsOn(from: Long, today: Long): Long? = sales(today).firstOrNull()?.date?.takeIf { it > from + SLOW_MONTH_DAYS }

/** An invoice or quote for several bookings counts as an equal part on each of their days. */
private fun HarpyData.salesFrom(invoice: Invoice, today: Long): List<Sale> {
    val sale = saleFrom(invoice, today) ?: return emptyList()
    val days = if (invoice.status == DocumentStatus.SENT || invoice.status == DocumentStatus.ACCEPTED) bookingsOn(invoice.id).filter { it.isActive }.map { it.date } else emptyList()
    return if (days.isEmpty()) listOf(sale) else days.mapIndexed { i, day -> Sale(day, sale.cents * (i + 1) / days.size - sale.cents * i / days.size) }
}

/**
 * Turnover counts a sale when the work is done, not when it is paid for, so this uses the booking's
 * date where there is one. That is why these totals differ from the income on the Tax screen.
 */
private fun HarpyData.saleFrom(invoice: Invoice, today: Long): Sale? {
    val summary = summarise(invoice, today)
    val booking = booking(invoice.bookingId)?.takeIf { it.isActive }
    val ahead = bookingsFor(invoice).filter { it.isActive }
    val beforeGst = summary.totalCents - summary.gstCents
    return when {
        invoice.kind == DocumentKind.INVOICE && invoice.status == DocumentStatus.SENT -> Sale(booking?.date ?: invoice.issueDate, beforeGst)
        // Money kept from a cancelled job, such as a deposit.
        invoice.kind == DocumentKind.INVOICE && invoice.status == DocumentStatus.VOID && summary.paidCents > 0 ->
            Sale(invoice.issueDate, summary.paidCents - if (invoice.includesGst) gstIn(summary.paidCents) else 0)
        // An accepted quote is work to come until an invoice made from it, or for the same booking, takes its place.
        invoice.kind == DocumentKind.QUOTE && invoice.status == DocumentStatus.ACCEPTED && ahead.isNotEmpty() && invoices.none { it.isSent && it.quoteId == invoice.id } &&
            ahead.any { booking -> invoicesCovering(booking.id).none { it.isSent } } -> Sale(ahead.first().date, beforeGst)
        else -> null
    }
}

private val Invoice.isSent: Boolean get() = kind == DocumentKind.INVOICE && status == DocumentStatus.SENT

private fun monthStart(day: Long, monthsLater: Long): Long = day.toDate().withDayOfMonth(1).plusMonths(monthsLater).toEpochDay()
