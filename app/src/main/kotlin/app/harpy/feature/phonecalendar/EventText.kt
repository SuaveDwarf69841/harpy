package app.harpy.feature.phonecalendar

import androidx.compose.ui.graphics.toArgb
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.Client
import app.harpy.data.HarpyData
import app.harpy.data.TimeOff
import app.harpy.data.typeName
import app.harpy.domain.asMoney
import app.harpy.domain.blockTime
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.feature.bookings.clock
import app.harpy.feature.bookings.colourOf
import app.harpy.feature.bookings.daySteps
import app.harpy.feature.bookings.feeFrom
import app.harpy.feature.bookings.name
import app.harpy.feature.clients.emailsOf
import app.harpy.feature.clients.ownLines
import app.harpy.feature.clients.peopleFor
import app.harpy.feature.clients.phonesOf
import app.harpy.feature.clients.who
import app.harpy.feature.paper.filled

/** A booking or time off as it will look in the phone's calendar. Times are minutes since the epoch, local time. */
data class EventText(
    val title: String, val location: String, val description: String, val start: Long, val end: Long, val tentative: Boolean,
    /** The colour it has in Harpy, or 0 for the calendar's own. Kept as plain values, because what was copied is remembered by its hash. */
    val colour: Int = 0,
    /** Google's name for the nearest colour that its calendars allow. */
    val googleColour: String = "",
)

/**
 * What a copy was made from: the id of a booking, or minus the id of some time off, so that the two
 * can be kept together without one being taken for the other.
 */
typealias SourceId = Long

val TimeOff.sourceId: SourceId get() = -id
/** Time off is copied as whole days, and a booking never is. */
val SourceId.isTimeOff: Boolean get() = this < 0

/** Marks an event as Harpy's own. It is part of the description because that survives a trip through Google's servers. */
fun eventMark(key: String, source: SourceId) = if (source.isTimeOff) "[Harpy $key-off-${-source}]" else "[Harpy $key-$source]"

/** What an event was made from, or null if Harpy with this [key] didn't make it. */
fun sourceIn(description: String?, key: String): SourceId? {
    if (key.isBlank()) return null
    val (off, id) = Regex("\\[Harpy ${Regex.escape(key)}-(off-)?(\\d{1,18})]").find(description.orEmpty())?.destructured ?: return null
    return if (off.isEmpty()) id.toLong() else -id.toLong()
}

/** Only what the harpist agreed to copy goes in here. */
fun HarpyData.eventFor(booking: Booking, link: CalendarLink): EventText {
    val block = booking.timeBlock()
    val client = client(booking.clientId)
    val steps = booking.daySteps()
    val name = if (link.names) titleOf(booking) else booking.typeName
    val startsLater = link.wholeBlock && block.leave != block.start
    val details = listOfNotNull(
        steps.takeIf { it.size > 2 }?.joinToString("\n") { "${booking.clock(it.at)}  ${it.label}" },
        client?.let { waysToReach(it, link) }?.ifEmpty { null },
        booking.runningOrder.labelled("Details", link.notes),
        booking.dressCode.labelled("Dress code", link.notes),
        booking.accessNotes.labelled("Getting the harp in", link.notes),
        booking.notes.labelled("Notes", link.notes),
        setListFor(booking.id).filter { it.title.isNotBlank() }.joinToString("\n") { "- " + listOf(it.moment.trim(), it.title.trim()).filter { part -> part.isNotEmpty() }.joinToString(": ") }.takeIf { link.music && it.isNotEmpty() }?.let { "Set list:\n$it" },
        booking.feeCents?.takeIf { link.fee }?.let { fee -> listOf("Fee: ${fee.asMoney()}", booking.feeFrom()).filter { it.isNotEmpty() }.joinToString(", ") },
        "Added by Harpy. Make changes in Harpy, not here.\n${eventMark(settings.calendarKey, booking.id)}",
    )
    return EventText(
        title = (if (booking.status == BookingStatus.ENQUIRY) "Enquiry: " else "") + name + if (startsLater) " (${block.start.blockTime()})" else "",
        location = if (link.venue) listOf(booking.venue, booking.address).filter { it.isNotBlank() }.joinToString(", ") else "",
        description = details.joinToString("\n\n"),
        start = if (link.wholeBlock) block.leave else block.start,
        end = if (link.wholeBlock) block.home else block.end,
        tentative = booking.status == BookingStatus.ENQUIRY,
        colour = colourOf(booking.status).toArgb(),
        googleColour = when (booking.status) { BookingStatus.ENQUIRY -> FLAMINGO; BookingStatus.CONFIRMED -> TOMATO; else -> GRAPHITE },
    )
}

/** "Mia Hart: 0400 000 001" with the rest of hers under it, and then the same for everybody else there is to reach. */
private fun HarpyData.waysToReach(client: Client, link: CalendarLink): String {
    fun lines(who: String, phones: String, emails: String): String =
        listOf(if (link.phone) phones else "", if (link.email) emails else "").filled().joinToString("\n").let { if (it.isEmpty()) "" else "$who: $it" }
    val others = peopleFor(client.id).map { lines(if (link.names) it.who else "Other contact", it.phone, it.email) }
    return (listOf(lines(if (link.names) client.name else "Client", phonesOf(client).ownLines(), emailsOf(client).ownLines())) + others).filled().joinToString("\n\n")
}

/** From the first midnight to the one after the last day. */
fun HarpyData.eventFor(off: TimeOff, link: CalendarLink): EventText = EventText(
    title = if (link.names) off.name() else "Time off", location = "", description = "Added by Harpy. Make changes in Harpy, not here.\n${eventMark(settings.calendarKey, off.sourceId)}",
    start = off.firstDay * DAY, end = (off.lastDay + 1) * DAY, tentative = false,
)

private const val DAY = 24 * 60L

/** The colours of a Google calendar's events are numbered. These are its pink, its red and its grey. */
private const val FLAMINGO = "4"
private const val TOMATO = "11"
private const val GRAPHITE = "8"

private fun String.labelled(label: String, wanted: Boolean): String? = trim().takeIf { wanted && it.isNotEmpty() }?.let { if ('\n' in it) "$label:\n$it" else "$label: $it" }

/**
 * Bookings from today on, plus older ones whose copy is still in the calendar. History isn't poured
 * into the calendar, and an old event that was cleared out there doesn't come back.
 */
fun HarpyData.bookingsToCopy(inCalendar: Set<SourceId>, today: Long): List<Booking> =
    bookings.filter { it.isActive && (it.date >= today || it.id in inCalendar) }

/** The same for time off, when the harpist wants it there. */
fun HarpyData.timeOffToCopy(inCalendar: Set<SourceId>, today: Long, link: CalendarLink): List<TimeOff> =
    if (link.timeOff) timeOff.filter { it.lastDay >= today || it.sourceId in inCalendar } else emptyList()
