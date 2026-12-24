package app.harpy.feature.phonecalendar

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.HarpyData
import app.harpy.domain.blockTime
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.feature.bookings.clock
import app.harpy.feature.bookings.daySteps

/** A booking as it will look in the phone's calendar. Times are minutes since the epoch, local time. */
data class EventText(val title: String, val location: String, val description: String, val start: Long, val end: Long, val tentative: Boolean)

/** Marks an event as Harpy's own. It is part of the description because that survives a trip through Google's servers. */
fun eventMark(key: String, bookingId: Long) = "[Harpy $key-$bookingId]"

/** The booking an event was made from, or null if Harpy with this [key] didn't make it. */
fun bookingIdIn(description: String?, key: String): Long? =
    if (key.isBlank()) null else Regex("\\[Harpy ${Regex.escape(key)}-(\\d{1,18})]").find(description.orEmpty())?.groupValues?.get(1)?.toLong()

/** Only what the harpist agreed to copy goes in here. */
fun HarpyData.eventFor(booking: Booking, link: CalendarLink): EventText {
    val block = booking.timeBlock()
    val client = client(booking.clientId)
    val steps = booking.daySteps()
    val name = if (link.names) titleOf(booking) else booking.type.label
    val startsLater = link.wholeBlock && block.leave != block.start
    val details = listOfNotNull(
        steps.takeIf { it.size > 2 }?.joinToString("\n") { "${booking.clock(it.at)}  ${it.label}" },
        client?.phone?.takeIf { link.phone && it.isNotBlank() }?.let { "${if (link.names) client.name else "Client"}: $it" },
        booking.accessNotes.labelled("Getting the harp in", link),
        booking.runningOrder.labelled("Running order", link),
        booking.dressCode.labelled("Dress code", link),
        booking.notes.labelled("Notes", link),
        "Added by Harpy. Make changes in Harpy, not here.\n${eventMark(settings.calendarKey, booking.id)}",
    )
    return EventText(
        title = (if (booking.status == BookingStatus.ENQUIRY) "Enquiry: " else "") + name + if (startsLater) " (${block.start.blockTime()})" else "",
        location = if (link.venue) listOf(booking.venue, booking.address).filter { it.isNotBlank() }.joinToString(", ") else "",
        description = details.joinToString("\n\n"),
        start = if (link.wholeBlock) block.leave else block.start,
        end = if (link.wholeBlock) block.home else block.end,
        tentative = booking.status == BookingStatus.ENQUIRY,
    )
}

private fun String.labelled(label: String, link: CalendarLink): String? = if (link.notes && isNotBlank()) "$label: ${trim()}" else null

/**
 * Bookings from today on, plus older ones whose copy is still in the calendar. History isn't poured
 * into the calendar, and an old event that was cleared out there doesn't come back.
 */
fun HarpyData.bookingsToCopy(inCalendar: Set<Long>, today: Long): List<Booking> =
    bookings.filter { it.isActive && (it.date >= today || it.id in inCalendar) }
