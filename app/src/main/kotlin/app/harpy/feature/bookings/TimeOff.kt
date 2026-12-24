package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.data.TimeOff
import app.harpy.domain.asLongDate
import app.harpy.domain.notOver

/* Days the harpist isn't working. Weekly bookings can step over them, and a booking that falls on one says so. */

fun TimeOff.name(): String = title.trim().ifEmpty { "Time off" }

/** "3 January 2027", or "20 December 2026 to 1 February 2027". */
fun TimeOff.days(): String = if (firstDay == lastDay) firstDay.asLongDate() else "${firstDay.asLongDate()} to ${lastDay.asLongDate()}"

fun List<TimeOff>.on(day: Long): TimeOff? = firstOrNull { day in it.firstDay..it.lastDay }

/** What the harpist agreed to do in this time off, and may want to move or cancel. Anything that has already happened is left out, even if it was only this morning. */
fun HarpyData.bookingsIn(timeOff: TimeOff, today: Long, minute: Int): List<Booking> = bookings.notOver(today, minute).filter {
    it.date in timeOff.firstDay..timeOff.lastDay && (it.status == BookingStatus.CONFIRMED || it.status == BookingStatus.ENQUIRY)
}

/** Lessons in this time off that were cancelled, but whose clients haven't been told, so they can still go ahead after all. */
fun HarpyData.canPutBack(timeOff: TimeOff, today: Long, minute: Int): List<Booking> {
    val untold = untoldChanges.mapTo(mutableSetOf()) { it.bookingId }
    return bookings.notOver(today, minute).filter { it.date in timeOff.firstDay..timeOff.lastDay && it.status == BookingStatus.CANCELLED && it.id in untold }.lessons()
}

/** Bookings in this time off that were cancelled while an invoice still charges for them, each with those invoices. */
fun HarpyData.stillInvoiced(timeOff: TimeOff, today: Long): List<Pair<Booking, List<Invoice>>> = bookings.filter { it.date in timeOff.firstDay..timeOff.lastDay }
    .map { booking -> booking to toSettle(booking, today).mapNotNull { it.document?.invoice }.filter { it.kind == DocumentKind.INVOICE && it.status != DocumentStatus.VOID }.distinct() }
    .filter { it.second.isNotEmpty() }

/** Lessons can be cancelled together. Anything else needs a word with the client first. */
fun List<Booking>.lessons(): List<Booking> = filter { it.type == BookingType.LESSON }

/** Which time off to show: what is on now or still to come, soonest first. */
fun List<TimeOff>.ahead(today: Long): List<TimeOff> = filter { it.lastDay >= today }.sortedBy { it.firstDay }
