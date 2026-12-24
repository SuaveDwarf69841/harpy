package app.harpy.feature.bookings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.CalendarLink
import app.harpy.feature.phonecalendar.FakeCalendars
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A full week: next week, so it doesn't matter which day the tests run on. */
@RunWith(RobolectricTestRunner::class)
class WeekScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()
    private val today = LocalDate.now().toEpochDay()
    private val monday = today.monday + 7

    /** The app outlives its test, so leave the link as it was found. */
    @After fun unlink() = app.calendarCopy.store.update { CalendarLink() }

    private fun fullWeek() = SampleData.create().copy(
        bookings = listOf(
            Booking(1, "", BookingType.LESSON, clientId = 2, date = monday, startMinute = 930, endMinute = 975, studentId = 1),
            Booking(2, "Ana's lesson", BookingType.LESSON, date = monday, startMinute = 975, endMinute = 1020),
            Booking(3, "Harp and flute", BookingType.OTHER, date = monday + 2, startMinute = 600, endMinute = 720, travelMinutes = 20),
            Booking(4, "", BookingType.FUNERAL, BookingStatus.ENQUIRY, null, monday + 3, 660, 720, 30, 30, "Karrakatta Chapel"),
            Booking(5, "", BookingType.WEDDING, BookingStatus.CONFIRMED, 1, monday + 5, 15 * 60, 17 * 60, 45, 45, "Rose Garden"),
            Booking(6, "New Year's ball", BookingType.EVENT, BookingStatus.CONFIRMED, 3, monday + 5, 18 * 60 + 30, 30, 40, 45, "Harbour View Hotel"),
            Booking(7, "Brunch", BookingType.EVENT, BookingStatus.CANCELLED, 3, monday + 6, 600, 720, 25, 30, "Harbour View Hotel"),
        ),
    )

    private fun otherEvents() {
        val phone = FakeCalendars.install()
        phone.addCalendar(1, "Personal", "harpist@example.com")
        fun at(day: Int, hour: Int, minute: Int = 0) = (monday + day).toDate().atTime(hour, minute)
        phone.addEvent(1, "Dentist", at(0, 9), at(0, 10))
        phone.addEvent(1, "Dinner with Sam", at(5, 19), at(5, 21))
        phone.addEvent(1, "School holidays", (monday + 1).toDate().atStartOfDay(), (monday + 3).toDate().atStartOfDay(), ZoneOffset.UTC) { put("allDay", 1) }
        app.calendarCopy.store.update { CalendarLink(reading = true) }
    }

    private fun openNextWeek(dark: Boolean = false) {
        compose.openHarpy(Routes.CALENDAR, fullWeek(), dark)
        compose.onNodeWithContentDescription("Next week").performClick()
    }

    @Test fun everythingInTheWeekShows() {
        otherEvents()
        openNextWeek()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Dinner with Sam").fetchSemanticsNodes().isNotEmpty() }
        compose.screenshot("week")
        val saturday = (monday + 5).asFullDate(today)
        compose.onNodeWithContentDescription("$saturday, 2 bookings, other events, overlap").performClick()
        compose.onNodeWithText("6:30 pm to 12:30 am").assertIsDisplayed()
        compose.onNodeWithText("Overlaps with New Year's ball").assertExists()
        compose.onNodeWithText("Overlaps with Wedding, Priya Nair and 1 other").assertExists()
        compose.screenshot("week-saturday")
        compose.onNodeWithText((monday + 4).asFullDate(today)).performScrollTo()
        compose.screenshot("week-list")
    }

    @Test fun dark() {
        otherEvents()
        openNextWeek(dark = true)
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Dinner with Sam").fetchSemanticsNodes().isNotEmpty() }
        compose.screenshot("week-dark")
    }

    @Test fun smallPhoneWithLargeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        openNextWeek()
        compose.onNodeWithText("8 am", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(WEEK_GRID).performScrollTo()
        compose.screenshot("large-week")
        compose.onNodeWithText((monday + 1).asFullDate(today)).performScrollTo()
        compose.screenshot("large-week-list")
    }

    @Test fun touchingABookingOpensIt() {
        openNextWeek()
        // Saturday's column, at the middle of the wedding: 4 pm in a week that runs from 8 am to 2 am.
        compose.onNodeWithTag(WEEK_GRID).performTouchInput { click(Offset(width * 0.1f + width * 0.9f * 5.25f / 7, height * 8f / 18)) }
        compose.onNodeWithText("Rose Garden").assertIsDisplayed()
        compose.onNodeWithText("Booking").assertIsDisplayed()
    }

    @Test fun touchingAnEmptyDayChoosesIt() {
        openNextWeek()
        compose.onNodeWithTag(WEEK_GRID).performTouchInput { click(Offset(width * 0.1f + width * 0.9f * 4.5f / 7, height * 0.2f)) }
        compose.onNodeWithContentDescription((monday + 4).asFullDate(today)).assertIsSelected()
        compose.onNodeWithContentDescription("Add booking").performClick()
        compose.onNodeWithText((monday + 4).weekday()).assertExists()
    }

    @Test fun swipingTurnsTheWeek() {
        compose.openHarpy(Routes.CALENDAR, fullWeek())
        compose.onNodeWithTag(WEEK_GRID).performTouchInput { swipeLeft() }
        compose.onNodeWithText(weekName(monday, today)).assertIsDisplayed()
        compose.onNodeWithText("Lesson, Isla").performScrollTo().assertIsDisplayed()
    }

    @Test fun jumpingToAnotherDate() {
        compose.openHarpy(Routes.CALENDAR, fullWeek())
        compose.onNodeWithText(weekName(today.monday, today)).performClick()
        compose.onNodeWithContentDescription("Change to next month").performClick()
        val there = LocalDate.now().plusMonths(1).withDayOfMonth(15).toEpochDay()
        compose.onNodeWithText(there.toDate().format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH)), substring = true).performClick()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText(weekName(there.monday, today)).assertIsDisplayed()
        compose.onNodeWithContentDescription(there.asFullDate(today)).assertIsSelected()
    }
}
