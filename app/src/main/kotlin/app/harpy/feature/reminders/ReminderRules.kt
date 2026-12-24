package app.harpy.feature.reminders

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.domain.InvoiceState
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asMoney
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.domain.blockTime
import app.harpy.domain.isActive
import app.harpy.domain.summarise
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.domain.unpaidInvoices
import app.harpy.feature.tax.GST_THRESHOLD_CENTS
import app.harpy.feature.tax.GstLevel
import app.harpy.feature.tax.gstTurnover
import app.harpy.ui.Routes
import java.time.DayOfWeek

/*
 * What to remind the harpist about, and when. No Android code, so all of it can be tested.
 * [today] is an epoch day and [minute] is the time now, in minutes after midnight.
 */

private const val DAY = 24 * 60L
private const val DUE_SOON_DAYS = 3
private const val MOST_PAYMENTS = 4

data class PackingProgress(val packed: Int, val total: Int) {
    val isDone: Boolean get() = total > 0 && packed == total
    val text: String get() = when {
        total == 0 -> "Nothing on the list"
        isDone -> "All packed"
        packed == 0 -> "Nothing packed yet"
        else -> "$packed of $total packed"
    }
}

fun HarpyData.packingProgress(bookingId: Long): PackingProgress = packingFor(bookingId).let { items -> PackingProgress(items.count { it.packed }, items.size) }

/** Things on the usual list that this booking's list doesn't have, for a list that was cut down or made before the usual one changed. */
fun HarpyData.usualItemsMissing(bookingId: Long): List<String> {
    val have = packingFor(bookingId).map { it.label.trim().lowercase() }.toSet()
    return settings.packingTemplate.lines().map { it.trim() }.filter { it.isNotEmpty() && it.lowercase() !in have }
}

/** Bookings to leave for later today or tomorrow, soonest first. */
fun HarpyData.leavingSoon(today: Long, minute: Int): List<Booking> = bookings
    .filter { it.isActive && it.status != BookingStatus.COMPLETED }
    .filter { it.timeBlock().leave in today * DAY + minute until (today + 2) * DAY }
    .sortedBy { it.timeBlock().leave }

/** An enquiry may not go ahead, and a lesson may have moved to the harpist's own home since its list was made. */
private fun HarpyData.stillToPack(booking: Booking): Boolean {
    val progress = packingProgress(booking.id)
    return progress.total > 0 && !progress.isDone && booking.status == BookingStatus.CONFIRMED &&
        (booking.type != BookingType.LESSON || booking.travelMinutes > 0)
}

/** "Leave tomorrow at 1:30 pm", or "Starts ..." when no travel or setup time is set. */
fun Booking.departure(today: Long): String {
    val block = timeBlock()
    val day = Math.floorDiv(block.leave, DAY)
    val word = when (day - today) { 0L -> "today"; 1L -> "tomorrow"; else -> day.asShortDate(today) }
    return "${if (block.leave == block.start) "Starts" else "Leave"} $word at ${block.leave.blockTime()}"
}

private fun HarpyData.owes(summary: InvoiceSummary): String {
    val who = client(summary.invoice.clientId)?.name.orEmpty().ifBlank { "A client" }
    val due = summary.nextDue!!
    return if (due.isDeposit) "$who owes a ${due.cents.asMoney()} deposit" else "$who owes ${due.cents.asMoney()}"
}

private fun dueText(summary: InvoiceSummary, today: Long): String {
    val date = summary.nextDue!!.date
    val number = summary.invoice.number
    return when (date - today) {
        0L -> "$number is due today"
        1L -> "$number is due tomorrow"
        else -> "$number ${if (date < today) "was" else "is"} due ${date.asShortDate(today)}"
    }
}

