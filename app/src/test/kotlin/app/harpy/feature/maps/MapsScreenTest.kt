package app.harpy.feature.maps

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.TestHarpyApp
import app.harpy.data.HarpyData
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.problems
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h1700dp-xhdpi")
class MapsScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<TestHarpyApp>()
    private val google = app.google
    private val sample = SampleData.create()
    private val home = "1 Example Street, Fremantle WA 6160"

    private fun connected(data: HarpyData = sample) = data.copy(settings = data.settings.copy(mapsKey = google.key))
    /** Harpy stores blank settings when it starts, and those win over the sample's. */
    private fun open(route: String, data: HarpyData, dark: Boolean = false): LiveApp {
        val settings = data.settings.copy(nextQuoteNumber = 1, nextInvoiceNumber = 1)
        runBlocking { app.db.settings().insertIfMissing(settings); app.db.settings().update(settings) }
        return LiveApp(compose, route, data, dark)
    }
    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))
    private fun press(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun opened(): String = generateSequence { shadowOf(app).nextStartedActivity }.last { it.action == Intent.ACTION_VIEW }.data.toString()

    @Test fun aKeyIsTriedBeforeItIsKept() {
        val live = open(Routes.MAPS, sample)
        compose.onNodeWithContentDescription("Show key").assertExists()
        press("Open Google's page")
        assertEquals("https://developers.google.com/maps/demo-key", opened())
        press("Connect Google Maps")
        compose.onNodeWithText("Paste the key here.").assertIsDisplayed()
        assertEquals("there was nothing to try", 0, google.asked.size)
        compose.screenshot("maps-connect")

        field("Google Maps key").performTextReplacement("not-a-key")
        press("Connect Google Maps")
        live.untilShown(MapsProblem.WRONG_KEY.text)
        compose.screenshot("maps-wrong-key")
        assertEquals("", live.load().settings.mapsKey)

        google.instead["computeRoutes"] = FakeGoogle.refusal(403, "SERVICE_DISABLED", "Routes API has not been used in this project before or it is disabled.")
        field("Google Maps key").performTextReplacement(" ${google.key}\n")
        press("Connect Google Maps")
        live.untilShown("Routes API isn't switched on yet.")
        press("Switch it on")
        assertEquals("https://console.cloud.google.com/apis/library/routes.googleapis.com", opened())
        assertEquals("", live.load().settings.mapsKey)

        google.instead.clear()
        press("Connect Google Maps")
        live.untilShown("Connected and working")
        assertEquals("a line break that came with it is dropped", google.key, live.load().settings.mapsKey)
        compose.onNodeWithText(home).assertIsDisplayed()
        assertEquals(emptyList<String>(), compose.problems())
        compose.screenshot("maps-connected")
    }

    @Test fun whatStoppedWorkingIsSaidWithWhereToFixIt() {
        google.instead["googleapis"] = FakeGoogle.refusal(403, "BILLING_DISABLED", "This API method requires billing to be enabled.")
        val live = open(Routes.MAPS, connected())
        live.untilShown(MapsProblem.NO_BILLING.text)
        compose.screenshot("maps-no-billing")
        google.instead.clear()
        press("Check again")
        live.untilShown("Connected and working")

        press("Open your limits")
        assertEquals("https://console.cloud.google.com/project/_/google/maps-apis/quotas", opened())
        press("Open your keys")
        assertEquals("https://console.cloud.google.com/project/_/google/maps-apis/credentials", opened())
    }

    @Test fun whereTheySetOffFrom() {
        val live = open(Routes.MAPS, connected())
        press("Where you set off from")
        compose.onNode(isDialog()).captureRoboImage("build/screenshots/maps-start.png")
        field("Start address").assertTextContains(home)
        field("Start address").performTextReplacement("The Studio,\n9 Example Lane")
        compose.onNodeWithText("Save").performClick()
        live.untilShown("The Studio, 9 Example Lane")
        assertEquals("the one on invoices stays", home to "The Studio, 9 Example Lane", live.load().settings.let { it.address to it.startAddress })
    }

    @Test fun anotherKeyOrNone() {
        val live = open(Routes.MAPS, connected())
        press("Use another key")
        press("Keep the key I have")
        press("Use another key")
        field("Google Maps key").performTextReplacement("not-a-key")
        press("Connect Google Maps")
        live.untilShown(MapsProblem.WRONG_KEY.text)
        assertEquals("the old one stays until there is a good one", google.key, live.load().settings.mapsKey)
        press("Keep the key I have")

        press("Disconnect Google Maps")
        compose.onNode(isDialog()).captureRoboImage("build/screenshots/maps-disconnect.png")
        compose.onNodeWithText("Disconnect").performClick()
        live.until { it.settings.mapsKey.isEmpty() }
        live.untilShown("Connect Google Maps")
    }

    /** The row leads to another screen, and saving afterwards must not put the old settings back. */
    @Test fun aKeyThatIsAddedWhileSettingsIsOpenIsKept() {
        val live = open(Routes.SETTINGS, sample)
        field("Business or trading name").performScrollTo().performTextReplacement("Willow and Harp")
        press("Google Maps")
        live.untilShown("Open Google's page")
        field("Google Maps key").performTextReplacement(google.key)
        press("Connect Google Maps")
        live.untilShown("Connected and working")
        compose.onNodeWithContentDescription("Back").performClick()
        live.untilShown("Connected, setting off from $home")
        compose.screenshot("maps-settings-row")
        compose.onNodeWithText("Save").performClick()
        val saved = live.until { it.settings.businessName == "Willow and Harp" }.settings
        assertEquals(google.key, saved.mapsKey)
    }

    @Test @Config(qualifiers = "w320dp-h5000dp-xhdpi") fun onASmallPhoneWithTheLargestText() {
        RuntimeEnvironment.setFontScale(2f)
        val live = open(Routes.MAPS, connected(), dark = true)
        live.untilShown("Connected and working")
        assertEquals(emptyList<String>(), compose.problems())
        press("Use another key")
        assertEquals(emptyList<String>(), compose.problems())
        assertTrue(compose.onAllNodesWithText("Connect Google Maps").fetchSemanticsNodes().isNotEmpty())
    }
}
