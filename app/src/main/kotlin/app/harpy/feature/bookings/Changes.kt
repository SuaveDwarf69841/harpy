package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.HarpyData
import app.harpy.data.UntoldChange
import app.harpy.domain.asLongDate
import app.harpy.domain.asTime
import app.harpy.feature.invoices.greeting
import app.harpy.feature.invoices.kindOfEvent
import app.harpy.feature.invoices.signOff
import app.harpy.feature.paper.filled

/*
 * Bookings that have moved or been called off since their client last heard about them. Harpy keeps
 * what the client was told, writes the message, and waits for the harpist to say that they know. It
 * never sends anything.
 */

/** The day, time and place, as a client would want to know them. */
private data class WhenAndWhere(val date: Long, val startMinute: Int, val venue: String)

private fun Booking.whenAndWhere() = WhenAndWhere(date, startMinute, venue.trim())
private fun UntoldChange.whenAndWhere() = WhenAndWhere(date, startMinute, venue.trim())

/** Whether a client who was told [before] would want to hear about [after]. Filling in a venue that was missing isn't news. */
private fun isNews(before: WhenAndWhere, after: WhenAndWhere): Boolean =
    before.date != after.date || before.startMinute != after.startMinute || before.venue.isNotEmpty() && after.venue.isNotEmpty() && before.venue != after.venue

/** What to remember when a booking changes, or null when the client doesn't need to hear about it. Enquiries are still being talked about. */
fun toRemember(before: Booking, after: Booking, today: Long): UntoldChange? = UntoldChange(before.id, before.date, before.startMinute, before.venue).takeIf {
    before.status == BookingStatus.CONFIRMED && before.clientId != null && before.clientId == after.clientId && before.date >= today &&
        (after.status == BookingStatus.CANCELLED || after.status == BookingStatus.CONFIRMED && isNews(before.whenAndWhere(), after.whenAndWhere()))
}

/** One booking that changed, and what the client was [told] before. */
data class Change(val booking: Booking, val told: UntoldChange) {
    val isCancelled: Boolean get() = booking.status == BookingStatus.CANCELLED
}

/** Everything to tell one client, soonest first, so that one message covers it. */
data class ToTell(val client: Client, val changes: List<Change>, val subject: String, val message: String)

/** Clients who don't know about a change yet. Once the day has gone there is nothing left to tell. */
fun HarpyData.toTell(today: Long): List<ToTell> = untoldChanges
    .mapNotNull { told -> booking(told.bookingId)?.let { Change(it, told) } }
    .filter { (booking, told) ->
        val stillNews = when (booking.status) {
            BookingStatus.CANCELLED -> told.date >= today
            BookingStatus.CONFIRMED -> maxOf(told.date, booking.date) >= today && isNews(told.whenAndWhere(), booking.whenAndWhere())
            else -> false
        }
        stillNews && client(booking.clientId) != null
    }
    .groupBy { it.booking.clientId }.map { (clientId, changes) ->
        val client = client(clientId)!!
        val sorted = changes.sortedWith(compareBy({ it.told.date }, { it.told.startMinute }))
        ToTell(client, sorted, subjectFor(sorted), greeting(client) + "\n\n" + wordsFor(sorted) + "\n\n" + signOff())
    }
    .sortedBy { it.changes.first().told.date }

/** "Isla's harp lesson" or "my booking for your wedding". */
private fun HarpyData.what(booking: Booking): String {
    if (booking.type != BookingType.LESSON) {
        val event = booking.kindOfEvent()
        return "my booking for ${if (event == booking.title.trim()) event else "your ${event.lowercase()}"}"
    }
    val student = student(booking.studentId)?.name?.trim()?.substringBefore(' ').orEmpty()
    val theirOwn = student.isEmpty() || student == client(booking.clientId)?.name?.trim()?.substringBefore(' ')
    return if (theirOwn) "your harp lesson" else "$student's harp lesson"
}

private fun WhenAndWhere.text(place: Boolean) = "${date.weekday()} ${date.asLongDate()}, ${startMinute.asTime()}" + if (place && venue.isNotEmpty()) ", at $venue" else ""

private fun List<Change>.areLessons() = all { it.booking.type == BookingType.LESSON }

private fun subjectFor(changes: List<Change>): String {
    val one = changes.singleOrNull()
    val what = if (changes.areLessons()) "harp lesson" else if (one != null) "harp booking" else "harp bookings"
    return when {
        one == null -> "Changes to your ${if (changes.areLessons()) "harp lessons" else what}"
        one.isCancelled -> "Your $what on ${one.told.date.asLongDate()} is cancelled"
        else -> "Change to your $what on ${one.told.date.asLongDate()}"
    }
}

private fun HarpyData.wordsFor(changes: List<Change>): String {
    val one = changes.singleOrNull()
    // The place is only worth saying when it is what changed.
    fun now(change: Change) = change.booking.whenAndWhere().text(place = change.told.venue.trim() != change.booking.venue.trim())
    fun before(change: Change) = change.told.whenAndWhere().text(place = !change.isCancelled && change.told.venue.trim() != change.booking.venue.trim())
    val body = when {
        one == null -> "Here are some changes to ${if (changes.areLessons()) "the harp lessons" else "our bookings"}:\n\n" +
            changes.joinToString("\n\n") { "${before(it)}\n${if (it.isCancelled) "This one is cancelled." else "Now ${now(it)}"}" }
        one.isCancelled -> "This is to confirm that ${what(one.booking)} on ${before(one)} is cancelled."
        else -> "This is to confirm the change to ${what(one.booking)}.\n\nBefore: ${before(one)}\nNow: ${now(one)}"
    }
    return body + "\n\n" + if (changes.all { it.isCancelled }) "Please let me know if you have any questions." else "Please let me know if that doesn't suit you."
}

/** "You moved it from Tuesday 3 February 2027, 4:00 pm." for the harpist, on the booking itself or in a list of clients. */
fun ToTell.summary(): String {
    val one = changes.singleOrNull()
    val cancelled = changes.count { it.isCancelled }
    val moved = changes.size - cancelled
    return when {
        one == null -> listOf(
            if (moved > 0) "$moved changed" else "", if (cancelled > 0) "$cancelled cancelled" else "",
        ).filled().joinToString(" and ").let { "$it. One message covers them all." }
        one.isCancelled -> "You cancelled ${one.told.whenAndWhere().text(place = false)}."
        else -> "It was ${one.told.whenAndWhere().text(place = one.told.date == one.booking.date && one.told.startMinute == one.booking.startMinute)}."
    }
}
