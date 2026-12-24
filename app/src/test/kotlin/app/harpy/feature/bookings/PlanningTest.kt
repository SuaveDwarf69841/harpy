package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.Settings
import app.harpy.domain.toDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class PlanningTest {
    private val friday = LocalDate.of(2027, 1, 1).toEpochDay()
    private val settings = Settings(defaultTravelMinutes = 30, defaultSetupMinutes = 45)

    @Test fun calendarIsAlwaysSixWeeksFromAMonday() {
        for (month in 1..12) {
            val days = daysShown(YearMonth.of(2027, month))
            assertEquals(42, days.size)
            assertEquals(DayOfWeek.MONDAY, days.first().toDate().dayOfWeek)
            assertTrue(LocalDate.of(2027, month, 1).toEpochDay() in days.take(7))
            assertTrue(YearMonth.of(2027, month).atEndOfMonth().toEpochDay() in days)
        }
    }

    @Test fun aLateFinishAlsoBlocksTheNextDay() {
        val late = Booking(1, date = friday, startMinute = 20 * 60, endMinute = 23 * 60 + 30, travelMinutes = 45)
        assertEquals(listOf(late), listOf(late).onDay(friday))
        assertEquals("home at 12:15 am on Saturday", listOf(late), listOf(late).onDay(friday + 1))
        assertEquals("12:15 am Sat", late.clock(late.daySteps().last().at))
        // Home on the stroke of midnight leaves the next day clear.
        assertTrue(listOf(late.copy(travelMinutes = 30)).onDay(friday + 1).isEmpty())
        assertTrue(listOf(late.copy(status = BookingStatus.CANCELLED)).onDay(friday + 1).isEmpty())
    }

    @Test fun fullDates() {
        assertEquals("Today, Friday 1 January", friday.asFullDate(friday))
        assertEquals("Tomorrow, Friday 1 January 2027", friday.asFullDate(friday - 1))
        assertEquals("Friday 1 January 2027", friday.asFullDate(friday - 30))
    }

    @Test fun anEarlyStartBlocksTheNightBefore() {
        val early = Booking(1, date = friday, startMinute = 60, endMinute = 120, travelMinutes = 90)
        assertEquals(listOf(early), listOf(early).onDay(friday - 1))
        assertEquals("11:30 pm Thu", early.clock(early.daySteps().first().at))
    }

    @Test fun dayListIsInOrderWithCancelledLast() {
        val cancelled = Booking(1, date = friday, startMinute = 60, endMinute = 120, status = BookingStatus.CANCELLED)
        val evening = Booking(2, date = friday, startMinute = 1200, endMinute = 1260)
        val morning = Booking(3, date = friday, startMinute = 600, endMinute = 660)
        assertEquals(listOf(3L, 2L, 1L), listOf(cancelled, evening, morning).onDay(friday).map { it.id })
    }

    @Test fun dayStepsLeaveOutWhatDoesNotHappen() {
        val wedding = Booking(date = friday, travelMinutes = 45, setupMinutes = 45)
        assertEquals(listOf("Leave", "Arrive and set up", "Start playing", "Finish", "Home"), wedding.daySteps().map { it.label })
        val lesson = Booking(date = friday, type = BookingType.LESSON)
        assertEquals(listOf("Lesson starts", "Lesson ends"), lesson.daySteps().map { it.label })
    }

    @Test fun movingTheStartKeepsTheLength() {
        val booking = Booking(date = friday, startMinute = 15 * 60, endMinute = 17 * 60 + 30)
        assertEquals(12 * 60 + 30, booking.withStart(10 * 60).endMinute)
        val late = booking.withStart(23 * 60)
        assertEquals(90, late.endMinute)
        assertEquals(150, late.playingMinutes)
        assertEquals(150, booking.withStart(21 * 60 + 30).playingMinutes) // finishes exactly at midnight
        assertEquals("11:00 pm to 1:30 am", late.playingTimes())
    }

    @Test fun choosingLessonDropsTheUsualTravelButKeepsWhatWasTyped() {
        val new = newBooking(settings, friday, null)
        assertEquals(listOf(120, 30, 45), listOf(new.playingMinutes, new.travelMinutes, new.setupMinutes))
        val lesson = new.withType(BookingType.LESSON, settings)
        assertEquals(listOf(45, 0, 0), listOf(lesson.playingMinutes, lesson.travelMinutes, lesson.setupMinutes))
        assertEquals(new.copy(type = BookingType.EVENT), lesson.withType(BookingType.EVENT, settings))
        val typed = new.copy(travelMinutes = 10, endMinute = 16 * 60).withType(BookingType.LESSON, settings)
        assertEquals(listOf(60, 10, 0), listOf(typed.playingMinutes, typed.travelMinutes, typed.setupMinutes))
    }

    @Test fun repeatsLandOnTheSameWeekday() {
        val form = BookingForm(Booking(date = friday), everyWeeks = 2, times = 3)
        assertEquals(listOf(friday, friday + 14, friday + 28), form.bookings().map { it.date })
        assertEquals(1, form.copy(everyWeeks = 0).bookings().size)
        assertEquals("editing never adds more", 1, form.copy(booking = Booking(5, date = friday)).bookings().size)
    }

    @Test fun pastVenueFillsInTheLatestDetails() {
        val old = Booking(1, date = 10, venue = "Harbour View Hotel", address = "Old address", travelMinutes = 20)
        val recent = old.copy(id = 2, date = 50, venue = "harbour view hotel ", address = "2 Example Road", travelMinutes = 25, returnKmTenths = 384, accessNotes = "Use the goods lift")
        val history = listOf(old, recent, Booking(3, date = 60, venue = "Chapel"))
        assertEquals(listOf(recent), history.pastVenues("Harb"))
        assertTrue(history.pastVenues("h").isEmpty())
        val filled = Booking(date = 100, venue = "harb").atVenueOf(recent)
        assertEquals(listOf("harbour view hotel", "2 Example Road", "Use the goods lift"), listOf(filled.venue, filled.address, filled.accessNotes))
        assertEquals(25, filled.travelMinutes)
        assertEquals("Mine", Booking(date = 100, accessNotes = "Mine").atVenueOf(recent).accessNotes)
    }

    @Test fun formSaysWhatIsMissing() {
        val ok = BookingForm(Booking(date = friday))
        assertEquals("", ok.problem())
        assertTrue(ok.copy(newClient = Client(name = " ")).problem().isNotEmpty())
        assertTrue(ok.copy(booking = ok.booking.copy(startMinute = 600, endMinute = 600)).problem().isNotEmpty())
    }
}
