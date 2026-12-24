package app.harpy.feature.reminders

import android.app.NotificationManager
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.MainActivity
import app.harpy.SampleData
import app.harpy.insert
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class NotificationTapTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app: HarpyApp = ApplicationProvider.getApplicationContext()

    @Test fun packingButtonOpensThePackingList() {
        runBlocking { app.db.insert(SampleData.create()) }
        val tap = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, Routes.packing(1))
        ActivityScenario.launch<MainActivity>(tap).use {
            compose.waitUntil(10_000) { compose.onAllNodesWithText("2 of 4 packed").fetchSemanticsNodes().isNotEmpty() }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class ReminderPermissionTest {
    @get:Rule val compose = createComposeRule()
    private val app: HarpyApp = ApplicationProvider.getApplicationContext()

    @Test fun homeAsksForPermissionOnlyWhileNotificationsAreBlocked() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        compose.openHarpy()
        compose.onNodeWithText("Allow notifications").performScrollTo().assertIsDisplayed()
        compose.screenshot("home-permission")
    }

    @Test fun homeDoesNotAskWhenAllowed() {
        compose.openHarpy()
        compose.onNodeWithText("Allow notifications").assertDoesNotExist()
    }

    @Test fun settingsAsksInDark() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        compose.openHarpy(Routes.SETTINGS, dark = true)
        compose.onNodeWithText("Allow notifications").performScrollTo().assertIsDisplayed()
        compose.screenshot("settings-permission-dark")
    }
}
