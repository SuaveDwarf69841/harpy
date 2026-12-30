package app.harpy.feature.bookings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.data.TimeOff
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
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A full week: next week, so it doesn't matter which day the tests run on. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class CalendarScreenTest {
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
            Booking(8, "High tea", BookingType.EVENT, BookingStatus.COMPLETED, 3, monday - 9, 840, 960, 25, 30, "Harbour View Hotel"),
        ),
    )

    private fun otherEvents() {
        val phone = FakeCalendars.install()
        phone.addCalendar(1, "Personal", "harpist@example.com")
        fun at(day: Int, hour: Int, minute: Int = 0) = (monday + day).toDate().atTime(hour, minute)
        phone.addEvent(1, "Dentist", at(0, 9), at(0, 10)) { put("displayColor", 0xFF039BE5.toInt()); put("eventLocation", "12 Hay St") }
        phone.addEvent(1, "Dinner with Sam", at(5, 19), at(5, 21)) { put("displayColor", 0xFF33B679.toInt()) }
        phone.addEvent(1, "School holidays", (monday + 1).toDate().atStartOfDay(), (monday + 3).toDate().atStartOfDay(), ZoneOffset.UTC) { put("allDay", 1); put("displayColor", 0xFFF6BF26.toInt()) }
        app.calendarCopy.store.update { CalendarLink(reading = true) }
    }

    private fun open(view: String? = null, data: HarpyData = fullWeek(), dark: Boolean = false) {
        compose.openHarpy(Routes.CALENDAR, data, dark)
        if (view != null) choose(view)
    }

    private fun choose(view: String) {
        compose.onNode(hasContentDescription("Change view from", substring = true)).performClick()
        compose.onNodeWithText(view).performClick()
        compose.waitForIdle()
    }

    private fun nextPage() {
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.waitForIdle()
    }

    private fun waitFor(spoken: String) = compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(spoken, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun everythingInTheWeekShows() {
        otherEvents()
        open()
        nextPage()
        waitFor("Dinner with Sam")
        compose.screenshot("week")
        compose.onNodeWithContentDescription("Wedding, Priya Nair, 3:00 pm to 5:00 pm, Rose Garden, leave 1:30 pm, overlaps with New Year's ball").assertExists()
        compose.onNodeWithContentDescription("Funeral, Enquiry, 11:00 am to 12:00 pm, Karrakatta Chapel, leave 10:00 am").assertExists()
        compose.onNodeWithContentDescription("Dentist, 9:00 am to 10:00 am, 12 Hay St, Personal").assertExists()
        compose.onNodeWithContentDescription("School holidays, All day, Personal").assertExists()
        compose.onNodeWithContentDescription("Brunch", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Bookings overlap on ${(monday + 5).asFullDate(today)}").performClick()
        compose.onNodeWithText("New Year's ball overlaps with Dinner with Sam").assertIsDisplayed()
        compose.screenshot("day")
    }

    @Test fun dark() {
        otherEvents()
        open(dark = true)
        nextPage()
        waitFor("Dinner with Sam")
        compose.screenshot("week-dark")
        choose("3 days")
        nextPage()
        compose.screenshot("three-days-dark")
    }

    @Test fun aLateFinishCarriesOnTheNextDay() {
        open("Day", fullWeek().let { it.copy(bookings = listOf(it.bookings[5].copy(date = today))) })
        compose.onNodeWithContentDescription("New Year's ball, 6:30 pm to 12:30 am, Harbour View Hotel, leave 5:05 pm").assertIsDisplayed()
        nextPage()
        compose.onNodeWithContentDescription("New Year's ball", substring = true).assertExists()
        compose.screenshot("day-after")
    }

    @Test fun month() {
        otherEvents()
        open("Month", fullWeek().copy(timeOff = listOf(TimeOff(1, monday + 9, monday + 20, "Summer holidays"))))
        if ((monday + 5).month != today.month) nextPage()
        val saturday = "${(monday + 5).asFullDate(today)}, 2 bookings, other events, overlap"
        waitFor(saturday)
        compose.screenshot("month")
        compose.onNodeWithContentDescription(saturday).performClick()
        compose.onNodeWithText("Wedding, Priya Nair overlaps with New Year's ball").assertIsDisplayed()
    }

    @Test fun schedule() {
        otherEvents()
        open("Schedule", fullWeek().copy(timeOff = listOf(TimeOff(1, monday + 9, monday + 20, "Summer holidays"))))
        compose.onNodeWithText("Nothing on. Tap to add a booking.").assertIsDisplayed()
        compose.screenshot("schedule")
        val list = compose.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("Dinner with Sam"))
        list.performScrollToNode(hasText("New Year's ball"))
        compose.onNodeWithText("Leave 5:05 pm, home 1:10 am ${(monday + 6).weekday().take(3)}").assertExists()
        compose.screenshot("schedule-lower")
        list.performScrollToNode(hasText("Brunch"))
        compose.onNodeWithText("Cancelled").assertExists()
        list.performScrollToNode(hasText("High tea"))
        compose.onNodeWithText("Completed").assertIsDisplayed()
        compose.screenshot("schedule-past")
        compose.onNodeWithText("High tea").performClick()
        compose.onNodeWithText("Booking").assertIsDisplayed()
    }

    @Test fun smallPhoneWithLargeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        open()
        nextPage()
        compose.screenshot("large-week")
        choose("Day")
        compose.screenshot("large-day")
        choose("Month")
        compose.screenshot("large-month")
        choose("Schedule")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("New Year's ball"))
        compose.screenshot("large-schedule")
    }

    @Test fun touchingABookingOpensIt() {
        open()
        nextPage()
        compose.onNodeWithContentDescription("Wedding, Priya Nair, 3:00 pm", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Booking").assertIsDisplayed()
        compose.onNodeWithText("Rose Garden").assertExists()
    }

    @Test fun touchingAnEmptyHourAddsABookingThere() {
        open()
        nextPage()
        // Friday at 9:15 am. The hours start just before 8, and their labels take about a tenth of the width.
        compose.onNodeWithTag(HOURS).performTouchInput { click(Offset(width * 0.1f + width * 0.9f * 4.5f / 7, (9.25f - 7.8f) * 52.dp.toPx())) }
        val here = "Add a booking at 9:00 am, ${(monday + 4).asFullDate(today)}"
        compose.screenshot("week-new")
        compose.onNodeWithContentDescription(here).assertExists()
        compose.onNodeWithContentDescription(here).performClick()
        compose.onNodeWithText("New booking").assertIsDisplayed()
        compose.onNode(hasText("Start") and hasText("9:00 am")).assertExists()
        compose.onNodeWithText("Not chosen yet").assertDoesNotExist()
    }

    @Test fun theButtonAsksForTheDateUnlessADayIsOpen() {
        open()
        compose.onNodeWithContentDescription("Add booking").performClick()
        compose.onNodeWithText("Not chosen yet").assertExists()
    }

    @Test fun theLastViewIsKept() {
        open("Day")
        compose.onNodeWithText("Home").performClick()
        compose.onAllNodesWithText("Calendar").onLast().performClick()
        compose.onNodeWithContentDescription("Change view from Day").assertIsDisplayed()
    }

    @Test fun turningPagesAndComingBackToToday() {
        open()
        compose.onNodeWithContentDescription(today.asFullDate(today)).assertIsDisplayed()
        repeat(5) { nextPage() }
        compose.onNodeWithText(monthName(today.monday + 35, today.monday + 41, today)).assertIsDisplayed()
        compose.onNodeWithContentDescription("Go to today").performClick()
        compose.onNodeWithContentDescription(today.asFullDate(today)).assertIsDisplayed()
    }

    @Test fun jumpingToAnotherDate() {
        open()
        compose.onNodeWithText(monthName(today.monday, today.monday + 6, today)).performClick()
        compose.onNodeWithContentDescription("Change to next month").performClick()
        val there = LocalDate.now().plusMonths(1).withDayOfMonth(15).toEpochDay()
        compose.onNodeWithText(there.toDate().format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH)), substring = true).performClick()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithContentDescription(there.asFullDate(today)).assertIsDisplayed()
    }
}
