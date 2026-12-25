package app.harpy.feature.welcome

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class WelcomeTest {
    @get:Rule val compose = createComposeRule()
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test fun onlyGreetsSomeoneNew() {
        assertTrue(Welcome.isNeeded(context, HarpyData()))
        assertFalse(Welcome.isNeeded(context, SampleData.create()))
        assertFalse(Welcome.isNeeded(context, SampleData.create().copy(settings = Settings())))
        assertFalse(Welcome.isNeeded(context, HarpyData(settings = Settings(businessName = "Willow Harp"))))
        Welcome.done(context)
        assertFalse(Welcome.isNeeded(context, HarpyData()))
    }

    @Test fun threeStepsFillInSettings() {
        val app = LiveApp(compose, Routes.WELCOME, HarpyData())
        app.untilShown("Welcome to Harpy")
        compose.screenshot("welcome-1")
        compose.onNodeWithText("Set up in three steps").performScrollTo().performClick()
        compose.onNodeWithText("Business or trading name").performTextInput("Willow Harp")
        compose.onNodeWithText("ABN").performTextInput("51 824 753 556")
        compose.screenshot("welcome-2")
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Registered for GST").performClick()
        compose.screenshot("welcome-3")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Willow Harp").assertIsDisplayed()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.screenshot("welcome-4")
        compose.onNodeWithText("Finish").performClick()
        val saved = app.until { it.settings.businessName == "Willow Harp" }.settings
        assertEquals("51 824 753 556", saved.abn)
        assertTrue(saved.gstRegistered)
        app.untilShown("No bookings coming up")
        assertFalse(Welcome.isNeeded(context, HarpyData()))
    }

    @Test fun skippingKeepsWhatWasTyped() {
        val app = LiveApp(compose, Routes.WELCOME, HarpyData())
        app.untilShown("Welcome to Harpy")
        compose.onNodeWithText("Set up in three steps").performScrollTo().performClick()
        compose.onNodeWithText("Phone").performTextInput("0400 000 000")
        compose.onNodeWithText("Finish later").performClick()
        app.until { it.settings.phone == "0400 000 000" }
    }

    @Config(qualifiers = "w411dp-h660dp-xhdpi")
    @Test fun everyWayInShowsOnAShortPhone() {
        compose.openHarpy(Routes.WELCOME, HarpyData())
        compose.screenshot("welcome-short")
        for (way in listOf("Set up in three steps", "Restore from a backup", "Connect to your Harpy website", "Skip for now")) compose.onNodeWithText(way).assertIsDisplayed()
    }

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun fitsWithLargeText() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.WELCOME, HarpyData(), dark = true)
        compose.screenshot("large-welcome")
        compose.onNodeWithText("Skip for now").performScrollTo().performClick()
        compose.onNodeWithText("No bookings coming up").assertIsDisplayed()
    }
}
