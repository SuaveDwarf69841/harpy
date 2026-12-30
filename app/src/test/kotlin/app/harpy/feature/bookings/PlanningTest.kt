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

class PlanningTest {
    private val friday = LocalDate.of(2027, 1, 1).toEpochDay()
    private val settings = Settings(defaultTravelMinutes = 30, defaultSetupMinutes = 45)

    @Test fun aLateFinishSaysTheNextDay() {
        val late = Booking(1, date = friday, startMinute = 20 * 60, endMinute = 23 * 60 + 30, travelMinutes = 45)
        assertEquals("12:15 am Sat", late.clock(late.daySteps().last().at))
    }

    @Test fun fullDates() {
        assertEquals("Today, Friday 1 January", friday.asFullDate(friday))
        assertEquals("Tomorrow, Friday 1 January 2027", friday.asFullDate(friday - 1))
        assertEquals("Friday 1 January 2027", friday.asFullDate(friday - 30))
    }

    @Test fun anEarlyStartSaysTheNightBefore() {
        val early = Booking(1, date = friday, startMinute = 60, endMinute = 120, travelMinutes = 90)
        assertEquals("11:30 pm Thu", early.clock(early.daySteps().first().at))
    }

    @Test fun dayStepsLeaveOutWhatDoesNotHappen() {
        val wedding = Booking(date = friday, travelMinutes = 45, setupMinutes = 45)
        assertEquals(listOf("Leave", "Arrive and set up", "Start playing", "Finish", "Home"), wedding.daySteps().map { it.label })
        val lesson = Booking(date = friday, type = BookingType.LESSON)
        assertEquals(listOf("Lesson starts", "Lesson ends"), lesson.daySteps().map { it.label })
    }

    @Test fun whoseFeeItIsOnlyMattersForAnEnquiry() {
        val enquiry = Booking(1, date = friday, status = BookingStatus.ENQUIRY, feeCents = 50_000)
        assertEquals("Quoted by you", enquiry.feeFrom())
        assertEquals("Proposed by the client", enquiry.copy(feeProposed = true).feeFrom())
        assertEquals("", enquiry.copy(feeCents = null).feeFrom())
        val confirmed = enquiry.copy(status = BookingStatus.CONFIRMED, feeProposed = true)
        assertEquals("" to 50_000L, confirmed.feeFrom() to confirmed.feeCents)
        val again = listOf(confirmed).again(confirmed, friday).booking
        assertEquals("the same again costs the same", 50_000L to false, again.feeCents to again.feeProposed)
    }

    @Test fun aNewFeeGoesOnTheLaterOnesInTheRun() {
        val run = List(4) { Booking(it + 1L, date = friday + 7 * it, status = BookingStatus.ENQUIRY, seriesId = 1, feeCents = 30_000) }.let { it.dropLast(1) + it.last().copy(feeCents = 45_000) }
        val after = run.first().copy(feeCents = 35_000, feeProposed = true)
        assertEquals(listOf(35_000L to true, 35_000L to true, 45_000L to false), run.laterInRun(run.first()).map { it.withSameChange(run.first(), after) }.map { it.feeCents to it.feeProposed })
        assertEquals(2, run.runChange(run.first(), after).count)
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
        assertEquals(listOf(friday, friday + 14, friday + 28), form.bookings(emptyList()).map { it.date })
        assertEquals(1, form.copy(everyWeeks = 0).bookings(emptyList()).size)
        assertEquals("editing never adds more", 1, form.copy(booking = Booking(5, date = friday)).bookings(emptyList()).size)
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
