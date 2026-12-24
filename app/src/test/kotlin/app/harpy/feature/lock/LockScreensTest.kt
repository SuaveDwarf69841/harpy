package app.harpy.feature.lock

import android.app.Activity
import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.activity.ComponentActivity
import app.harpy.HarpyApp
import app.harpy.MainActivity
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
class LockScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = compose.activity.application as HarpyApp
    private val lock get() = app.lock

    private fun until(check: () -> Boolean) = compose.waitUntil(10_000) { compose.waitForIdle(); check() }
    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun type(pin: String) = pin.forEach { compose.onNodeWithText("$it").performScrollTo().performClick() }

    @Test fun aPinIsSetChangedAndTakenOff() {
        compose.openHarpy(Routes.APP_LOCK)
        compose.screenshot("app-lock-off")
        compose.onNodeWithText("Set a PIN").performClick()
        compose.onNodeWithText("New PIN").performTextInput("1234")
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/app-lock-new.png")
        compose.onNodeWithText("That one is easy to guess").assertIsDisplayed()
        compose.onNodeWithText("The same PIN again").performTextInput("1235")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("These don't match").assertIsDisplayed()
        assertNull(lock.settings.value)
        compose.onNodeWithText("Cancel").performClick()

        compose.onNodeWithText("Set a PIN").performClick()
        compose.onNodeWithText("New PIN").performTextInput("4821")
        compose.onNodeWithText("The same PIN again").performTextInput("4821")
        compose.onNodeWithText("Save").performClick()
        until { shown("Change the PIN") }
        assertFalse(lock.locked.value)
        compose.screenshot("app-lock-on")

        compose.onNodeWithText("Turn the lock off").performClick()
        compose.onNodeWithText("Your PIN now").performTextInput("0000")
        compose.onNodeWithText("Turn off").performClick()
        until { shown("That's not your PIN") }
        assertTrue(lock.settings.value != null)
        compose.onNodeWithText("Your PIN now").performTextInput("4821")
        compose.onNodeWithText("Turn off").performClick()
        until { lock.settings.value == null }
        until { shown("Set a PIN") }
    }

    @Test fun nothingShowsUntilThePinIsRight() {
        runBlocking { lock.setPin("4821") }
        lock.setAfterMinutes(0)
        lock.left(); lock.returned()
        compose.setContent { HarpyTheme { Locked { Text("Bookings") } } }
        compose.waitForIdle()
        assertFalse(shown("Bookings"))
        compose.onNodeWithText("Harpy is locked").assertIsDisplayed()
        compose.screenshot("locked")
        type("482")
        compose.onNodeWithContentDescription("Delete the last digit").performClick()
        compose.onNodeWithContentDescription("2 of 4 digits").assertIsDisplayed()
        type("99")
        until { shown("That's not it. Try again.") }
        type("4821")
        until { shown("Bookings") }
        assertFalse(shown("Harpy is locked"))
    }

    @Test fun itCoversWhateverWasOpen() {
        runBlocking { lock.setPin("4821") }
        lock.setAfterMinutes(0)
        compose.setContent { HarpyTheme { Locked { Text("Bookings"); AlertDialog({}, { Text("OK") }, title = { Text("Delete this wedding?") }) } } }
        compose.onNodeWithText("Delete this wedding?").assertIsDisplayed()
        lock.left(); lock.returned()
        until { shown("Harpy is locked") }
        captureScreenRoboImage("build/screenshots/locked-over-dialog.png")
        type("4821")
        until { !shown("Harpy is locked") }
        compose.onNodeWithText("Delete this wedding?").assertIsDisplayed()
    }

    @Test fun leavingTheAppLocksItButTurningThePhoneDoesNot() {
        runBlocking { lock.setPin("4821") }
        lock.setAfterMinutes(0)
        Robolectric.buildActivity(MainActivity::class.java).setup().use { main ->
            assertFalse(lock.locked.value)
            main.recreate()
            assertFalse("turned on its side", lock.locked.value)
            main.pause().stop()
            assertFalse(lock.locked.value)
            main.start().resume()
            assertTrue(lock.locked.value)
        }
    }

    @Test fun tooManyTriesAndLargeText() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h640dp-xhdpi")
        runBlocking { lock.setPin("4821") }
        lock.setAfterMinutes(0)
        lock.left(); lock.returned()
        compose.setContent { HarpyTheme { Locked { Text("Bookings") } } }
        repeat(4) { runBlocking { lock.enter("0000") } }
        type("0000")
        until { compose.onAllNodesWithText("Too many tries. Wait", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.screenshot("locked-large")
        compose.onNodeWithText("Forgot your PIN?").performScrollTo()
        compose.screenshot("locked-large-2")
    }

    @Test fun aForgottenPinCanBeTakenOffInSettingsToo() {
        runBlocking { lock.setPin("4821") }
        compose.openHarpy(Routes.APP_LOCK)
        compose.onNodeWithText("Change the PIN").performScrollTo().performClick()
        compose.onNodeWithText("Forgot your PIN?").performClick()
        compose.onNodeWithText("This phone has no screen lock", substring = true).assertIsDisplayed()
        captureScreenRoboImage("build/screenshots/app-lock-forgot.png")
        val guard = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java))
        guard.setIsDeviceSecure(true)
        guard.setIsKeyguardSecure(true)
        compose.onNodeWithText("Forgot your PIN?").performClick()
        compose.runOnUiThread { shadowOf(compose.activity).receiveResult(shadowOf(compose.activity).nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent()) }
        until { shown("Set a PIN") }
        assertNull(lock.settings.value)
    }

    @Test fun aForgottenPinNeedsThePhonesOwnLock() {
        runBlocking { lock.setPin("4821") }
        lock.setAfterMinutes(0)
        lock.left(); lock.returned()
        var told = false
        compose.setContent { HarpyTheme { Locked({ told = true }) { Text("Bookings") } } }
        compose.onNodeWithText("Forgot your PIN?").performScrollTo().performClick()
        compose.onNodeWithText("This phone has no screen lock", substring = true).performScrollTo().assertIsDisplayed()
        val guard = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java))
        guard.setIsDeviceSecure(true)
        guard.setIsKeyguardSecure(true)
        compose.onNodeWithText("Forgot your PIN?").performScrollTo().performClick()
        val asked = shadowOf(compose.activity).nextStartedActivityForResult.intent
        compose.runOnUiThread { shadowOf(compose.activity).receiveResult(asked, Activity.RESULT_CANCELED, Intent()) }
        compose.waitForIdle()
        assertTrue(lock.locked.value)
        compose.onNodeWithText("Forgot your PIN?").performScrollTo().performClick()
        compose.runOnUiThread { shadowOf(compose.activity).receiveResult(shadowOf(compose.activity).nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent()) }
        until { shown("Bookings") }
        assertNull(lock.settings.value)
        assertEquals(false, lock.locked.value)
        assertTrue(told)
    }
}
