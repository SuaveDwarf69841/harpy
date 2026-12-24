package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.data.Student
import app.harpy.data.UntoldChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ChangesTest {
    private val today = LocalDate.of(2027, 1, 30).toEpochDay()
    private val tuesday = LocalDate.of(2027, 2, 2).toEpochDay()
    private val lesson = Booking(1, type = BookingType.LESSON, clientId = 1, studentId = 1, date = tuesday, startMinute = 16 * 60, endMinute = 16 * 60 + 45)
    private val moved = lesson.copy(date = tuesday + 1, startMinute = 16 * 60 + 30)

    private fun data(vararg bookings: Booking, told: List<Booking> = listOf(lesson)) = HarpyData(
        settings = Settings(businessName = "Willow Harp"),
        clients = listOf(Client(1, "Tom Whitlam", greetingName = "Tom"), Client(2, "Priya Nair")),
        students = listOf(Student(1, 1, "Isla Whitlam"), Student(2, 2, "Priya Nair")),
        bookings = bookings.toList(), untoldChanges = told.map { UntoldChange(it.id, it.date, it.startMinute, it.venue) },
    )

    private fun remembered(after: Booking, before: Booking = lesson, on: Long = today) = toRemember(before, after, on) != null

    @Test fun onlyNewsForAClientIsRemembered() {
        assertEquals(UntoldChange(1, tuesday, 960), toRemember(lesson, moved, today))
        assertTrue(remembered(lesson.copy(status = BookingStatus.CANCELLED)))
        assertTrue(remembered(lesson.copy(venue = "Town Hall"), before = lesson.copy(venue = "Studio")))
        assertEquals(false, remembered(lesson.copy(venue = "Studio")))
        assertEquals(false, remembered(lesson.copy(notes = "Bring the red book", endMinute = 1020)))
        assertEquals(false, remembered(lesson.copy(status = BookingStatus.COMPLETED)))
        assertEquals("an enquiry is still being talked about", false, remembered(moved, before = lesson.copy(status = BookingStatus.ENQUIRY)))
        assertEquals("putting a past date right isn't news", false, remembered(moved, on = tuesday + 1))
        assertEquals("another client never had the old time", false, remembered(moved.copy(clientId = 2)))
        assertNull(toRemember(lesson.copy(clientId = null), moved.copy(clientId = null), today))
    }

    @Test fun aMoveSaysWhatItWasAndWhatItIsNow() {
        val item = data(moved).toTell(today).single()
        assertEquals("Change to your harp lesson on 2 February 2027", item.subject)
        assertEquals(
            "Hi Tom,\n\nThis is to confirm the change to Isla's harp lesson.\n\nBefore: Tuesday 2 February 2027, 4:00 pm\nNow: Wednesday 3 February 2027, 4:30 pm\n\n" +
                "Please let me know if that doesn't suit you.\n\nKind regards,\nWillow Harp",
            item.message,
        )
        assertEquals("It was Tuesday 2 February 2027, 4:00 pm.", item.summary())
    }

    @Test fun aCancellationIsConfirmedPlainly() {
        val wedding = Booking(2, type = BookingType.WEDDING, clientId = 2, date = tuesday, startMinute = 900, endMinute = 1020, venue = "Estate")
        val item = data(wedding.copy(status = BookingStatus.CANCELLED), told = listOf(wedding)).toTell(today).single()
        assertEquals("Your harp booking on 2 February 2027 is cancelled", item.subject)
        assertTrue(item.message, "This is to confirm that my booking for your wedding on Tuesday 2 February 2027, 3:00 pm is cancelled.\n\nPlease let me know if you have any questions." in item.message)
        assertEquals("You cancelled Tuesday 2 February 2027, 3:00 pm.", item.summary())
        val own = lesson.copy(id = 3, clientId = 2, studentId = 2)
        assertTrue("a student who pays for themselves", "that your harp lesson on" in data(own.copy(status = BookingStatus.CANCELLED), told = listOf(own)).toTell(today).single().message)
    }

    @Test fun aNewPlaceIsNamedBesideTheOldOne() {
        val before = lesson.copy(venue = "Studio")
        val message = data(before.copy(venue = "Town Hall"), told = listOf(before)).toTell(today).single().message
        assertTrue(message, "Before: Tuesday 2 February 2027, 4:00 pm, at Studio\nNow: Tuesday 2 February 2027, 4:00 pm, at Town Hall" in message)
    }

    @Test fun oneMessageCoversEverythingForAClient() {
        val next = lesson.copy(id = 4, date = tuesday + 7)
        val other = lesson.copy(id = 5, clientId = 2, studentId = 2)
        val items = data(next.copy(status = BookingStatus.CANCELLED), moved, other.copy(startMinute = 600), told = listOf(next, lesson, other)).toTell(today)
        assertEquals(listOf(1L, 2L), items.map { it.client.id })
        val item = items.first()
        assertEquals("Changes to your harp lessons", item.subject)
        assertTrue(
            item.message,
            "Here are some changes to the harp lessons:\n\nTuesday 2 February 2027, 4:00 pm\nNow Wednesday 3 February 2027, 4:30 pm\n\nTuesday 9 February 2027, 4:00 pm\nThis one is cancelled.\n\nPlease let me know if that doesn't suit you." in item.message,
        )
        assertEquals("2 lessons, 1 changed and 1 cancelled. One message covers them all.", item.summary())
    }

    @Test fun aHolidayIsOneShortListAndSaysWhenLessonsStartAgain() {
        fun weeks(id: Long, studentId: Long, start: Int) = (0L..3).map { lesson.copy(id = id + it, studentId = studentId, date = tuesday + 7 * it, startMinute = start) }
        fun List<Booking>.cancelled(vararg weeks: Int) = mapIndexed { i, it -> if (i in weeks) it.copy(status = BookingStatus.CANCELLED) else it }
        val isla = weeks(10, 1, 960)
        val one = data(*isla.cancelled(0, 1).toTypedArray(), told = isla.take(2)).toTell(today).single()
        assertEquals("Cancelled harp lessons", one.subject)
        assertEquals("2 lessons cancelled. One message covers them all.", one.summary())
        assertTrue(
            one.message,
            "This is to confirm that these harp lessons are cancelled:\n\nTuesday 2 February 2027, 4:00 pm\nTuesday 9 February 2027, 4:00 pm\n\nThe next one is Tuesday 16 February 2027, 4:00 pm.\n\nPlease let me know if you have any questions." in one.message,
        )

        val theo = weeks(20, 3, 1005)
        val family = data(*isla.cancelled(0, 1).toTypedArray(), *theo.cancelled(0).toTypedArray(), told = isla.take(2) + theo.take(1))
        val both = family.copy(students = family.students + Student(3, 1, "Theo Whitlam")).toTell(today).single()
        assertTrue(
            both.message,
            ":\n\nIsla, Tuesday 2 February 2027, 4:00 pm\nTheo, Tuesday 2 February 2027, 4:45 pm\nIsla, Tuesday 9 February 2027, 4:00 pm\n\n" +
                "Isla's next one is Tuesday 16 February 2027, 4:00 pm.\nTheo's next one is Tuesday 9 February 2027, 4:45 pm.\n\n" in both.message,
        )
        assertTrue("there may be no more", "next one" !in data(*isla.cancelled(0, 1, 2, 3).toTypedArray(), told = isla).toTell(today).single().message)
    }

    @Test fun itIsForgottenOncePutBackOrPast() {
        assertTrue("moved back again", data(lesson).toTell(today).isEmpty())
        assertTrue("both days have gone", data(moved).toTell(tuesday + 2).isEmpty())
        assertEquals("the new day is still to come", 1, data(moved).toTell(tuesday + 1).size)
        assertTrue("called off and gone", data(lesson.copy(status = BookingStatus.CANCELLED)).toTell(tuesday + 1).isEmpty())
        assertTrue(data(moved.copy(status = BookingStatus.COMPLETED)).toTell(today).isEmpty())
    }
}
