package app.harpy.feature.phonecalendar

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.feature.bookings.asFullDate
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class PhoneCalendarScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()
    private val today = LocalDate.now()

    /** The app outlives its test, so stop it copying into the next one's calendar. */
    @After fun stopCopying() = app.calendarCopy.store.update { CalendarLink() }

    private fun phone(allowed: Boolean = true) = FakeCalendars.install(allowed).apply {
        addCalendar(1, "Personal", "harpist@example.com")
        addCalendar(2, "My calendar", "My calendar", "LOCAL")
        addCalendar(3, "Holidays in Australia", "harpist@example.com", access = 200)
        addEvent(1, "Dentist", today.atTime(15, 30), today.atTime(16, 30))
        addEvent(3, "Christmas Eve", today.atStartOfDay(), today.plusDays(1).atStartOfDay(), java.time.ZoneOffset.UTC) { put("allDay", 1) }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun busy() = SampleData.create().let { it.copy(bookings = it.bookings + Booking(10, "", BookingType.WEDDING, clientId = 1, date = today.toEpochDay(), startMinute = 840, endMinute = 960, travelMinutes = 40, setupMinutes = 45, venue = "Rose Garden")) }

    @Test fun offToBeginWith() {
        phone(allowed = false)
        compose.openHarpy(Routes.PHONE_CALENDAR)
        compose.onNodeWithText("Copy bookings to my calendar").assertIsDisplayed()
        compose.screenshot("phone-calendar-off")
    }

    @Test fun choosingWhatToCopy() {
        phone()
        app.calendarCopy.store.update { CalendarLink(copying = true, target = CalendarRef(1, "harpist@example.com", "com.google"), reading = true) }
        compose.openHarpy(Routes.PHONE_CALENDAR, dark = true)
        waitFor("Personal, harpist@example.com")
        compose.screenshot("phone-calendar-dark")
        compose.onNodeWithText("Show my other events in Harpy").performScrollTo()
        compose.screenshot("phone-calendar-dark-lower")
    }

    @Test fun otherEventsShowInTheCalendarAndWarnOfClashes() {
        phone()
        app.calendarCopy.store.update { CalendarLink(reading = true) }
        compose.openHarpy(Routes.CALENDAR, busy())
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Christmas Eve, All day, Holidays in Australia").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Wedding, Priya Nair, 2:00 pm to 4:00 pm, Rose Garden, leave 12:35 pm, overlaps with Dentist").assertExists()
        compose.onNodeWithContentDescription("Bookings overlap on ${today.toEpochDay().asFullDate(today.toEpochDay())}").assertExists()
        compose.screenshot("calendar-phone-events")
    }

    @Test fun aBookingWarnsAboutOtherEvents() {
        phone()
        app.calendarCopy.store.update { CalendarLink(reading = true) }
        compose.openHarpy(Routes.booking(10), busy())
        waitFor("Overlaps with Dentist")
        compose.screenshot("booking-phone-clash")
    }

    /** From switching it on to the event in the calendar, through the real database and app. */
    @Test fun switchingItOnCopiesTheBookings() {
        val phone = phone()
        LiveApp(compose, Routes.PHONE_CALENDAR)
        compose.onNodeWithText("Copy bookings to my calendar").performClick()
        compose.onNodeWithText("Save").performClick()
        waitFor("Choose where your bookings should go.") // The calendars are read in the background.
        compose.onNodeWithText("Choose a calendar").performScrollTo().performClick()
        compose.onNodeWithText("Personal, harpist@example.com").performClick()
        compose.screenshot("phone-calendar")
        assertEquals("nothing is copied before it is saved", listOf("Dentist"), phone.titles(1))
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10_000) { phone.titles(1).size == 5 }
        assertEquals(listOf("Dentist", "Wedding, Priya Nair (3:00 pm)", "Isla's lesson", "Enquiry: Funeral (11:00 am)", "Christmas in the atrium (6:30 pm)"), phone.titles(1))
    }
}
