package app.harpy.feature.reminders

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.FollowUpKind
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.data.Settings
import app.harpy.domain.InvoiceState
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asDuration
import app.harpy.domain.asMoney
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.domain.blockTime
import app.harpy.domain.isActive
import app.harpy.domain.summarise
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.domain.unpaidInvoices
import app.harpy.domain.visits
import app.harpy.feature.bookings.summary
import app.harpy.feature.followups.title
import app.harpy.feature.followups.toFollowUp
import app.harpy.feature.followups.toTellAbout
import app.harpy.feature.gigs.firstJobText
import app.harpy.feature.gigs.gigAttention
import app.harpy.feature.gigs.gigNotices
import app.harpy.feature.harps.CARE_NOTICE_DAYS
import app.harpy.feature.harps.CareState
import app.harpy.feature.harps.careJobs
import app.harpy.feature.harps.text
import app.harpy.feature.invoices.asDates
import app.harpy.feature.invoices.lessonCount
import app.harpy.feature.invoices.lessonsWaiting
import app.harpy.feature.invoices.needsInvoice
import app.harpy.feature.tax.GST_THRESHOLD_CENTS
import app.harpy.feature.tax.GstLevel
import app.harpy.feature.tax.basToLodge
import app.harpy.feature.tax.gstTurnover
import app.harpy.ui.Routes
import java.time.DayOfWeek

/*
 * What to remind the harpist about, and when. No Android code, so all of it can be tested.
 * today is an epoch day and minute is the time now, in minutes after midnight.
 */

private const val DAY = 24 * 60L
private const val DUE_SOON_DAYS = 3
private const val MOST_PAYMENTS = 4
private const val NOT_INVOICED_DAYS = 14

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
    return usualItems(settings).filter { it.lowercase() !in have }
}

fun usualItems(settings: Settings): List<String> = settings.packingTemplate.lines().map { it.trim() }.filter { it.isNotEmpty() }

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
    return "${if (block.leave == block.start) "Starts" else "Leave"} ${dayInSentence(day, today)} at ${block.leave.blockTime()}"
}

private fun HarpyData.nameOf(clientId: Long): String = client(clientId)?.name.orEmpty().ifBlank { "A client" }

internal fun dayInSentence(day: Long, today: Long): String = when (day - today) { 0L -> "today"; 1L -> "tomorrow"; -1L -> "yesterday"; else -> day.asShortDate(today) }

private fun HarpyData.owes(summary: InvoiceSummary): String {
    val who = nameOf(summary.invoice.clientId)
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

/** The "Needs attention" list on Home, most pressing first. */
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
    val (gigsLate, gigsSoon) = gigAttention(today).partition { it.urgent }
    return packToday + gigsLate + late + packTomorrow + gigsSoon + dueSoon + more + notInvoiced(today) + listOfNotNull(lessonAttention(today)) + endingQuotes(today) + careAttention(today) + listOfNotNull(basAttention(today), gstAttention(today), followUpAttention(today))
}

/** One line however many there are, because none of them is urgent. A quote about to expire is already listed. */
private fun HarpyData.followUpAttention(today: Long): Attention? {
    val ending = quotesEnding(today).map { it.id }.toSet()
    val items = toTellAbout(today).map { it.title() to it.summary() } + toFollowUp(today).filterNot { it.kind == FollowUpKind.QUOTE && it.recordId in ending }.map { it.title to it.detail }
    val (title, detail) = items.singleOrNull() ?: return if (items.isEmpty()) null else Attention("${items.size} clients to write to", "Messages are ready for you to check and send", Routes.FOLLOW_UPS)
    return Attention(title, detail, Routes.FOLLOW_UPS)
}

