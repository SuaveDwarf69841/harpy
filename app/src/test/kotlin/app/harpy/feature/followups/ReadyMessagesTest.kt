package app.harpy.feature.followups

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.data.Student
import app.harpy.domain.timeBlock
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.LocalTime

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
class ReadyMessagesTest {
    @get:Rule val compose = createComposeRule()

    private val day = LocalDate.of(2027, 3, 6).toEpochDay()
    // Leaves at 2:15 pm and arrives at 3:15 pm for a 4:00 pm start.
    private val wedding = Booking(1, "", BookingType.WEDDING, BookingStatus.CONFIRMED, 1, day, 960, 1080, venue = "Rose Hall", travelMinutes = 60, setupMinutes = 45)
    private val lesson = Booking(2, "", BookingType.LESSON, BookingStatus.CONFIRMED, 1, day, 960, 1005, studentId = 5)
    private val data = HarpyData(
        settings = Settings(businessName = "Example Harp"), clients = listOf(Client(1, "Mia Hart")),
        students = listOf(Student(5, 1, "Isla Hart")), bookings = listOf(wedding, lesson),
    )

    private fun said(booking: Booking, hour: Int, minute: Int, onDay: Long = day) = data.readyMessages(booking, onDay * 24 * 60 + hour * 60 + minute)
    private fun way(booking: Booking, hour: Int, minute: Int) = said(booking, hour, minute).firstOrNull { it.subject == "On my way" }?.text

    @Test fun arrivalIsWorkedOutFromNow() {
        assertEquals("Hi Mia Hart,\n\nI'm on my way, and should be there at about 3:15 pm.\n\nKind regards,\nExample Harp", way(wedding, 14, 12))
        assertEquals("ten minutes behind is nothing to say sorry for", "I'm on my way, and should be there at about 3:25 pm.", way(wedding, 14, 25)!!.lines()[2])
        assertEquals("I'm sorry, I'm running late. I'm on my way now, and should be there at about 3:30 pm.", way(wedding, 14, 26)!!.lines()[2])
    }

    @Test fun onMyWayIsOnlyThereWhenItCouldBeTrue() {
        assertEquals(null, way(wedding, 12, 14))
        assertTrue(way(wedding, 12, 15) != null)
        assertEquals("too late to be on the way", emptyList<ReadyMessage>(), said(wedding, 16, 0))
        assertEquals("the student comes to the harpist", null, way(lesson, 15, 50))
        assertEquals("not agreed yet", emptyList<ReadyMessage>(), said(wedding.copy(status = BookingStatus.ENQUIRY), 14, 0))
        assertEquals("nobody to tell", emptyList<ReadyMessage>(), said(wedding.copy(clientId = null), 14, 0))
    }

    @Test fun aLessonGetsAReminderAndAnEventItsDetails() {
        val reminder = said(lesson, 9, 0, day - 1).single()
        assertEquals("Harp lesson on 6 March 2027", reminder.subject)
        assertEquals(
            "This is a reminder of Isla's harp lesson on Saturday 6 March 2027 at 4:00 pm. If that no longer suits you, please let me know as soon as you can.",
            reminder.text.lines()[2],
        )
        assertTrue(said(lesson.copy(venue = "Rose Hall"), 9, 0, day - 1).single().text.contains("at 4:00 pm, at Rose Hall."))
        val details = said(wedding, 9, 0, day - 30).single()
        assertEquals("Your wedding on 6 March 2027", details.subject)
        assertTrue(details.text, details.text.contains("I'm looking forward to playing at your wedding on Saturday 6 March 2027."))
    }

    @Test fun aFuneralIsSpokenOfGently() {
        val funeral = said(wedding.copy(type = BookingType.FUNERAL), 9, 0, day - 3).single()
        assertEquals("The funeral on 6 March 2027", funeral.subject)
        assertTrue(funeral.text, funeral.text.contains("I'll be playing at the funeral on Saturday 6 March 2027.") && !funeral.text.contains("forward"))
    }

    @Test fun oneTapFromHomeOpensAText() {
        val now = LocalTime.now().let { it.hour * 60 + it.minute }
        val today = LocalDate.now().toEpochDay()
        val soon = Booking(40, "", BookingType.WEDDING, BookingStatus.CONFIRMED, 1, today + (now + 90) / 1440, (now + 90) % 1440, (now + 150) % 1440, venue = "Rose Hall", travelMinutes = 30, setupMinutes = 30)
        val sample = SampleData.create()
        val live = sample.copy(bookings = sample.bookings.filter { it.timeBlock().start > soon.timeBlock().start } + soon)
        compose.openHarpy(Routes.HOME, live)
        compose.onNodeWithText("On my way").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/on-my-way.png")
        compose.onAllNodesWithText("Text").onLast().performClick()
        val text = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertTrue(text.getStringExtra("sms_body")!!.contains("I'm on my way, and should be there at about "))
        compose.onNodeWithText("Close").performClick()
        compose.onAllNodesWithText("Close").assertCountEquals(0)
    }

    @Test fun aBookingShowsWhatThereIsToSend() {
        // The longest message there is, on a small phone with large text.
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h640dp-xhdpi")
        val today = LocalDate.now().toEpochDay()
        val sample = SampleData.create()
        val ahead = sample.bookings.first { it.type == BookingType.WEDDING }.copy(status = BookingStatus.CONFIRMED, date = today + 20, clientId = 1)
        compose.openHarpy(Routes.booking(ahead.id), sample.copy(bookings = sample.bookings.filter { it.id != ahead.id } + ahead))
        compose.onNodeWithText("Check the details").performScrollTo()
        captureScreenRoboImage("build/screenshots/ready-row.png")
        compose.onNodeWithText("Check the details").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/ready-details.png")
        compose.onAllNodesWithText("Email").onLast().assertIsDisplayed()
        compose.onNodeWithText("Close").performClick()
    }
}
