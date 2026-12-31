package app.harpy.feature.sync

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import app.harpy.HarpyViewModel
import app.harpy.MainActivity
import app.harpy.SampleData
import app.harpy.TestHarpyApp
import app.harpy.data.Client
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.domain.FinancialYear
import app.harpy.feature.welcome.Welcome
import app.harpy.insert
import app.harpy.ui.HarpyRoot
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Connecting, answering and stopping on the real screen, with a website that exists only in memory. */
@RunWith(RobolectricTestRunner::class)
class SyncScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app: TestHarpyApp = ApplicationProvider.getApplicationContext()
    private val website = app.website.setUp()
    private val state get() = app.sync.state.value

    init { WorkManagerTestInitHelper.initializeTestWorkManager(app) }

    private fun fill() = runBlocking { app.db.insert(SampleData.create()) }
    private fun scheduled() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(SyncSchedule.HOURLY).get().count { !it.state.isFinished }

    private fun open(route: String, dark: Boolean = false) {
        val viewModel = HarpyViewModel(app)
        compose.setContent {
            val data by viewModel.data.collectAsState()
            HarpyTheme(dark) { data?.let { HarpyRoot(it, viewModel, route) } }
        }
        wait { viewModel.data.value != null && state.ready }
    }

    private fun wait(check: () -> Boolean) {
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); check() }
        compose.waitForIdle()
    }
    private fun waitFor(text: String) = wait { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun press(text: String) { compose.onNodeWithText(text).performScrollTo().performClick(); compose.waitForIdle() }
    private fun confirm(text: String) { compose.onNode(hasText(text) and hasClickAction()).performClick(); compose.waitForIdle() }
    private fun type(label: String, text: String) = compose.onNode(hasSetTextAction() and hasText(label)).performTextInput(text)

    @Test fun typingTheAddressAndCode() {
        fill()
        open(Routes.SETTINGS)
        compose.onNodeWithText("Use Harpy on your computer too").performScrollTo().performClick()
        waitFor("Sync code")
        compose.screenshot("sync-connect")
        press("Connect")
        compose.onNodeWithText("That isn't a whole sync code. Check it and try again.").assertExists()
        assertTrue("Nothing is asked before both are filled in", website.asked.isEmpty())
        type("Website", website.host)
        type("Sync code", "aaaa-aaaa-aaaa-aaaa-aaaa-aaaa")
        press("Connect")
        waitFor("That sync code isn't right for this website.")
        assertFalse(state.on)
        assertEquals(0, scheduled())
    }

    @Test fun theButtonOnTheWebsiteAsksFirst() {
        fill()
        open(Routes.joinSync(website.host, website.code))
        waitFor("Connect this phone to your website?")
        compose.onNodeWithText(website.host.inPieces()).assertIsDisplayed()
        assertTrue(website.asked.isEmpty())
        compose.screenshot("sync-link")
        press("Connect")
        waitFor("Last synced")
        assertEquals(SampleData.create().clients.size, website.records().values.count { it.t == "clients" })
        assertEquals(1, scheduled())
        press("Show the sync code")
        compose.onNodeWithText(showCode(website.code).inPieces()).assertExists()
        compose.screenshot("sync-on")

        press("Stop on this phone")
        confirm("Stop syncing")
        waitFor("Set up sync")
        assertEquals(0, scheduled())
        assertEquals(1, website.businesses.size)
    }

    /** The website already has everything, and this phone is new. */
    @Test fun aNewPhoneConnectsFromTheWelcome() {
        fill()
        runBlocking {
            app.db.settings().update(SampleData.create().settings)
            app.sync.state.first { it.ready }
            app.sync.connect(website.host, website.code)
            app.sync.now().join()
            app.sync.disconnect(everywhere = false)
            withContext(Dispatchers.IO) { SyncStore(app).use { it.clear() }; app.db.clearAllTables() }
            app.db.settings().insertIfMissing(Settings())
        }
        open(Routes.WELCOME)
        press("Set up in three steps")
        type("Phone", "0400 111 222")
        compose.onNodeWithContentDescription("Back").performClick()
        press("Connect to your Harpy website")
        compose.onNodeWithContentDescription("Back").performClick()
        press("Connect to your Harpy website")
        type("Website", website.host)
        type("Sync code", website.code)
        press("Connect")
        waitFor("Last synced")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Leave tomorrow at 1:30 pm")
        compose.onNodeWithText("Welcome to Harpy").assertDoesNotExist()
        val here = runBlocking { app.db.load() }
        assertEquals(SampleData.create().settings.copy(calendarKey = ""), here.settings.copy(calendarKey = ""))
        assertEquals(SampleData.create().clients.map { it.name }.sorted(), here.clients.map { it.name }.sorted())
        assertFalse(Welcome.isNeeded(app, HarpyData()))
    }

    @Test fun choosingWhichRecordsToKeep() {
        fill()
        runBlocking {
            app.sync.state.first { it.ready }
            app.sync.connect(website.host, website.code)
            app.sync.now().join()
            app.db.clients().save(Client(name = "Only here"))
            app.sync.afterRestore()
        }
        open(Routes.HOME)
        waitFor("Choose which records to keep")
        compose.screenshot("sync-attention")
        press("Choose which records to keep")
        waitFor("You restored a backup")
        compose.screenshot("sync-question")
        press("Use this phone's records")
        compose.onNodeWithText("Whatever is only on the website is deleted, there and on your other devices.").assertExists()
        confirm("Use this phone's")
        wait { state.question == null && !state.busy }
        waitFor("Last synced")
        assertTrue(website.records().values.any { it["name"] == "Only here" })
    }

    @Test fun aRestoreLeadsStraightToTheQuestion() {
        fill()
        runBlocking {
            app.sync.state.first { it.ready }
            app.sync.connect(website.host, website.code)
            // Leaves the phone something to go back to.
            app.sync.answer(Keep.WEBSITE).join()
            app.backups.undoRestore()
        }
        open(Routes.RESTORE)
        waitFor("Your records are back")
        compose.screenshot("restore-done-syncing")
        press("Choose which records to keep")
        waitFor("You restored a backup")
    }

    @Test fun whatHomeAndSettingsSay() {
        val now = System.currentTimeMillis()
        val on = SyncState(ready = true, host = "harpy.example.com", syncedAt = now)
        assertNull(SyncState(ready = true).attention(now))
        assertNull(on.attention(now))
        assertNull("A day without a signal is nothing to worry about", on.copy(trouble = SyncTrouble.OFFLINE).attention(now + 86_400_000))
        assertEquals("Not synced for 4 days", on.copy(trouble = SyncTrouble.OFFLINE).attention(now + 4 * 86_400_000L)!!.title)
        assertEquals("Syncing isn't working", on.copy(trouble = SyncTrouble.SPACE).attention(now)!!.title)
        assertEquals("A locked year has changed", on.copy(lockedYear = FinancialYear.of(LocalDate.now().toEpochDay())).attention(now)!!.title)
        assertEquals("Stopped", on.copy(trouble = SyncTrouble.GONE).summary())
        assertEquals("Waiting for your answer", on.copy(question = SyncQuestion.BOTH).summary())
        assertTrue(on.summary().startsWith("Last synced today at"))
    }

    /** The link has to be one that Android gives to Harpy, and to open the question rather than connect. */
    @Test fun theLinkOpensHarpy() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("harpy://join/${website.host}/${website.code}")).addCategory(Intent.CATEGORY_BROWSABLE)
        val found = app.packageManager.queryIntentActivities(link, 0)
        assertEquals(listOf(MainActivity::class.java.name), found.map { it.activityInfo.name })
        fill()
        Robolectric.buildActivity(MainActivity::class.java, link.setClass(app, MainActivity::class.java)).use { controller ->
            controller.setup()
            waitFor("Connect this phone to your website?")
            assertTrue(website.asked.isEmpty())
        }
    }
}
