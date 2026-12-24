package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.data.TimeOff
import app.harpy.domain.asLongDate

/* Days the harpist isn't working. Weekly bookings can step over them, and a booking that falls on one says so. */

fun TimeOff.name(): String = title.trim().ifEmpty { "Time off" }

/** "3 January 2027", or "20 December 2026 to 1 February 2027". */
fun TimeOff.days(): String = if (firstDay == lastDay) firstDay.asLongDate() else "${firstDay.asLongDate()} to ${lastDay.asLongDate()}"

fun List<TimeOff>.on(day: Long): TimeOff? = firstOrNull { day in it.firstDay..it.lastDay }

/** What the harpist agreed to do in this time off, and may want to move or cancel. Finished bookings are left out. */
fun HarpyData.bookingsIn(timeOff: TimeOff, today: Long): List<Booking> = bookings.filter {
    it.date in maxOf(timeOff.firstDay, today)..timeOff.lastDay && (it.status == BookingStatus.CONFIRMED || it.status == BookingStatus.ENQUIRY)
}

/** Lessons can be cancelled together. Anything else needs a word with the client first. */
fun List<Booking>.lessons(): List<Booking> = filter { it.type == BookingType.LESSON }

/** Which time off to show: what is on now or still to come, soonest first. */
fun List<TimeOff>.ahead(today: Long): List<TimeOff> = filter { it.lastDay >= today }.sortedBy { it.firstDay }
