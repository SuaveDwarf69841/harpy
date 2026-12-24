package app.harpy.feature.bookings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate

/** Repeating lessons on the real database. */
@RunWith(RobolectricTestRunner::class)
class RunScreensTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()

    private fun lessons() = SampleData.create().let { data ->
        data.copy(bookings = data.bookings + (0L..3L).map { Booking(20 + it, "", BookingType.LESSON, clientId = 2, date = today + 5 + 7 * it, startMinute = 600, endMinute = 645, seriesId = 20, studentId = 1) })
    }

    private fun run(data: app.harpy.data.HarpyData) = data.bookings.filter { it.seriesId == 20L }.sortedBy { it.date }

    @Test fun changingTheRest() {
        val app = LiveApp(compose, Routes.editBooking(21), lessons())
        compose.onNodeWithText("Venue").performScrollTo().performTextInput("Studio")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Change the later lessons too?").assertIsDisplayed()
        compose.screenshot("run-change")
        compose.onNodeWithText("This and 2 later").performClick()
        val saved = run(app.until { data -> data.bookings.any { it.venue == "Studio" } })
        assertEquals(listOf("", "Studio", "Studio", "Studio"), saved.map { it.venue })
        assertEquals("the days are the same as before", lessons().bookings.filter { it.seriesId == 20L }.map { it.date }, saved.map { it.date })
    }

    @Test fun cancellingOnlyOne() {
        val app = LiveApp(compose, Routes.booking(21), lessons())
        compose.onNodeWithText("Lesson, Isla").assertIsDisplayed()
        compose.onNodeWithText("Confirmed").performClick()
        compose.onNodeWithText("Cancelled").performClick()
        compose.onNodeWithText("Cancel the later lessons too?").assertIsDisplayed()
        compose.onNodeWithText("Keep it").assertIsDisplayed()
        compose.screenshot("run-cancel")
        compose.onNodeWithText("Only this one").performClick()
        val saved = run(app.until { data -> data.booking(21)!!.status == BookingStatus.CANCELLED })
        assertEquals(1, saved.count { it.status == BookingStatus.CANCELLED })
        compose.screenshot("booking-in-run")
    }

    @Test fun deletingTheRest() {
        val app = LiveApp(compose, Routes.editBooking(22), lessons())
        compose.onNodeWithText("Delete booking").performScrollTo().performClick()
        compose.onNodeWithText("This and 1 later").performClick()
        assertEquals(listOf(20L, 21L), run(app.until { data -> data.booking(22) == null }).map { it.id })
    }

    @Test fun aNewClientStudentAndRunAreSavedTogether() {
        val app = LiveApp(compose, Routes.editBooking(), lessons())
        compose.onNodeWithText("Lesson").performClick()
        compose.onNodeWithText("Choose a client").performClick()
        compose.onNodeWithText("Add a new client").performClick()
        compose.onNodeWithText("Name").performTextInput("Grace Okafor")
        compose.onNodeWithText("No student chosen").performScrollTo().performClick()
        compose.onNodeWithText("Add a student").performClick()
        compose.onNodeWithText("Student's name").performScrollTo()
        compose.onNodeWithText("Add booking").performClick()
        compose.onNodeWithText("Add the student's name.").assertExists()
        compose.onNodeWithText("Student's name").performTextInput("Ben ")
        compose.onNodeWithText("Leave empty to call it “Lesson, Ben”").assertExists()
        compose.screenshot("booking-new-student")
        compose.onNodeWithText("Doesn't repeat").performScrollTo().performClick()
        compose.onNodeWithText("Every week").performClick()
        compose.onNodeWithText("How many bookings").performScrollTo().performTextReplacement("3")
        compose.onNodeWithText("Not chosen yet").performScrollTo().performClick()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("Add 3 bookings").performClick()

        val data = app.until { it.student(2) != null && it.bookings.count { b -> b.studentId == 2L } == 3 }
        val added = data.bookings.filter { it.studentId == 2L }
        assertEquals("Ben" to "Grace Okafor", data.student(2)!!.name to data.client(data.student(2)!!.clientId)!!.name)
        assertEquals(setOf(added.first().id), added.map { it.seriesId }.toSet())
        assertEquals(setOf(data.student(2)!!.clientId), added.map { it.clientId }.toSet())
    }

    @Test fun addingMoreToTheRunKeepsItOneRun() {
        val app = LiveApp(compose, Routes.booking(20), lessons())
        compose.onNodeWithText("Lesson 1 of 4", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Add more lessons").performScrollTo().performClick()
        compose.onNodeWithText("Add 4 bookings").performClick()
        val saved = run(app.until { data -> run(data).size == 8 })
        assertEquals((0L..7L).map { today + 5 + 7 * it }, saved.map { it.date })
    }

    @Test fun anotherTypeOfBookingHasNoStudent() {
        val app = LiveApp(compose, Routes.editBooking(2), SampleData.create())
        compose.onNodeWithText("Event").performClick()
        compose.onNodeWithText("Save").performClick()
        assertNull(app.until { it.booking(2)!!.type == BookingType.EVENT }.booking(2)!!.studentId)
    }

    @Test fun smallPhoneWithLargeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        LiveApp(compose, Routes.booking(21), lessons())
        compose.onNodeWithText("Confirmed").performScrollTo().performClick()
        compose.onNodeWithText("Cancelled").performClick()
        compose.onNodeWithText("This and 2 later").assertIsDisplayed()
        compose.screenshot("large-run-change")
        compose.onNodeWithText("Keep it").performClick()
        compose.onNodeWithText("Add more lessons").performScrollTo()
        compose.screenshot("large-booking-lower")
    }

    @Test fun timesFitInTheFormAtTheLargestTextSize() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        LiveApp(compose, Routes.editBooking(21), lessons())
        compose.onNodeWithText("Finish").performScrollTo()
        compose.screenshot("large-booking-form")
        compose.onNodeWithText("Setup").performScrollTo()
        compose.screenshot("large-booking-form-lower")
    }
}
