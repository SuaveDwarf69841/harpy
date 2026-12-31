package app.harpy.feature.phonecalendar

import android.app.Application
import android.content.ContentValues
import androidx.test.core.app.ApplicationProvider
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.ClientContact
import app.harpy.data.HarpyData
import app.harpy.data.SetListItem
import app.harpy.data.Settings
import app.harpy.data.TimeOff
import app.harpy.domain.timeBlock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/** Runs without HarpyApp, whose own copying would carry on into the next test's calendar. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CalendarCopyTest {
    private val zoneBefore = TimeZone.getDefault()
    private val day = LocalDate.of(2027, 3, 6)
    private val today = day.toEpochDay() - 10
    private val phone = FakeCalendars.install()
    private val calendars = PhoneCalendars(ApplicationProvider.getApplicationContext())
    private val store = LinkStore(ApplicationProvider.getApplicationContext())
    private val mine = phone.addCalendar(1, "Personal", "harpist@example.com")
    private val work = phone.addCalendar(2, "Work", "harpist@example.com")

    private val wedding = Booking(
        1, "", BookingType.WEDDING, BookingStatus.CONFIRMED, 1, day.toEpochDay(), 15 * 60, 17 * 60, 45, 30, "Rose Garden", "1 Example Road",
        runningOrder = "3:30 pm processional", accessNotes = "Two steps",
    )
    private val lesson = Booking(2, "Isla's lesson", BookingType.LESSON, date = day.toEpochDay() + 1, startMinute = 960, endMinute = 1005)

    @Before fun zone() = TimeZone.setDefault(TimeZone.getTimeZone("Australia/Perth"))
    @After fun restoreZone() = TimeZone.setDefault(zoneBefore)

    private fun business(vararg bookings: Booking, key: String = "k1") =
        HarpyData(clients = listOf(Client(1, "Priya Nair", "0400 000 001")), bookings = bookings.toList(), settings = Settings(calendarKey = key))

    private fun copy(vararg bookings: Booking, key: String = "k1") = copyBookings(business(*bookings, key = key), store, calendars, today)
    private fun turnOn(link: CalendarLink = CalendarLink(copying = true, target = mine)) = store.update { it.changedTo(link) }

    @Test fun nothingHappensUntilTurnedOn() {
        assertEquals(CopyState.OFF, copy(wedding))
        assertEquals(0, phone.writes)
    }

    @Test fun bookingsAreAddedChangedAndRemoved() {
        turnOn()
        assertEquals(CopyState.UP_TO_DATE, copy(wedding, lesson))
        assertEquals(listOf("Wedding, Priya Nair (3:00 pm)", "Isla's lesson"), phone.titles(1))
        // 1:45 pm in Perth, which is 5:45 am UTC.
        assertEquals("${LocalDateTime.of(2027, 3, 6, 5, 45).toEpochSecond(ZoneOffset.UTC) * 1000}", phone.column("SELECT dtstart FROM events ORDER BY _id").first())

        phone.writes = 0
        copy(wedding, lesson)
        assertEquals("nothing changed, so nothing is written", 0, phone.writes)

        copy(wedding.copy(startMinute = 16 * 60, endMinute = 18 * 60), lesson)
        assertEquals(listOf("Wedding, Priya Nair (4:00 pm)", "Isla's lesson"), phone.titles(1))
        assertEquals(1, phone.writes)

        copy(wedding.copy(status = BookingStatus.CANCELLED))
        assertTrue("a cancelled booking and a deleted one both go", phone.titles(1).isEmpty())
    }

    @Test fun timeOffIsCopiedAsWholeDaysOnceAskedFor() {
        // Its number is the same as the wedding's, which must not mix them up.
        fun run(vararg off: TimeOff) = copyBookings(business(wedding).copy(timeOff = off.toList()), store, calendars, today)
        val holidays = TimeOff(1, day.toEpochDay() - 5, day.toEpochDay() - 2, "Autumn holidays")
        turnOn()
        run(holidays)
        assertEquals("not unless it's wanted", listOf("Wedding, Priya Nair (3:00 pm)"), phone.titles(1))

        turnOn(CalendarLink(copying = true, target = mine, timeOff = true))
        run(holidays)
        assertEquals(listOf("Autumn holidays", "Wedding, Priya Nair (3:00 pm)"), phone.titles(1))
        // From 1 to 4 March, both included, and midnight in UTC although the phone is in Perth.
        val midnight = { date: LocalDate -> "${date.atStartOfDay().toEpochSecond(ZoneOffset.UTC) * 1000}" }
        assertEquals(midnight(day.minusDays(5)), phone.column("SELECT dtstart FROM events WHERE allDay = 1 AND eventTimezone = 'UTC'").single())
        assertEquals(midnight(day.minusDays(1)), phone.column("SELECT dtend FROM events WHERE allDay = 1").single())
        assertTrue("Harpy doesn't show its own back", calendars.events(day.toEpochDay() - 9, day.toEpochDay(), emptySet(), "k1").isEmpty())

        phone.writes = 0
        run(holidays)
        assertEquals(0, phone.writes)
        run(holidays.copy(lastDay = day.toEpochDay() - 1))
        assertEquals(1, phone.writes)
        assertEquals(midnight(day), phone.column("SELECT dtend FROM events WHERE allDay = 1").single())

        turnOn(CalendarLink(copying = true, target = mine))
        run(holidays)
        assertEquals("switching it off takes it out again", listOf("Wedding, Priya Nair (3:00 pm)"), phone.titles(1))
        assertEquals("Time off", business().eventFor(holidays, CalendarLink(names = false)).title)
    }

    @Test fun otherEventsAreNeverTouched() {
        phone.addEvent(1, "Dentist", day.atTime(9, 0), day.atTime(10, 0))
        // Another harpist's Harpy, and a note that only looks like one of ours.
        phone.addEvent(1, "Shared", day.atTime(11, 0), day.atTime(12, 0)) { put("description", "[Harpy k2-1]") }
        phone.addEvent(1, "Lookalike", day.atTime(13, 0), day.atTime(14, 0)) { put("description", "[Harpy k1-x]") }
        val before = phone.column("SELECT title || dtstart || ifnull(description, '') FROM events")
        turnOn()
        copy(wedding)
        copy()
        turnOn(CalendarLink())
        copy()
        assertEquals(before, phone.column("SELECT title || dtstart || ifnull(description, '') FROM events WHERE deleted = 0"))
    }

    @Test fun anEventMovedInTheCalendarIsPutBack() {
        turnOn()
        copy(wedding)
        phone.db.update("events", ContentValues().apply { put("dtstart", 0L); put("allDay", 1) }, null, null)
        copy(wedding)
        assertEquals(listOf("0"), phone.column("SELECT allDay FROM events"))
        assertTrue(phone.column("SELECT dtstart FROM events").single().toLong() > 0)
    }

    /** Google can throw away the phone's rows and download them again under new numbers, without the app's own columns. */
    @Test fun copiesAreRecognisedAfterTheAccountIsSyncedAfresh() {
        turnOn()
        copy(wedding)
        phone.db.execSQL("UPDATE events SET _id = 900, customAppPackage = NULL")
        phone.writes = 0
        copy(wedding)
        assertEquals(0, phone.writes)
        assertEquals(1, phone.titles(1).size)
    }

    @Test fun aCopyDuplicatedByHandIsLeftAlone() {
        turnOn()
        copy(wedding)
        phone.db.execSQL("INSERT INTO events (calendar_id, title, description, dtstart, dtend) SELECT calendar_id, 'My own version', description, dtstart, dtend FROM events")
        copy(wedding.copy(startMinute = 14 * 60))
        copy()
        assertEquals(listOf("My own version"), phone.titles(1).filter { it == "My own version" })
    }

    @Test fun changingCalendarMovesTheCopies() {
        turnOn()
        copy(wedding)
        turnOn(CalendarLink(copying = true, target = work))
        copy(wedding)
        assertTrue(phone.titles(1).isEmpty())
        assertEquals(1, phone.titles(2).size)
        assertTrue(store.link.value.leaving.isEmpty())
    }

    @Test fun stoppingCanLeaveTheCopiesOrTakeThemOut() {
        turnOn()
        copy(wedding)
        store.update { it.changedTo(it.copy(copying = false), keepCopies = true) }
        copy(wedding)
        assertEquals(1, phone.titles(1).size)
        turnOn()
        copy(wedding)
        assertEquals("starting again takes over the copy already there", 1, phone.titles(1).size)
        store.update { it.changedTo(it.copy(copying = false)) }
        copy(wedding)
        assertTrue(phone.titles(1).isEmpty())
    }

    @Test fun harpyCanKeepItsOwnCalendarOnThePhone() {
        turnOn(CalendarLink(copying = true, ownCalendar = true))
        copy(wedding)
        val own = store.link.value.target!!
        assertTrue(own.isOwnCalendar)
        assertEquals(1, phone.titles(own.id).size)
        store.update { it.changedTo(CalendarLink()) }
        copy(wedding)
        assertFalse(calendars.all().any { it.ref.isOwnCalendar })

        turnOn(CalendarLink(copying = true, ownCalendar = true))
        copy(wedding)
        phone.addEvent(store.link.value.target!!.id, "Added by hand", day.atTime(8, 0), day.atTime(9, 0))
        store.update { it.changedTo(CalendarLink()) }
        copy(wedding)
        assertEquals(listOf("Added by hand"), phone.titles(calendars.all().single { it.ref.isOwnCalendar }.id))
    }

    @Test fun onlyBookingsStillToComeAreAddedButOldCopiesStay() {
        val past = lesson.copy(id = 3, date = today - 1)
        turnOn()
        copy(past)
        assertTrue(phone.titles(1).isEmpty())
        copyBookings(business(past), store, calendars, past.date)
        copy(past)
        assertEquals("yesterday's copy stays as a record", 1, phone.titles(1).size)
        phone.db.execSQL("UPDATE events SET deleted = 1")
        copy(past)
        assertTrue("and doesn't come back once cleared out", phone.titles(1).isEmpty())
    }

    @Test fun aRestoredBackupReplacesWhatWasThere() {
        turnOn()
        copy(wedding, key = "k1")
        assertEquals(CopyState.UP_TO_DATE, copy(lesson.copy(id = 1), key = "k2"))
        assertEquals(listOf("Isla's lesson"), phone.titles(1))
    }

    @Test fun aMissingCalendarOrPermissionStopsTheCopying() {
        turnOn()
        phone.db.execSQL("DELETE FROM calendars WHERE _id = 1")
        assertEquals(CopyState.CALENDAR_GONE, copy(wedding))
        phone.addCalendar(1, "Someone else", "other@example.com")
        assertEquals("the same number on another account is not the calendar chosen", CopyState.CALENDAR_GONE, copy(wedding))
        assertEquals(0, phone.writes)
        org.robolectric.Shadows.shadowOf(ApplicationProvider.getApplicationContext<Application>()).denyPermissions(android.Manifest.permission.WRITE_CALENDAR)
        assertEquals(CopyState.NOT_ALLOWED, copy(wedding))
    }

    @Test fun onlyWhatWasAgreedToIsCopied() {
        val data = business(wedding)
        val plain = data.eventFor(wedding, CalendarLink(names = false, venue = false, wholeBlock = false))
        assertEquals("Wedding", plain.title)
        assertEquals("", plain.location)
        assertEquals(wedding.date * 1440 + 15 * 60, plain.start)
        listOf("Priya", "0400", "Rose", "processional", "steps").forEach { assertFalse(it, it in plain.description) }

        val usual = data.eventFor(wedding.copy(status = BookingStatus.ENQUIRY), CalendarLink())
        assertEquals("Enquiry: Wedding, Priya Nair (3:00 pm)", usual.title)
        assertTrue(usual.tentative)
        assertEquals("Rose Garden, 1 Example Road", usual.location)
        assertTrue("1:45 pm  Leave" in usual.description)
        listOf("0400", "processional").forEach { assertFalse(it, it in usual.description) }

        val some = data.eventFor(wedding, CalendarLink(phone = true, notes = true)).description
        listOf("Priya Nair: 0400 000 001", "Details: 3:30 pm processional", "Getting the harp in: Two steps").forEach { assertTrue(it, it in some) }

        val whole = data.copy(clients = data.clients.map { it.copy(email = "priya@example.com") }, setListItems = listOf(SetListItem(1, 1, null, "Canon in D", "Processional"), SetListItem(2, 1, null, "Clair de Lune", position = 1)))
        val paid = wedding.copy(runningOrder = "3:00 pm guests\n3:30 pm processional", dressCode = "Black formal", notes = "Ask for Jo", feeCents = 80_000)
        val all = whole.eventFor(paid, CalendarLink().copyingAll()).description
        assertEquals(
            """
            1:45 pm  Leave
            2:30 pm  Arrive and set up
            3:00 pm  Start playing
            5:00 pm  Finish
            5:45 pm  Home

            Priya Nair: 0400 000 001
            priya@example.com

            Details:
            3:00 pm guests
            3:30 pm processional

            Dress code: Black formal

            Getting the harp in: Two steps

            Notes: Ask for Jo

            Set list:
            - Processional: Canon in D
            - Clair de Lune

            Fee: $800.00

            Added by Harpy. Make changes in Harpy, not here.
            [Harpy k1-1]
            """.trimIndent(), all,
        )
        assertTrue("Fee: $800.00, Proposed by the client" in whole.eventFor(paid.copy(status = BookingStatus.ENQUIRY, feeProposed = true), CalendarLink(fee = true)).description)
        listOf("800", "priya@", "Canon").forEach { assertFalse(it, it in whole.eventFor(paid, CalendarLink(phone = true, notes = true)).description) }
        assertEquals(1L, sourceIn(all, "k1"))
        assertNull(sourceIn(all, "k"))
        assertNull(sourceIn(all, ""))
    }

    @Test fun everybodyThereIsToReachIsCopied() {
        val data = business(wedding).copy(
            clientContacts = listOf(
                ClientContact(1, 1, "Sam Lee", "Groom", "0400 000 010", "sam@example.com"), ClientContact(2, 1, role = "Work", phone = "08 5550 0001"), ClientContact(3, 1, "Jo Marsh", email = "jo@example.com"),
            ),
        )
        fun reach(link: CalendarLink) = data.eventFor(wedding, link.copy(wholeBlock = false)).description.substringAfter("5:45 pm  Home\n\n").substringBefore("\n\nAdded by Harpy")
        assertEquals("Priya Nair: 0400 000 001\n08 5550 0001 (Work)\n\nSam Lee, Groom: 0400 000 010\nsam@example.com\n\nJo Marsh: jo@example.com", reach(CalendarLink(phone = true, email = true)))
        assertEquals("no line for someone without a number", "Priya Nair: 0400 000 001\n08 5550 0001 (Work)\n\nSam Lee, Groom: 0400 000 010", reach(CalendarLink(phone = true)))
        assertEquals("Client: 0400 000 001\n08 5550 0001 (Work)\n\nOther contact: 0400 000 010", reach(CalendarLink(phone = true, names = false)))
        listOf("Sam", "0400", "Jo").forEach { assertFalse(it, it in data.eventFor(wedding, CalendarLink()).description) }
    }

    @Test fun copiesHaveTheColoursTheyHaveInHarpy() {
        val enquiry = lesson.copy(status = BookingStatus.ENQUIRY)
        fun colours() = phone.column("SELECT ifnull(eventColor_index, '-') || ' ' || ifnull(eventColor, '-') FROM events WHERE deleted = 0 ORDER BY dtstart")
        turnOn()
        copy(wedding, enquiry)
        assertEquals("a calendar that takes any colour", listOf("- ${0xFFD02A26.toInt()}", "- ${0xFFF8A6CC.toInt()}"), colours())
        copy(wedding, enquiry.copy(status = BookingStatus.CONFIRMED))
        assertEquals("confirmed", listOf("- ${0xFFD02A26.toInt()}", "- ${0xFFD02A26.toInt()}"), colours())
        copy()

        // Google numbers the ones it allows.
        val google = mapOf("4" to 0xFFE67C73, "8" to 0xFF616161, "9" to 0xFF3F51B5, "11" to 0xFFD50000)
        google.forEach { (key, colour) -> phone.addColour(mine, key, colour.toInt()) }
        copy(wedding, enquiry)
        assertEquals(listOf("11 -", "4 -"), colours())
        copy()

        // Others have their own names for them, and the nearest will do.
        phone.db.execSQL("DELETE FROM colors")
        mapOf("green" to 0xFF33B679, "rose" to 0xFFF4A0C0, "brick" to 0xFFB03030).forEach { (key, colour) -> phone.addColour(mine, key, colour.toInt()) }
        copy(wedding, enquiry)
        assertEquals(listOf("brick -", "rose -"), colours())
        phone.writes = 0
        copy(wedding, enquiry)
        assertEquals("nothing changed, so nothing is written", 0, phone.writes)
        copy()

        phone.refusesColours = true
        assertEquals("the event matters more than its colour", CopyState.UP_TO_DATE, copy(wedding))
        assertEquals(listOf("- -"), colours())
    }

    @Test fun otherEventsAreReadInLocalTime() {
        turnOn()
        copy(wedding)
        val date = day.toEpochDay()
        phone.addEvent(2, "Dentist", day.atTime(16, 0), day.atTime(17, 0))
        phone.addEvent(2, "Birthday", day.atStartOfDay(), day.plusDays(1).atStartOfDay(), ZoneOffset.UTC) { put("allDay", 1) }
        phone.addEvent(2, "Reminder to self", day.atTime(16, 0), day.atTime(17, 0)) { put("availability", 1) }
        phone.addEvent(2, "Declined", day.atTime(16, 0), day.atTime(17, 0)) { put("selfAttendeeStatus", 2) }
        phone.addEvent(2, "The day before", day.minusDays(1).atTime(16, 0), day.minusDays(1).atTime(17, 0))
        val hidden = phone.addCalendar(3, "Holidays", "harpist@example.com")
        phone.addEvent(3, "Labour Day", day.atTime(16, 0), day.atTime(17, 0))
        for (zone in listOf("Australia/Perth", "America/Los_Angeles")) {
            val events = calendars.events(date, date, setOf(hidden.id), "k1")
            if (zone == "Australia/Perth") {
                assertEquals(listOf("Birthday", "Dentist", "Reminder to self"), events.map { it.title })
                assertEquals("From leaving to home, the dentist is in the way", listOf("Dentist"), events.clashingWith(wedding.timeBlock()).map { it.title })
                assertEquals("4:00 pm to 5:00 pm", events[1].timesOn(date))
            }
            assertNotNull("an all-day event stays on its own day everywhere", events.singleOrNull { it.title == "Birthday" && it.start == date * 1440 && it.end == (date + 1) * 1440 })
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        }
    }

    @Test fun timesSurviveDaylightSaving() {
        val sydney = ZoneId.of("Australia/Sydney")
        for (date in listOf(LocalDate.of(2027, 4, 4), LocalDate.of(2027, 10, 3))) {
            val minutes = date.toEpochDay() * 1440 + 15 * 60
            assertEquals(date.atTime(15, 0).atZone(sydney).toInstant().toEpochMilli(), PhoneCalendars.millis(minutes, sydney))
            assertEquals(minutes, PhoneCalendars.localMinutes(PhoneCalendars.millis(minutes, sydney), sydney))
        }
    }

    @Test fun eventsThatRunOvernight() {
        val event = PhoneEvent(1, "Night shift", 100 * 1440L + 22 * 60, 101 * 1440L + 6 * 60, false, true, "Work", 0, 0)
        assertEquals("From 10:00 pm", event.timesOn(100))
        assertEquals("Until 6:00 am", event.timesOn(101))
        assertEquals("All day", event.copy(end = 103 * 1440L).timesOn(101))
    }
}
