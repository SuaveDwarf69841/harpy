package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.PhoneEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class WeekPlanTest {
    private val saturday = LocalDate.of(2027, 3, 6).toEpochDay()
    private fun wedding(id: Long, start: Int, end: Int, travel: Int = 0, day: Long = saturday) =
        Booking(id, "", BookingType.WEDDING, date = day, startMinute = start, endMinute = end, travelMinutes = travel)
    private fun event(from: Int, to: Int, day: Long = saturday, allDay: Boolean = false, busy: Boolean = true) =
        PhoneEvent(1, "Dentist", day * 1440 + from, day * 1440 + to, allDay, busy, "Personal", 0, 0)

    @Test fun weeksStartOnMonday() {
        for (day in saturday - 400..saturday + 400) {
            assertEquals(DayOfWeek.MONDAY, day.monday.toDate().dayOfWeek)
            assertTrue(day - day.monday in 0..6)
            assertEquals("a page for each week, in step with the dates", day.monday, mondayOf(day.week))
        }
        assertEquals(LocalDate.of(1900, 1, 1).toEpochDay(), mondayOf(0))
    }

    @Test fun weekNames() {
        val today = LocalDate.of(2026, 12, 24).toEpochDay()
        fun name(year: Int, month: Int, day: Int) = weekName(LocalDate.of(year, month, day).toEpochDay().monday, today)
        assertEquals("21 to 27 Dec", name(2026, 12, 24))
        assertEquals("28 Dec to 3 Jan", name(2026, 12, 30))
        assertEquals("4 to 10 Jan 2027", name(2027, 1, 4))
        assertEquals("29 Mar to 4 Apr 2027", name(2027, 4, 1))
    }

    @Test fun aLateFinishStaysOnTheDayItBegan() {
        val late = wedding(1, 20 * 60, 0, travel = 45)
        assertEquals(listOf(19 * 60 + 15 to 24 * 60 + 45), stripsOn(saturday, listOf(late), emptyList()).map { it.from to it.to })
        assertTrue(stripsOn(saturday + 1, listOf(late), emptyList()).isEmpty())
        assertEquals(8..25, hoursShown(stripsOn(saturday, listOf(late), emptyList())))
        assertEquals("a party that ends after midnight too", listOf(1320 to 1500), stripsOn(saturday, emptyList(), listOf(event(1320, 1500))).map { it.from to it.to })
    }

    @Test fun hoursStretchToWhatIsOn() {
        assertEquals(8..20, hoursShown(emptyList()))
        assertEquals(6..20, hoursShown(stripsOn(saturday, listOf(wedding(1, 7 * 60, 8 * 60, travel = 30)), emptyList())))
        assertEquals("setting out the night before", -1..20, hoursShown(stripsOn(saturday, listOf(wedding(1, 30, 60, travel = 60)), emptyList())))
        val conference = event(0, 3 * 1440)
        assertEquals("something that lasts for days doesn't", 8..20, hoursShown(stripsOn(saturday, emptyList(), listOf(conference))))
        assertEquals(1440, stripsOn(saturday + 1, emptyList(), listOf(conference)).single().to)
        assertTrue(stripsOn(saturday + 3, emptyList(), listOf(conference)).isEmpty())
    }

    @Test fun thingsAtTheSameTimeShareTheWidth() {
        val strips = stripsOn(saturday, listOf(wedding(1, 600, 720), wedding(2, 660, 780), wedding(3, 720, 840), wedding(4, 900, 960)), listOf(event(1000, 1000)))
        assertEquals(listOf(0 to 2, 1 to 2, 0 to 2, 0 to 1), strips.filter { it.booking != null }.map { it.lane to it.lanes })
        assertEquals("a reminder still shows", 1015, strips.last().to)
        assertTrue(stripsOn(saturday, listOf(wedding(1, 600, 720).copy(status = BookingStatus.CANCELLED)), emptyList()).isEmpty())
    }

    @Test fun overlapsCountTravel() {
        val first = wedding(1, 600, 720, travel = 60)
        val second = wedding(2, 750, 840)
        assertEquals("until home from the first", listOf(750..780), clashTimes(saturday, listOf(first, second), emptyList()))
        assertEquals(listOf(540..570), clashTimes(saturday, listOf(first), listOf(event(500, 570))))
        assertTrue(clashTimes(saturday, listOf(first), listOf(event(500, 570, busy = false), event(0, 1440, allDay = true, busy = false))).isEmpty())
        val late = wedding(3, 22 * 60, 60, day = saturday - 1)
        assertEquals("with the night before, on both days", listOf(30..60) to listOf(1470..1500), listOf(wedding(4, 30, 90), late).let { clashTimes(saturday, it, emptyList()) to clashTimes(saturday - 1, it, emptyList()) })
    }

    @Test fun theListShowsEachThingOnce() {
        val late = wedding(1, 20 * 60, 60)
        assertEquals(listOf(late), listOf(late).listedOn(saturday, saturday - 5))
        assertTrue(listOf(late).listedOn(saturday + 1, saturday - 4).isEmpty())
        assertEquals("unless the list starts there", listOf(late), listOf(late).listedOn(saturday + 1, saturday + 1))
        val party = event(1320, 1500)
        assertTrue(listOf(party).listedOn(saturday + 1, saturday).isEmpty())
        assertEquals(listOf(party), listOf(party).listedOn(saturday + 1, saturday + 1))
        val holiday = event(0, 3 * 1440, allDay = true)
        assertEquals("a holiday shows on each of its days", listOf(true, true, true, false), (0L..3L).map { listOf(holiday).listedOn(saturday + it, saturday).isNotEmpty() })
    }
}
