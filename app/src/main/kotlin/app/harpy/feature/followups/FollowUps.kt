package app.harpy.feature.followups

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.FollowUp
import app.harpy.data.FollowUpKind
import app.harpy.data.HarpyData
import app.harpy.domain.asLongDate
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.domain.toDate
import app.harpy.feature.invoices.forWhat
import app.harpy.feature.invoices.greeting
import app.harpy.feature.invoices.signOff

/*
 * Which clients are worth writing to, and what to say. Nothing is ever sent from here: the harpist
 * reads and sends each message. Funerals are left out of all of it.
 */

/** An enquiry or quote with no answer for this long has gone quiet. */
const val QUIET_DAYS = 7
private val THANKS_DAYS = 2..30
private const val ANNIVERSARY_NOTICE_DAYS = 7

data class ToFollowUp(
    val kind: FollowUpKind,
    /** A booking, or an invoice for a quote. */
    val recordId: Long,
    val clientId: Long,
    val title: String,
    val detail: String,
    val subject: String,
    val message: String,
    /** When to bring it up again once it has been dealt with. Null is never. */
    val doneUntil: Long?,
)

/** Everything to follow up, the most pressing kind first. */
fun HarpyData.toFollowUp(today: Long): List<ToFollowUp> {
    val answered = followUps.associateBy { it.kind to it.recordId }
    val all = buildList {
        if (settings.followQuiet) { addAll(quietEnquiries(today)); addAll(quietQuotes(today)) }
        if (settings.followThanks) addAll(thanks(today))
        if (settings.followAnniversaries) addAll(anniversaries(today))
    }
    return all.filter { item ->
        val answer = answered[item.kind to item.recordId]
        answer == null || answer.nextOn?.let { it <= today } == true
    }
}

fun ToFollowUp.done() = FollowUp(kind, recordId, doneUntil)
fun ToFollowUp.askLater(today: Long) = FollowUp(kind, recordId, today + QUIET_DAYS)
fun ToFollowUp.stop() = FollowUp(kind, recordId, null)

private fun HarpyData.nameOf(clientId: Long?): String = client(clientId)?.name.orEmpty().ifBlank { "a client" }
private fun HarpyData.letter(clientId: Long, body: String) = greeting(client(clientId)) + "\n\n" + body + "\n\n" + signOff()

/** A run of bookings counts once, by the [pick]ed one. */
private fun List<Booking>.oncePerRun(pick: (List<Booking>) -> Booking): List<Booking> = groupBy { it.seriesId ?: -it.id }.values.map(pick)

private fun HarpyData.quotesFor(bookingId: Long) = invoicesFor(bookingId).filter { it.kind == DocumentKind.QUOTE }

/** Once a quote has gone out, the quote is what to ask about. */
private fun HarpyData.quietEnquiries(today: Long): List<ToFollowUp> = bookings
    .filter { it.status == BookingStatus.ENQUIRY && it.type != BookingType.FUNERAL && it.clientId != null && it.date >= today }
    .oncePerRun { run -> run.minBy { it.date } }
    .filter { booking -> booking.addedOn != null && booking.addedOn <= today - QUIET_DAYS }
    .filter { booking -> quotesFor(booking.id).none { it.status == DocumentStatus.SENT && it.dueDate >= today } }
    .sortedBy { it.date }
    .map { booking ->
        val about = if (booking.type == BookingType.LESSON) " about harp lessons" else " about harp music${booking.forWhat()}"
        ToFollowUp(
            FollowUpKind.ENQUIRY, booking.id, booking.clientId!!, "No answer yet from ${nameOf(booking.clientId)}",
            "${titleOf(booking)}, ${booking.date.asShortDate(today)}. Enquiry added ${booking.addedOn!!.asShortDate(today)}.",
            if (booking.type == BookingType.LESSON) "Harp lessons" else "Harp music for ${booking.date.asLongDate()}",
            letter(booking.clientId, "I'm just checking in$about. Would you still like to go ahead? I'm happy to answer any questions."),
            doneUntil = today + QUIET_DAYS,
        )
    }

