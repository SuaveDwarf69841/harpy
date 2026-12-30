package app.harpy.feature.followups

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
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

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
class FollowUpsScreenTest {
    @get:Rule val compose = createComposeRule()
    private val now = LocalDate.now()
    private val today = now.toEpochDay()
    private val data = SampleData.create().let { base ->
        base.copy(
            bookings = base.bookings + listOf(
                Booking(30, "", BookingType.WEDDING, BookingStatus.ENQUIRY, 1, today + 90, venue = "Rose Hall", addedOn = today - 8),
                Booking(31, "", BookingType.WEDDING, BookingStatus.COMPLETED, 2, now.minusYears(1).toEpochDay() + 3, venue = "Lakeside Chapel"),
            ),
        )
    }

    private fun look(name: String, dark: Boolean = false) {
        compose.openHarpy(Routes.FOLLOW_UPS, data, dark)
        compose.screenshot(name)
        compose.onNodeWithText("Choose what Harpy suggests").performScrollTo()
        compose.screenshot("$name-2")
        compose.onNodeWithText("Choose what Harpy suggests").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name-choices.png")
    }

    @Test fun list() = look("follow-ups")
    @Test fun dark() = look("follow-ups-dark", dark = true)
    @Test fun largest() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h640dp-xhdpi")
        look("follow-ups-large")
    }

    @Test fun nobody() {
        compose.openHarpy(Routes.FOLLOW_UPS, HarpyData())
        compose.onNodeWithText("No one to write to").assertIsDisplayed()
    }

    private fun sent(): Intent = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity

    @Test fun messagesOpenReadyToSend() {
        compose.openHarpy(Routes.FOLLOW_UPS, data)
        compose.onAllNodesWithText("Email").onFirst().performScrollTo().performClick()
        val email = sent().data.toString()
        assertTrue(email, email.startsWith("mailto:priya@example.com?subject=Harp%20music%20for%20") && email.contains("&body=Hi%20Priya%20Nair%2C%0A%0A"))
        assertTrue("the harpist's own signature ends an email", "regards" !in email)
        compose.onAllNodesWithText("Text").onFirst().performScrollTo().performClick()
        val text = sent()
        assertEquals("smsto:0400%20000%20001", text.data.toString())
        assertTrue(text.getStringExtra("sms_body")!!.contains("Would you still like to go ahead?"))
        assertTrue("a text says who it is from", text.getStringExtra("sms_body")!!.endsWith("\n\nKind regards,\nWillow Harp"))
    }

    @Test fun answersAndChoicesAreSaved() {
        val app = LiveApp(compose, Routes.FOLLOW_UPS, data)
        compose.onNodeWithText("Done for this year").performScrollTo().performClick()
        assertEquals(listOf(FollowUp(FollowUpKind.ANNIVERSARY, 31, today + 4)), app.until { it.followUps.isNotEmpty() }.followUps)
        compose.onNodeWithText("Choose what Harpy suggests").performScrollTo().performClick()
        compose.onNodeWithText("Quiet enquiries and quotes").performClick()
        compose.onNodeWithText("Review link").performScrollTo().performTextInput("https://example.com/review")
        compose.onNodeWithText("Save").performClick()
        val settings = app.until { !it.settings.followQuiet }.settings
        assertEquals(listOf(true, true, "https://example.com/review"), settings.let { listOf(it.followThanks, it.followAnniversaries, it.reviewLink) })
    }
}
