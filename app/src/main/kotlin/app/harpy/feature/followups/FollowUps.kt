package app.harpy.feature.followups

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.FollowUp
import app.harpy.data.FollowUpKind
import app.harpy.data.HarpyData
import app.harpy.data.genreNames
import app.harpy.domain.asLongDate
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.bookings.clock
import app.harpy.feature.bookings.playingTimes
import app.harpy.feature.bookings.weekday
import app.harpy.feature.invoices.forWhat
import app.harpy.feature.invoices.greeting
import app.harpy.feature.invoices.isForOthers
import app.harpy.feature.invoices.kindOfEvent
import app.harpy.feature.invoices.ownName
import app.harpy.feature.invoices.whose

/*
 * Which clients are worth writing to, and what to say. Nothing is ever sent from here: the harpist
 * reads and sends each message. Funerals are left out of all of it.
 */

/** An enquiry or quote with no answer for this long has gone quiet. */
const val QUIET_DAYS = 7
private val THANKS_DAYS = 2..30
private const val ANNIVERSARY_NOTICE_DAYS = 7
/** The day before is for packing, and too late to change much. */
private val DETAILS_DAYS = 2L..7L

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
        if (settings.followDetails) addAll(detailsToCheck(today))
        if (settings.followThanks) addAll(thanks(today))
        if (settings.followAnniversaries) addAll(anniversaries(today))
    }
    return all.filter { item ->
        val answer = answered[item.kind to item.recordId]
        answer == null || answer.nextOn?.let { it <= today } == true
    }
}

fun ToFollowUp.done() = FollowUp(kind, recordId, doneUntil)
/** A week is too long to wait when the wedding is that close. */
fun ToFollowUp.askLater(today: Long) = FollowUp(kind, recordId, today + if (kind == FollowUpKind.DETAILS) 1 else QUIET_DAYS)
fun ToFollowUp.stop() = FollowUp(kind, recordId, null)

private fun HarpyData.nameOf(clientId: Long?): String = client(clientId)?.name.orEmpty().ifBlank { "a client" }
internal fun HarpyData.letter(clientId: Long, body: String) = greeting(client(clientId)) + "\n\n" + body

/** A run of bookings counts once, by the [pick]ed one. */
private fun List<Booking>.oncePerRun(pick: (List<Booking>) -> Booking): List<Booking> = groupBy { it.seriesId ?: -it.id }.values.map(pick)

private fun HarpyData.quotesFor(bookingId: Long) = invoicesCovering(bookingId).filter { it.kind == DocumentKind.QUOTE }