private fun HarpyData.quietQuotes(today: Long): List<ToFollowUp> = invoices
    .filter { it.kind == DocumentKind.QUOTE && it.status == DocumentStatus.SENT && it.issueDate <= today - QUIET_DAYS && it.dueDate >= today }
    .filter { quote -> booking(quote.bookingId).let { it == null || it.status != BookingStatus.CANCELLED && it.type != BookingType.FUNERAL && it.date >= today } }
    .sortedBy { it.dueDate }
    .map { quote ->
        ToFollowUp(
            FollowUpKind.QUOTE, quote.id, quote.clientId, "No answer yet from ${nameOf(quote.clientId)}",
            "Quote ${quote.number} was sent ${quote.issueDate.asShortDate(today)}. Valid until ${quote.dueDate.asShortDate(today)}.",
            "Quote ${quote.number}",
            letter(
                quote.clientId,
                "I'm just checking that you received my quote${booking(quote.bookingId).forWhat()}. It's valid until ${quote.dueDate.asLongDate()}. Please let me know if you'd like to go ahead, or if you have any questions.",
            ),
            doneUntil = today + QUIET_DAYS,
        )
    }

/** One message to each client, about the last thing the harpist played for them. A regular booking gets one at the end of its run. */
private fun HarpyData.thanks(today: Long): List<ToFollowUp> = bookings
    .filter { it.clientId != null && it.type != BookingType.LESSON && it.type != BookingType.FUNERAL }
    .filter { it.status == BookingStatus.CONFIRMED || it.status == BookingStatus.COMPLETED }
    .oncePerRun { run -> run.maxBy { it.date } }
    .filter { (today - it.date).let { days -> days in THANKS_DAYS.first.toLong()..THANKS_DAYS.last.toLong() } }
    .groupBy { it.clientId }.values.map { of -> of.maxBy { it.date } }
    .sortedByDescending { it.date }
    .map { booking ->
        val where = if (booking.venue.isBlank()) "" else " at ${booking.venue.trim()}"
        val opening = when {
            booking.type == BookingType.WEDDING -> "Congratulations again, and thank you for having me play at your wedding$where."
            booking.title.isNotBlank() -> "Thank you for having me play for ${booking.title.trim()}$where."
            else -> "Thank you for having me play$where."
        }
        val review = settings.reviewLink.trim().let { if (it.isEmpty()) "" else "\n\nIf you have a moment, a short review would mean a lot to me:\n$it" }
        ToFollowUp(
            FollowUpKind.THANKS, booking.id, booking.clientId!!, "Thank ${nameOf(booking.clientId)}",
            "${titleOf(booking)}, ${booking.date.asShortDate(today)}", "Thank you",
            letter(booking.clientId, "$opening I hope you enjoyed the day.$review"),
            doneUntil = null,
        )
    }

private fun HarpyData.anniversaries(today: Long): List<ToFollowUp> = bookings
    .filter { it.type == BookingType.WEDDING && it.clientId != null && it.status != BookingStatus.CANCELLED && it.status != BookingStatus.ENQUIRY }
    .mapNotNull { booking ->
        val wedding = booking.date.toDate()
        // The next one, which is the wedding day itself in the year of the wedding.
        val years = (0L..1).map { today.toDate().year - wedding.year + it }.firstOrNull { it >= 1 && wedding.plusYears(it).toEpochDay() >= today } ?: return@mapNotNull null
        val day = wedding.plusYears(years).toEpochDay()
        if (day - today > ANNIVERSARY_NOTICE_DAYS) return@mapNotNull null
        val ordinal = ordinal(years)
        day to ToFollowUp(
            FollowUpKind.ANNIVERSARY, booking.id, booking.clientId!!, "${ordinal.replaceFirstChar { it.uppercase() }} wedding anniversary, ${nameOf(booking.clientId)}",
            listOf(day.asRelativeDate(today), booking.venue.trim()).filter { it.isNotEmpty() }.joinToString(", "), "Happy anniversary",
            letter(booking.clientId, "Happy $ordinal anniversary! It was lovely to play at your wedding${if (booking.venue.isBlank()) "" else " at ${booking.venue.trim()}"}, and I hope you have a wonderful day."),
            doneUntil = day + 1,
        )
    }
    .sortedBy { it.first }.map { it.second }

private fun ordinal(n: Long): String = when {
    n <= 10 -> listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")[n.toInt() - 1]
    n % 100 in 11..13 -> "${n}th"
    else -> n.toString() + when (n % 10) { 1L -> "st"; 2L -> "nd"; 3L -> "rd"; else -> "th" }
}