/** Harpy can't know whether it has been lodged, so this only says when it is due. */
private fun HarpyData.basAttention(today: Long): Attention? = basToLodge(today)?.let {
    Attention("Activity statement due ${dayInSentence(it.quarter.dueDay, today)}", "GST for ${it.quarter.label}", Routes.TAX)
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

/** A quote the client can still accept, but not for much longer. */
private fun HarpyData.quotesEnding(today: Long): List<Invoice> = invoices
    .filter { it.kind == DocumentKind.QUOTE && it.status == DocumentStatus.SENT && it.dueDate in today..today + DUE_SOON_DAYS }

private fun HarpyData.endingQuotes(today: Long): List<Attention> = quotesEnding(today)
    .sortedBy { it.dueDate }
    .map { Attention("${it.number} for ${nameOf(it.clientId)} is about to expire", "Last day is ${dayInSentence(it.dueDate, today)}", Routes.invoice(it.id)) }

/** Bookings from the last fortnight that were never invoiced. */
private fun HarpyData.notInvoiced(today: Long): List<Attention> = bookings
    .filter { it.isActive && it.status != BookingStatus.ENQUIRY && it.date in today - NOT_INVOICED_DAYS until today }
    .filter { booking -> needsInvoice(booking) }
    .sortedBy { it.date }
    .map { Attention("No invoice yet for ${titleOf(it)}", "Played ${dayInSentence(it.date, today)}", Routes.editInvoice(bookingId = it.id, clientId = it.clientId)) }

/** One line for everyone, because lessons are usually all billed at once. */
private fun HarpyData.lessonAttention(today: Long): Attention? {
    val waiting = lessonsWaiting(today)
    val only = waiting.singleOrNull() ?: return if (waiting.isEmpty()) null else Attention(
        "${lessonCount(waiting.sumOf { it.lessons.size })} to invoice", "For ${waiting.size} clients, the first from ${waiting.first().lessons.first().date.asShortDate(today)}", Routes.LESSONS_TO_BILL,
    )
    return Attention("${only.count} to invoice for ${only.client.name}", only.lessons.map { it.date }.asDates(), Routes.editInvoice(clientId = only.client.id, toBill = true))
}

/** Never urgent: a harp that is overdue for regulation still plays tonight. */
private fun HarpyData.careAttention(today: Long): List<Attention> = harps().flatMap { harp ->
    careJobs(harp.id, today).filter { it.needsAttention }.map { status ->
        if (status.state == CareState.VISIT_PASSED) Attention("Did the visit for ${harp.name} go ahead?", "${status.job.title} ${status.text(today).replaceFirstChar { it.lowercase() }}", Routes.harp(harp.id))
        else Attention("${status.job.title} for ${harp.name}", status.text(today), Routes.harp(harp.id))
    }
}

/** One notification. The first line shows when it is collapsed. */
data class Notice(val title: String, val lines: List<String>, val route: String, val packingRoute: String? = null, val directionsTo: String? = null)

/** What the daily check should say, if anything. */
fun HarpyData.dailyNotices(today: Long, minute: Int): List<Notice> {
    // A teaching day is one notification, however many students there are.
    val (teaching, away) = leavingSoon(today, minute).partition { it.type == BookingType.LESSON && it.travelMinutes == 0 }
    val lessons = teaching.groupBy { it.date }.values.map { if (it.size == 1) bookingNotice(it.single(), today) else lessonsNotice(it, today) }
    return away.map { bookingNotice(it, today) } + lessons + gigNotices(today) + listOfNotNull(latePaymentsNotice(today)) + careNotices(today)
}

/** Gives the date as well as "Tomorrow", because it might not be read until the next morning. */
private fun fullDay(day: Long, today: Long): String {
    val date = day.asShortDate(today)
    return day.asRelativeDate(today).let { if (it == date) date else "$it, $date" }
}

private fun HarpyData.lessonsNotice(lessons: List<Booking>, today: Long): Notice {
    val blocks = lessons.map { it.timeBlock() }
    return Notice(
        "${lessons.size} lessons",
        listOf("${fullDay(lessons.first().date, today)}. From ${blocks.minOf { it.start }.blockTime()} to ${blocks.maxOf { it.end }.blockTime()}.") +
            lessons.map { "${it.timeBlock().start.blockTime()}  ${titleOf(it)}" },
        Routes.CALENDAR,
    )
}

private fun HarpyData.bookingNotice(booking: Booking, today: Long): Notice {
    val block = booking.timeBlock()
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
            "${fullDay(booking.date, today)}. $times.",
            booking.venue.ifBlank { null },
            firstJobText(booking),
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

/** The day before a visit; otherwise four weeks ahead, on the day, and then on the first Monday of each month. */
private fun HarpyData.careNotices(today: Long): List<Notice> = harps().flatMap { harp ->
    careJobs(harp.id, today).mapNotNull { status ->
        val firstMonday = today.toDate().let { it.dayOfWeek == DayOfWeek.MONDAY && it.dayOfMonth <= 7 }
        val line = when (status.state) {
            CareState.BOOKED -> "The visit is ${fullDay(status.job.bookedFor!!, today).replaceFirstChar { it.lowercase() }}.".takeIf { status.job.bookedFor == today + 1 }
            CareState.SOON -> when (status.due - today) {
                0L -> "Due today."
                CARE_NOTICE_DAYS.toLong() -> "${status.text(today)}. A good time to book it in."
                else -> null
            }
            CareState.OVERDUE -> "${status.text(today)}.".takeIf { firstMonday }
            CareState.VISIT_PASSED -> "${status.text(today)}. Add it to the log if it's done.".takeIf { firstMonday }
            CareState.FINE -> null
        }
        line?.let { Notice("${status.job.title} for ${harp.name}", listOf(it), Routes.harp(harp.id)) }
    }
}

/** Confirmed bookings away from home, which are the ones there is a right time to leave for. The harpist is already there for the rest of a visit. */
private val HarpyData.drives: List<Booking> get() = bookings.filter { (it.status == BookingStatus.CONFIRMED || it.status == BookingStatus.COMPLETED) && it.travelMinutes > 0 }
    .visits().map { it.first() }.filter { it.status == BookingStatus.CONFIRMED }

/** When the next "time to leave" alert is due. [now] and the result are in minutes since the epoch, local time, like a TimeBlock. */
fun HarpyData.nextLeaveAlert(now: Long): Long? {
    val lead = settings.leaveAlertMinutes
    return if (lead <= 0) null else drives.map { it.timeBlock().leave - lead }.filter { it > now }.minOrNull()
}

/** Bookings to leave for within the alert time chosen in Settings, with when to leave. A late alert is still worth having until then. */
fun HarpyData.leaveNotices(now: Long): List<Pair<Long, Notice>> = drives.filter { now in it.timeBlock().leave - settings.leaveAlertMinutes until it.timeBlock().leave }.map { booking ->
    val block = booking.timeBlock()
    val pack = stillToPack(booking)
    block.leave to Notice(
        "Leave at ${block.leave.blockTime()}",
        listOfNotNull(
            listOf(titleOf(booking), booking.venue).filter { it.isNotBlank() }.joinToString(", "),
            "Starts at ${block.start.blockTime()}, ${booking.travelMinutes.asDuration()} away.",
            booking.accessNotes.trim().ifBlank { null },
            "${packingProgress(booking.id).text}.".takeIf { pack },
        ),
        Routes.booking(booking.id),
        Routes.packing(booking.id).takeIf { pack },
        listOf(booking.venue, booking.address).filter { it.isNotBlank() }.joinToString(", ").ifBlank { null },
    )
}
