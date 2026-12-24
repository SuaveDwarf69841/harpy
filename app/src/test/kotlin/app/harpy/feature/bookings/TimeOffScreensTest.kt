package app.harpy.feature.bookings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.IdlingPolicies
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.data.TimeOff
import app.harpy.domain.asLongDate
import app.harpy.feature.invoices.asDates
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class TimeOffScreensTest {
    @get:Rule val compose = createComposeRule()
    @Before fun impatient() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val today = LocalDate.now().toEpochDay()

    /** Isla comes every week, and two of her lessons are in the holidays. So is a hotel booking. */
    private val holidays = TimeOff(1, today + 8, today + 21, "Summer holidays")
    private val data = SampleData.create().let { data ->
        data.copy(
            timeOff = listOf(holidays),
            bookings = data.bookings + (0L..3L).map { Booking(20 + it, type = BookingType.LESSON, clientId = 2, date = today + 5 + 7 * it, startMinute = 600, endMinute = 645, seriesId = 20, studentId = 1) },
        )
    }

    private fun HarpyData.cancelled() = bookings.filter { it.status == BookingStatus.CANCELLED }.map { it.id }

    @Test fun aNewRunSkipsTheHolidays() {
        val app = LiveApp(compose, Routes.editBooking(date = today + 1, clientId = 2, studentId = 1), data)
        compose.onNodeWithText("Doesn't repeat").performScrollTo().performClick()
        compose.onNodeWithText("Every week").performClick()
        compose.onNodeWithText("How many bookings").performScrollTo().performTextReplacement("3")
        compose.onNodeWithText("Nothing on ${listOf(today + 8, today + 15).asDates()} (Summer holidays)").performScrollTo().assertIsDisplayed()
        compose.screenshot("run-skips")
        compose.onNodeWithText("Add 3 bookings").performClick()
        val added = app.until { it.bookings.size == data.bookings.size + 3 }.bookings.filter { it.id > 23 }
        assertEquals(listOf(today + 1, today + 22, today + 29), added.map { it.date })
    }

    @Test fun workingThroughThemIsAChoiceAndSaysSo() {
        compose.openHarpy(Routes.editBooking(date = today + 1, clientId = 2, studentId = 1), data)
        compose.onNodeWithText("Doesn't repeat").performScrollTo().performClick()
        compose.onNodeWithText("Every week").performClick()
        compose.onNodeWithText("Skip my time off").performScrollTo().performClick()
        compose.onNodeWithText("2 of these are in your time off, Summer holidays.").performScrollTo().assertIsDisplayed()
        compose.screenshot("run-works-through")
    }

    @Test fun holidaysCanBeAddedFromTheForm() {
        val app = LiveApp(compose, Routes.editBooking(date = today + 1, clientId = 2, studentId = 1), data.copy(timeOff = emptyList()))
        compose.onNodeWithText("Doesn't repeat").performScrollTo().performClick()
        compose.onNodeWithText("Every week").performClick()
        compose.onAllNodesWithText("Skip my time off").assertCountEquals(0)
        compose.onNodeWithText("Add holidays to skip").performScrollTo().performClick()
        compose.onNodeWithText("Name (optional)").performTextInput("Camping ")
        compose.screenshot("time-off-dialog")
        compose.onNodeWithText("Save").performClick()
        assertEquals(TimeOff(1, today + 1, today + 1, "Camping"), app.until { it.timeOff.isNotEmpty() }.timeOff.single())
        app.untilShown("Skip my time off")
    }

    @Test fun lessonsInItCanBeCancelledTogether() {
        val app = LiveApp(compose, Routes.TIME_OFF, data)
        compose.onNodeWithText("Summer holidays").assertIsDisplayed()
        compose.onNodeWithText("${holidays.firstDay.asLongDate()} to ${holidays.lastDay.asLongDate()}").assertIsDisplayed()
        // Its two lessons, the hotel, and an enquiry on the same day.
        compose.onNodeWithText("4 bookings still in your calendar").assertIsDisplayed()
        compose.screenshot("time-off")
        compose.onNodeWithText("Cancel the 2 lessons").performClick()
        compose.onNode(isDialog()).captureRoboImage("build/screenshots/time-off-cancel.png")
        compose.onNodeWithText("Keep them").performClick()
        assertEquals(emptyList<Long>(), app.load().cancelled())
        compose.onNodeWithText("Cancel the 2 lessons").performClick()
        compose.onNodeWithText("Cancel them").performClick()
        val after = app.until { it.cancelled().isNotEmpty() }
        assertEquals(listOf(21L, 22L), after.cancelled())
        assertEquals("their client doesn't know yet", listOf(21L, 22L), after.toTell(today).single().changes.map { it.booking.id })
        app.untilShown("2 bookings still in your calendar")
        compose.onNodeWithText("2 cancelled lessons that nobody has been told about").assertIsDisplayed()
        compose.screenshot("time-off-cancelled")

        compose.onNodeWithText("Put them back").performClick()
        val back = app.until { it.cancelled().isEmpty() }
        assertEquals(after.bookings.map { if (it.id in 21L..22L) it.copy(status = BookingStatus.CONFIRMED) else it }, back.bookings)
        assertEquals("nothing to tell them after all", emptyList<Any>(), back.toTell(today))
        app.untilShown("4 bookings still in your calendar")

        // Once their client knows, each lesson is between the two of them.
        compose.onNodeWithText("Cancel the 2 lessons").performClick()
        compose.onNodeWithText("Cancel them").performClick()
        app.untilShown("Put them back")
        app.write { bookings().forgetChanges(listOf(21, 22)) }
        app.until { it.untoldChanges.isEmpty() }
        app.settle()
        compose.onAllNodesWithText("Put them back").assertCountEquals(0)
    }

    @Test fun itCanBeChangedAndDeleted() {
        val app = LiveApp(compose, Routes.TIME_OFF, data)
        compose.onNodeWithText("Summer holidays").performClick()
        compose.onNodeWithText("Name (optional)").performTextReplacement("Camping")
        compose.onNodeWithText("Save").performClick()
        app.until { it.timeOff.single().title == "Camping" }
        app.untilShown("Camping")
        compose.onNodeWithText("Camping").performClick()
        compose.onNodeWithText("Delete").performClick()
        app.until { it.timeOff.isEmpty() }
        app.untilShown("No time off coming up")
        compose.onNodeWithText("Put back").performClick()
        app.until { it.timeOff.size == 1 }
    }

    @Test fun theCalendarShowsIt() {
        val monday = today.monday + 7
        compose.openHarpy(Routes.CALENDAR, data.copy(timeOff = listOf(TimeOff(1, monday, monday + 20, "Summer holidays"))))
        compose.onNodeWithContentDescription("Next week").performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasContentDescription("Summer holidays", substring = true)).assertCountEquals(7)
        compose.screenshot("calendar-time-off")
        compose.onNodeWithContentDescription("Time off").performClick()
        compose.screenshot("calendar-to-time-off")
        compose.onNodeWithContentDescription("Add time off").assertExists()
    }

    @Test fun aWholeWeekOffSaysSo() {
        val monday = today.monday + 28
        compose.openHarpy(Routes.CALENDAR, SampleData.create().copy(timeOff = listOf(TimeOff(1, monday, monday + 6))))
        repeat(4) { compose.onNodeWithContentDescription("Next week").performClick(); compose.waitForIdle() }
        compose.onNodeWithText("You're off this week").performScrollTo().assertIsDisplayed()
        compose.screenshot("calendar-week-off")
    }

    @Test fun inTheDark() {
        val monday = today.monday + 7
        compose.openHarpy(Routes.CALENDAR, data.copy(timeOff = listOf(TimeOff(1, monday + 2, monday + 20, "Summer holidays"))), dark = true)
        compose.onNodeWithContentDescription("Next week").performClick()
        compose.screenshot("calendar-time-off-dark")
    }

    @Test fun largestText() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h1400dp-xhdpi")
        compose.openHarpy(Routes.TIME_OFF, data)
        compose.screenshot("time-off-large")
    }
}
