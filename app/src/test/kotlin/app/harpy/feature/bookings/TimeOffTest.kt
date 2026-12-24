package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.data.TimeOff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class TimeOffTest {
    /** Term 2 starts on Tuesday 20 April 2027, and the July holidays come before its end. */
    private val tuesday = LocalDate.of(2027, 6, 22).toEpochDay()
    private val july = TimeOff(1, LocalDate.of(2027, 7, 3).toEpochDay(), LocalDate.of(2027, 7, 18).toEpochDay(), "July holidays")
    private val lessons = BookingForm(Booking(type = BookingType.LESSON, date = tuesday), everyWeeks = 1, times = 5)

    private fun dates(form: BookingForm, timeOff: List<TimeOff> = listOf(july)) = form.bookings(timeOff).map { it.date - tuesday }

    @Test fun aRunStepsOverTimeOffAndKeepsItsLength() {
        assertEquals(listOf(0L, 7, 28, 35, 42), dates(lessons))
        assertEquals(listOf(tuesday + 14, tuesday + 21), lessons.daysOff(listOf(july)))
        assertEquals("unless they work through it", listOf(0L, 7, 14, 21, 28), dates(lessons.copy(skipTimeOff = false)))
        assertEquals("and they can see what that includes", 2, lessons.copy(skipTimeOff = false).daysOff(listOf(july)).size)
        assertEquals(listOf(0L, 7, 14, 21, 28), dates(lessons, emptyList()))
        assertEquals("every second week", listOf(0L, 28, 42, 56, 70), dates(lessons.copy(everyWeeks = 2)))
    }

    @Test fun theFirstAndLastDaysAreOffToo() {
        assertEquals(listOf(7L, 14, 21, 28, 35), dates(lessons, listOf(TimeOff(1, tuesday - 5, tuesday))))
        assertEquals(listOf(7L, 14, 21, 28, 35), dates(lessons, listOf(TimeOff(1, tuesday, tuesday + 5))))
        assertEquals("time off after the last one makes no difference", emptyList<Long>(), lessons.daysOff(listOf(TimeOff(1, tuesday + 35, tuesday + 40))))
    }

    @Test fun oneBookingIsLeftWhereItIs() {
        val one = lessons.copy(everyWeeks = 0, booking = lessons.booking.copy(date = july.firstDay))
        assertEquals(listOf(july.firstDay), one.bookings(listOf(july)).map { it.date })
        assertEquals(emptyList<Long>(), one.daysOff(listOf(july)))
        val stored = lessons.copy(booking = lessons.booking.copy(id = 4, date = july.firstDay))
        assertEquals("nor is one that is being changed", listOf(july.firstDay), stored.bookings(listOf(july)).map { it.date })
    }

    @Test fun whatIsBookedInItIsFound() {
        fun booking(id: Long, day: Long, status: BookingStatus = BookingStatus.CONFIRMED, type: BookingType = BookingType.LESSON) = Booking(id, type = type, status = status, date = day)
        val data = HarpyData(
            timeOff = listOf(july),
            bookings = listOf(
                booking(1, july.firstDay - 1), booking(2, july.firstDay), booking(3, july.lastDay), booking(4, july.lastDay + 1),
                booking(5, july.firstDay + 2, BookingStatus.CANCELLED), booking(6, july.firstDay + 3, BookingStatus.ENQUIRY, BookingType.WEDDING), booking(7, july.firstDay, BookingStatus.COMPLETED),
            ),
        )
        assertEquals(listOf(2L, 3, 6), data.bookingsIn(july, tuesday).map { it.id })
        assertEquals("the weddings are for the harpist to sort out", listOf(2L, 3), data.bookingsIn(july, tuesday).lessons().map { it.id })
        assertEquals("days that have gone aren't", listOf(3L, 6), data.bookingsIn(july, july.firstDay + 1).map { it.id })
        assertEquals("July holidays", data.timeOff.on(july.lastDay)?.name())
        assertNull(data.timeOff.on(july.lastDay + 1))
        assertEquals("Time off", TimeOff(2, 0, 0, " ").name())
        assertEquals("3 July 2027 to 18 July 2027", july.days())
        assertEquals("3 July 2027", july.copy(lastDay = july.firstDay).days())
        assertEquals(listOf(july), listOf(july, TimeOff(2, tuesday - 9, tuesday - 1)).ahead(tuesday))
    }
}
