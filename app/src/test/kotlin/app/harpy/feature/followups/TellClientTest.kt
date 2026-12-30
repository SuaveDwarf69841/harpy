package app.harpy.feature.followups

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.IdlingPolicies
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.UntoldChange
import app.harpy.feature.bookings.BookingForm
import app.harpy.feature.bookings.save
import app.harpy.feature.bookings.toTell
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class TellClientTest {
    @get:Rule val compose = createComposeRule()
    @Before fun impatient() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val today = LocalDate.now().toEpochDay()
    private val data = SampleData.create().let { data ->
        data.copy(bookings = data.bookings + (0L..3L).map { Booking(20 + it, type = BookingType.LESSON, clientId = 2, date = today + 5 + 7 * it, startMinute = 600, endMinute = 645, seriesId = 20, studentId = 1) })
    }

    @Test fun cancellingOffersAMessageUntilTheyKnow() {
        val app = LiveApp(compose, Routes.booking(2), data)
        compose.onAllNodesWithText("Let Tom Whitlam know").assertCountEquals(0)
        compose.onNodeWithText("Confirmed").performClick()
        compose.onNodeWithText("Cancelled").performClick()
        assertEquals(listOf(UntoldChange(2, today + 3, 960)), app.until { it.untoldChanges.isNotEmpty() }.untoldChanges)
        app.untilShown("Let Tom Whitlam know")
        compose.onNodeWithText("You cancelled", substring = true).assertIsDisplayed()
        compose.screenshot("tell-cancelled")
        compose.onNodeWithText("They know").performScrollTo().performClick()
        app.until { it.untoldChanges.isEmpty() }
        app.settle()
        compose.onAllNodesWithText("Let Tom Whitlam know").assertCountEquals(0)
    }

    @Test fun movingARunOffersOneMessageForAllOfIt() {
        val app = LiveApp(compose, Routes.FOLLOW_UPS, data)
        app.write { load().booking(20)!!.let { save(BookingForm(it.copy(date = it.date + 1, startMinute = 630, endMinute = 675)), wholeRun = true) } }
        app.untilShown("Let Tom Whitlam know")
        compose.onNodeWithText("4 lessons changed. One message covers them all.").assertIsDisplayed()
        compose.screenshot("tell-list")
        // A second change still compares with what the client was first told.
        app.write { load().booking(20)!!.let { save(BookingForm(it.copy(startMinute = 660, endMinute = 705))) } }
        assertEquals(UntoldChange(20, today + 5, 600), app.load().untoldChanges.single { it.bookingId == 20L })
        app.write { load().booking(21)!!.let { save(BookingForm(it.copy(date = today + 12, startMinute = 600, endMinute = 645))) } }
        assertEquals("put back as it was", listOf(20L, 22, 23), app.load().toTell(today).single().changes.map { it.booking.id })
        compose.onNodeWithText("They know").performScrollTo().performClick()
        app.until { it.toTell(today).isEmpty() }
        app.settle()
        compose.onAllNodesWithText("Let Tom Whitlam know").assertCountEquals(0)
    }

    @Test fun newBookingsAndNotesAreNotNews() {
        val app = LiveApp(compose, Routes.HOME, data)
        app.write {
            save(BookingForm(Booking(type = BookingType.LESSON, clientId = 2, date = today + 2), everyWeeks = 1, times = 3))
            load().booking(1)!!.let { save(BookingForm(it.copy(notes = "Bring a lamp"))) }
            load().booking(4)!!.let { save(BookingForm(it.copy(status = BookingStatus.CANCELLED))) }
        }
        assertTrue(app.load().untoldChanges.isEmpty())
    }

    @Test fun inTheDark() {
        val moved = data.copy(untoldChanges = listOf(UntoldChange(1, today + 1, 840, "Rose Hall")), bookings = data.bookings.map { if (it.id == 1L) it.copy(date = today + 5) else it })
        compose.openHarpy(Routes.FOLLOW_UPS, moved, dark = true)
        compose.onNodeWithText("Let Priya Nair know").assertIsDisplayed()
        compose.onNodeWithText("Check the details with Priya Nair").assertExists()
        compose.screenshot("tell-dark")
    }

    @Test fun largestText() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h1400dp-xhdpi")
        compose.openHarpy(Routes.booking(2), data.copy(untoldChanges = listOf(UntoldChange(2, today + 1, 840))))
        compose.screenshot("tell-large")
    }
}
