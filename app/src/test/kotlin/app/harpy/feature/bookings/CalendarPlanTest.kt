package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.TimeOff
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.PhoneEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class CalendarPlanTest {
    private val saturday = LocalDate.of(2027, 3, 6).toEpochDay()
    private fun wedding(id: Long, start: Int, end: Int, travel: Int = 0, day: Long = saturday) =
        Booking(id, "", BookingType.WEDDING, date = day, startMinute = start, endMinute = end, travelMinutes = travel)
    private fun event(from: Int, to: Int, day: Long = saturday, allDay: Boolean = false, busy: Boolean = true) =
        PhoneEvent(1, "Dentist", day * 1440 + from, day * 1440 + to, allDay, busy, "Personal", 0, 0)

    @Test fun weeksStartOnMonday() {
        for (day in saturday - 400..saturday + 400) {
            assertEquals(DayOfWeek.MONDAY, day.monday.toDate().dayOfWeek)
            assertTrue(day - day.monday in 0..6)
        }
    }

    @Test fun monthNames() {
        val today = LocalDate.of(2026, 12, 24).toEpochDay()
        fun week(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day).toEpochDay().monday.let { monthName(it, it + 6, today) }
        assertEquals("December", week(2026, 12, 24))
        assertEquals("Dec to Jan", week(2026, 12, 30))
        assertEquals("January 2027", week(2027, 1, 6))
        assertEquals("Mar to Apr 2027", week(2027, 4, 1))
    }

    @Test fun briefTimesLeaveOutWhatIsPlain() {
        fun times(from: Int, to: Int) = briefTimes(saturday * 1440 + from, saturday * 1440 + to)
        assertEquals("3 to 5 pm", times(900, 1020))
        assertEquals("3:30 to 4:15 pm", times(930, 975))
        assertEquals("11 am to 1 pm", times(660, 780))
        assertEquals("9 pm to 12:30 am", times(1260, 1470))
        assertEquals("12 to 12 pm the next day is said in full", "12 pm to 12 pm", times(720, 720 + 1440))
    }

    @Test fun aLateFinishCarriesOnTheNextDay() {
        val late = wedding(1, 20 * 60, 0, travel = 45)
        assertEquals(listOf(19 * 60 + 15 to 1440), stripsOn(saturday, listOf(late), emptyList()).map { it.from to it.to })
        assertEquals("only the drive home", listOf(0 to 45), stripsOn(saturday + 1, listOf(late), emptyList()).map { it.from to it.to })
        assertTrue(stripsOn(saturday + 2, listOf(late), emptyList()).isEmpty())
        assertTrue("home on the stroke of midnight", stripsOn(saturday + 1, listOf(wedding(1, 20 * 60, 23 * 60, travel = 60)), emptyList()).isEmpty())
        assertEquals("leaving the night before", listOf(1410 to 1440), stripsOn(saturday - 1, listOf(wedding(1, 60, 120, travel = 90)), emptyList()).map { it.from to it.to })
        val party = event(1320, 1440)
        assertTrue("ending at midnight isn't the next day", stripsOn(saturday + 1, emptyList(), listOf(party)).isEmpty())
    }

    @Test fun thingsAtTheSameTimeShareTheWidth() {
        val strips = stripsOn(saturday, listOf(wedding(1, 600, 720), wedding(2, 660, 780), wedding(3, 720, 840), wedding(4, 900, 960)), listOf(event(1000, 1000)))
        assertEquals(listOf(0 to 2, 1 to 2, 0 to 2, 0 to 1), strips.filter { it.booking != null }.map { it.lane to it.lanes })
        assertEquals("a reminder still shows", 1030, strips.last().to)
        assertTrue(stripsOn(saturday, listOf(wedding(1, 600, 720).copy(status = BookingStatus.CANCELLED)), emptyList()).isEmpty())
        assertTrue("whole days go above the hours", stripsOn(saturday, emptyList(), listOf(event(0, 1440, allDay = true, busy = false), event(600, 600 + 2880))).isEmpty())
    }

    @Test fun overlapsCountTravel() {
        val first = wedding(1, 600, 720, travel = 60)
        val second = wedding(2, 750, 840)
        assertEquals("until home from the first", listOf(750..780), clashTimes(saturday, listOf(first, second), emptyList()))
        assertEquals(listOf(540..570), clashTimes(saturday, listOf(first), listOf(event(500, 570))))
        assertTrue(clashTimes(saturday, listOf(first), listOf(event(500, 570, busy = false), event(0, 1440, allDay = true, busy = false))).isEmpty())
        val late = wedding(3, 22 * 60, 60, day = saturday - 1)
        val both = listOf(wedding(4, 30, 90), late)
        assertEquals("with the night before, on the day that it happens", listOf(30..60) to emptyList<IntRange>(), clashTimes(saturday, both, emptyList()) to clashTimes(saturday - 1, both, emptyList()))
    }

    @Test fun theHoursOpenWhereTheWorkIs() {
        fun open(vararg bookings: Booking, visible: Float = 10f) = firstHour(stripsOn(saturday, bookings.toList(), emptyList()), visible)
        assertEquals(8f, open())
        assertEquals("an early start", 6.5f, open(wedding(1, 420, 480, travel = 30)))
        assertEquals("the afternoon fits after 8 am", 8f, open(wedding(1, 900, 1020)))
        assertEquals("an evening needs the page to start later", 13f, open(wedding(1, 1140, 1380)))
        assertEquals("but not so late that the morning is lost", 9f, open(wedding(1, 540, 600), wedding(2, 1140, 1380)))
        assertEquals("the end of last night's isn't where the day begins", 8f, firstHour(stripsOn(saturday, listOf(wedding(1, 1200, 60, day = saturday - 1)), emptyList()), 10f))
    }

    @Test fun wholeDaysRunAcrossTheWeek() {
        val monday = saturday.monday
        val holidays = TimeOff(1, monday - 3, monday + 2, "Holidays")
        val festival = event(0, 3 * 1440, day = monday + 1, allDay = true, busy = false)
        val birthday = event(0, 1440, day = monday + 4, allDay = true, busy = false)
        val bars = barsIn(monday, 7, listOf(holidays), listOf(festival, birthday, event(600, 660, day = monday)))
        assertEquals(listOf(0..2, 1..3, 4..4), bars.map { it.from..it.to })
        assertEquals("the third fits beside the first", listOf(0, 1, 0), bars.map { it.lane })
        assertEquals(listOf(true, false, false), bars.map { it.startsBefore })
        assertTrue(bars.none { it.endsAfter })
        assertEquals(listOf(true to true), barsIn(monday, 2, listOf(holidays), emptyList()).map { it.startsBefore to it.endsAfter })
        assertTrue(barsIn(monday + 3, 1, listOf(holidays), emptyList()).isEmpty())
    }

    @Test fun aDayOfTheMonthSaysWhatDoesntFit() {
        val monday = saturday.monday
        val bars = barsIn(monday, 7, listOf(TimeOff(1, monday, monday + 6)), emptyList())
        val bookings = listOf(wedding(1, 900, 960), wedding(2, 600, 660), wedding(3, 1200, 60), wedding(4, 600, 660).copy(status = BookingStatus.CANCELLED))
        val roomy = monthDay(saturday, 5, bars, bookings, listOf(event(700, 760)), 5)
        assertEquals(listOf(null, 2L, null, 1L, 3L), roomy.lines.map { it?.booking?.id })
        assertEquals("Dentist", roomy.lines[2]?.event?.title)
        assertEquals(0, roomy.more)
        val tight = monthDay(saturday, 5, bars, bookings, listOf(event(700, 760)), 3)
        assertEquals(2 to 3, tight.lines.size to tight.more)
        assertEquals("the late finish belongs to the day before", 1, monthDay(saturday + 1, 6, bars, bookings, emptyList(), 3).lines.size)
    }

    @Test fun theScheduleHasEveryDayWithSomethingOnIt() {
        val holidays = TimeOff(1, saturday - 5, saturday + 5, "Holidays")
        val called = wedding(3, 540, 600).copy(status = BookingStatus.CANCELLED)
        val days = scheduleOf(listOf(called, wedding(1, 900, 960), wedding(2, 600, 660, day = saturday - 30)), listOf(event(700, 760)), listOf(holidays), saturday)
        assertEquals(listOf(saturday - 30, saturday - 5, saturday), days.map { it.first })
        assertEquals("time off that is still on, then by the clock, then cancelled", listOf("Holidays", "Dentist", 1L, 3L), days.last().second.map { it.timeOff?.title ?: it.event?.title ?: it.booking?.id })
        assertEquals("today is there with nothing on", listOf(saturday to 0), scheduleOf(emptyList(), emptyList(), emptyList(), saturday).map { it.first to it.second.size })
    }
}