/** The "Needs attention" list on Home, most pressing first: packing for today, late payments, packing for tomorrow, payments due soon, GST. */
fun HarpyData.needsAttention(today: Long, minute: Int): List<Attention> {
    val (packToday, packTomorrow) = leavingSoon(today, minute).filter(::stillToPack).map { booking ->
        Attention(
            "Pack for ${titleOf(booking)}", "${packingProgress(booking.id).text}. ${booking.departure(today)}.", Routes.packing(booking.id),
            urgent = booking.timeBlock().leave < (today + 1) * DAY,
        )
    }.partition { it.urgent }

    val payments = unpaidInvoices(today).filter { it.nextDue!!.date <= today + DUE_SOON_DAYS }
    val shown = if (payments.size <= MOST_PAYMENTS) payments else payments.take(MOST_PAYMENTS - 1)
    val (late, dueSoon) = shown.map { Attention(owes(it), dueText(it, today), Routes.invoice(it.invoice.id), urgent = it.state == InvoiceState.OVERDUE) }
        .partition { it.urgent }
    val rest = payments.drop(shown.size)
    val more = if (rest.isEmpty()) emptyList() else listOf(
        Attention(
            "${rest.size} more payments due", "${rest.sumOf { it.nextDue!!.cents }.asMoney()} altogether", Routes.MONEY,
            urgent = rest.any { it.state == InvoiceState.OVERDUE },
        ),
    )
    return packToday + late + packTomorrow + dueSoon + more + listOfNotNull(gstAttention(today))
}

private fun HarpyData.gstAttention(today: Long): Attention? {
    val turnover = gstTurnover(today) ?: return null
    return when (turnover.level) {
        GstLevel.CLEAR -> null
        GstLevel.NEAR -> Attention("Getting close to the GST limit", "${turnover.highestCents.asMoney()} of ${GST_THRESHOLD_CENTS.asMoney()} in 12 months", Routes.TAX)
        GstLevel.REACHED -> Attention(
            "You may need to register for GST", "Your sales have reached ${GST_THRESHOLD_CENTS.asMoney()} in 12 months. See Tax for what to do.", Routes.TAX, urgent = true,
        )
    }
}

/** One notification. The first line shows when it is collapsed. */
data class Notice(val title: String, val lines: List<String>, val route: String, val packingRoute: String? = null)

/** What the daily check should say, if anything. */
fun HarpyData.dailyNotices(today: Long, minute: Int): List<Notice> =
    leavingSoon(today, minute).map { bookingNotice(it, today) } + listOfNotNull(latePaymentsNotice(today))

/** Gives the date as well as "Tomorrow", because it might not be read until the next morning. */
private fun HarpyData.bookingNotice(booking: Booking, today: Long): Notice {
    val block = booking.timeBlock()
    val date = booking.date.asShortDate(today)
    val day = booking.date.asRelativeDate(today).let { if (it == date) date else "$it, $date" }
    val times = when {
        block.leave == block.start -> "Starts at ${block.start.blockTime()}"
        Math.floorDiv(block.leave, DAY) == booking.date -> "Leave at ${block.leave.blockTime()}, starts at ${block.start.blockTime()}"
        else -> "${booking.departure(today)}, starts at ${block.start.blockTime()}"
    }
    val owing = invoicesFor(booking.id).map { summarise(it, today) }.filter { it.nextDue != null }.sumOf { it.owingCents }
    val pack = stillToPack(booking)
    return Notice(
        titleOf(booking),
        listOfNotNull(
            "$day. $times.",
            booking.venue.ifBlank { null },
            "Still an enquiry, not confirmed.".takeIf { booking.status == BookingStatus.ENQUIRY },
            "${packingProgress(booking.id).text}.".takeIf { pack },
            "${owing.asMoney()} still to be paid.".takeIf { owing > 0 },
        ),
        Routes.booking(booking.id),
        Routes.packing(booking.id).takeIf { pack },
    )
}

/** Late payments are mentioned the day after the due date and then every Monday, so the reminder stays worth reading. Home always lists them. */
private fun HarpyData.latePaymentsNotice(today: Long): Notice? {
    val late = unpaidInvoices(today).filter { it.state == InvoiceState.OVERDUE }
    if (late.isEmpty() || (today.toDate().dayOfWeek != DayOfWeek.MONDAY && late.none { it.nextDue!!.date == today - 1 })) return null
    val only = late.singleOrNull()
    return if (only != null) Notice(owes(only), listOf("${dueText(only, today)}."), Routes.invoice(only.invoice.id))
    else Notice("${late.size} payments are late", listOf("${late.sumOf { it.nextDue!!.cents }.asMoney()} altogether") + late.map { owes(it) }, Routes.MONEY)
}