/** Once a quote has gone out, the quote is what to ask about. */
private fun HarpyData.quietEnquiries(today: Long): List<ToFollowUp> = bookings
    .filter { it.status == BookingStatus.ENQUIRY && it.type != BookingType.FUNERAL && it.clientId != null && it.date >= today }
    .oncePerRun { run -> run.minBy { it.date } }
    .filter { booking -> booking.addedOn != null && booking.addedOn <= today - QUIET_DAYS }
    .filter { booking -> quotesFor(booking.id).none { it.status == DocumentStatus.SENT && it.dueDate >= today } }
    .sortedBy { it.date }
    .map { booking ->
        val about = if (booking.type == BookingType.LESSON) " about harp lessons" else " about harp music${booking.forWhat(whose(booking, booking.clientId))}"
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
    .filter { quote -> bookingsFor(quote).let { of -> of.isEmpty() || of.any { it.status != BookingStatus.CANCELLED && it.type != BookingType.FUNERAL && it.date >= today } } }
    .sortedBy { it.dueDate }
    .map { quote ->
        ToFollowUp(
            FollowUpKind.QUOTE, quote.id, quote.clientId, "No answer yet from ${nameOf(quote.clientId)}",
            "Quote ${quote.number} was sent ${quote.issueDate.asShortDate(today)}. Valid until ${quote.dueDate.asShortDate(today)}.",
            "Quote ${quote.number}",
            letter(
                quote.clientId,
                "I'm just checking that you received my quote${forWhat(quote)}. It's valid until ${quote.dueDate.asLongDate()}. Please let me know if you'd like to go ahead, or if you have any questions.",
            ),
            doneUntil = today + QUIET_DAYS,
        )
    }

/** A week before, so there is still time to sort out a door code or a missing song. A regular booking is only checked before its first day. */
private fun HarpyData.detailsToCheck(today: Long): List<ToFollowUp> = bookings
    .filter { it.type != BookingType.LESSON && it.type != BookingType.FUNERAL && it.status != BookingStatus.CANCELLED }
    .oncePerRun { run -> run.minBy { it.date } }
    .filter { it.status == BookingStatus.CONFIRMED && it.clientId != null && it.date - today in DETAILS_DAYS }
    .sortedBy { it.date }
    .map { booking ->
        ToFollowUp(
            FollowUpKind.DETAILS, booking.id, booking.clientId!!, "Check the details with ${nameOf(booking.clientId)}",
            "${titleOf(booking)}, ${booking.date.asShortDate(today)}", detailsSubject(booking),
            letter(booking.clientId, detailsText(booking)), doneUntil = null,
        )
    }

internal fun HarpyData.detailsSubject(booking: Booking): String = when (booking.type) {
    BookingType.WEDDING -> "${whose(booking, booking.clientId).replaceFirstChar { it.uppercase() }} wedding"
    BookingType.FUNERAL -> "The funeral"
    else -> booking.kindOfEvent()
} + " on ${booking.date.asLongDate()}"

/** What the harpist has written down for the day, and then a question about anything that is still missing. */
internal fun HarpyData.detailsText(booking: Booking): String {
    val block = booking.timeBlock()
    val music = setListFor(booking.id).map { it.title.trim() }.filter { it.isNotEmpty() }
    val place = listOf(booking.venue, booking.address).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
    val known = listOf(
        "Where" to place,
        "When I'll arrive" to if (booking.setupMinutes > 0) "${booking.clock(block.arrive)}, to set up" else "",
        "When I'll play" to booking.playingTimes(),
        "Getting the harp in" to booking.accessNotes.trim(),
        "Details" to booking.runningOrder.trim(),
        "Genre of music" to booking.genreNames,
        "Music" to music.joinToString("\n"),
    ).filter { it.second.isNotEmpty() }.joinToString("\n\n") { (label, text) -> if ('\n' in text) "$label:\n$text" else "$label: $text" }
    val missing = listOfNotNull(
        "where it is".takeIf { place.isEmpty() },
        "the best way to bring the harp in, and where I can park".takeIf { booking.accessNotes.isBlank() },
        // Few other events have one worth asking for.
        "the order of the day".takeIf { booking.runningOrder.isBlank() && booking.type == BookingType.WEDDING },
        (if (booking.genreNames.isEmpty()) "any music you'd like" else "any pieces you'd especially like").takeIf { music.isEmpty() },
    )
    val ask = when (missing.size) {
        0 -> "Please let me know if anything has changed."
        1 -> "Could you also tell me ${missing.single()}? And please let me know if anything has changed."
        else -> "Could you also tell me:\n${missing.joinToString("\n") { "- $it" }}\n\nAnd please let me know if anything has changed."
    }
    val opening = when {
        booking.type == BookingType.WEDDING -> "I'm looking forward to playing at ${whose(booking, booking.clientId)} wedding"
        booking.type == BookingType.FUNERAL -> "I'll be playing at the funeral"
        booking.ownName().isEmpty() -> "I'm looking forward to playing for you"
        else -> "I'm looking forward to playing for ${booking.ownName()}"
    }
    return "$opening on ${booking.date.weekday()} ${booking.date.asLongDate()}. Here is what I have written down.\n\n$known\n\n$ask"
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
        val forOthers = isForOthers(booking)
        val opening = when {
            forOthers -> "Thank you for having me play at the wedding$where."
            booking.type == BookingType.WEDDING -> "Congratulations again, and thank you for having me play at your wedding$where."
            else -> "Thank you for having me play$where."
        }
        val review = settings.reviewLink.trim().let { if (it.isEmpty()) "" else "\n\nIf you have a moment, a short review would mean a lot to me:\n$it" }
        ToFollowUp(
            FollowUpKind.THANKS, booking.id, booking.clientId!!, "Thank ${nameOf(booking.clientId)}",
            "${titleOf(booking)}, ${booking.date.asShortDate(today)}", "Thank you",
            letter(booking.clientId, "$opening I hope ${if (forOthers) "everyone" else "you"} enjoyed the day.$review"),
            doneUntil = null,
        )
    }

private fun HarpyData.anniversaries(today: Long): List<ToFollowUp> = bookings
    .filter { it.type == BookingType.WEDDING && it.clientId != null && it.status != BookingStatus.CANCELLED && it.status != BookingStatus.ENQUIRY && !isForOthers(it) }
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
