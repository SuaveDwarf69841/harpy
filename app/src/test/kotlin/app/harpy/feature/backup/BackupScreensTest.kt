package app.harpy.feature.backup

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowCompat
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.HarpyViewModel
import app.harpy.SampleData
import app.harpy.data.Client
import app.harpy.data.Settings
import app.harpy.feature.welcome.Welcome
import app.harpy.insert
import app.harpy.ui.HarpyRoot
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The real screens on the real database. The test plays the part of Android's file picker. */
@RunWith(RobolectricTestRunner::class)
class BackupScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()
    private val app: HarpyApp = ApplicationProvider.getApplicationContext()
    private val drive by lazy { OtherApp.start(folder.root) }
    private val uri by lazy { drive.uri("Harpy backup.harpybackup") }

    private fun fill() = runBlocking {
        app.db.insert(SampleData.create())
        app.db.settings().insertIfMissing(Settings())
        app.db.settings().update(SampleData.create().settings)
        File(app.filesDir, "receipts").mkdirs()
        File(app.filesDir, "receipts/a.jpg").writeText("receipt")
    }

    private fun backUp(uri: Uri = this.uri, password: String = "") = runBlocking { app.backups.keepIn(uri, password).join() }

    private fun open(route: String?, dark: Boolean = false) {
        val viewModel = HarpyViewModel(app)
        compose.setContent {
            val data by viewModel.data.collectAsState()
            HarpyTheme(dark) { data?.let { HarpyRoot(it, viewModel, route) } }
        }
        wait { viewModel.data.value != null }
    }

    private fun wait(check: () -> Boolean) {
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); check() }
        compose.waitForIdle()
    }
    private fun waitFor(text: String) = wait { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun press(text: String) { compose.onNodeWithText(text).performScrollTo().performClick(); compose.waitForIdle() }

    /** Answers the picker that the last press opened. */
    private fun pick(uri: Uri): Intent {
        val asked = shadowOf(compose.activity).nextStartedActivityForResult.intent
        compose.runOnUiThread { shadowOf(compose.activity).receiveResult(asked, Activity.RESULT_OK, Intent().setData(uri)) }
        return asked
    }

    @Test fun settingUpWithAPassword() {
        fill()
        open(Routes.BACKUP)
        compose.screenshot("backup-new")
        compose.onNode(hasText("Password (optional)")).performTextInput("harp")
        press("Choose where to keep it")
        compose.onNodeWithText("Use at least 8 characters").assertExists()
        assertNull("nothing opens until it's fixed", shadowOf(compose.activity).nextStartedActivityForResult)
        compose.onNode(hasText("Password (optional)")).performTextInput("silver ")
        press("Choose where to keep it")
        val asked = pick(uri)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, asked.action)
        assertEquals("Harpy backup.harpybackup", asked.getStringExtra(Intent.EXTRA_TITLE))
        waitFor("Last backed up today")
        compose.onNodeWithText("Protected by your password", substring = true).assertIsDisplayed()
        compose.screenshot("backup-done")
        assertNotNull(app.backups.state.value.key)
    }

    @Test fun darkAndWithoutAPassword() {
        fill()
        backUp()
        open(Routes.BACKUP, dark = true)
        compose.screenshot("backup-dark")
        press("Password")
        compose.onNodeWithText("Cancel").performScrollTo()
        compose.screenshot("backup-password-dark")
    }

    @Test fun asksBeforeWritingOverAFile() {
        fill()
        drive.file("old").writeText("an older backup")
        open(Routes.BACKUP)
        press("Choose where to keep it")
        pick(drive.uri("old"))
        waitFor("Replace that file?")
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals("an older backup", drive.file("old").readText())
        assertNull(app.backups.state.value.place)
    }

    @Test fun warnsAboutABackupOnThePhoneItself() {
        fill()
        val phone = OtherApp.start(folder.newFolder(), "com.android.externalstorage.documents")
        backUp(Uri.parse("content://com.android.externalstorage.documents/document/${Uri.encode("primary:Harpy backup")}").also { phone.file("primary:Harpy backup").createNewFile() })
        open(Routes.BACKUP)
        compose.onNodeWithText("This backup won't survive losing the phone").assertExists()
        compose.screenshot("backup-on-phone")
    }

    @Test fun showsWhatWentWrongAndTriesAgain() {
        fill()
        backUp()
        drive.offline = true
        open(Routes.BACKUP)
        press("Back up now")
        waitFor("couldn't open your backup file")
        compose.screenshot("backup-problem")
        drive.offline = false
        press("Back up now")
        wait { app.backups.state.value.problem == null && !app.backups.saving.value }
        compose.onNodeWithText("Back up now").assertIsEnabled()
        compose.onNodeWithText("couldn't open", substring = true).assertDoesNotExist()
    }

    @Test fun restoringOverNewerRecords() {
        fill()
        backUp(password = "silver harp")
        runBlocking { app.backups.setPassword("").join() }
        val old = drive.file("old").also { runBlocking { app.backups.keepIn(uri, "silver harp").join() }; drive.file("Harpy backup.harpybackup").copyTo(it) }
        runBlocking { app.backups.setPassword("").join(); app.db.clients().save(Client(name = "Added later")) }
        File(app.filesDir, "receipts/later.jpg").writeText("later")

        open(Routes.BACKUP)
        press("Restore from a backup")
        compose.screenshot("restore-choose")
        press("Choose backup file")
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, pick(drive.uri(old.name)).action)
        waitFor("This backup has a password")
        compose.onNode(hasText("Password")).performTextInput("silver harps")
        press("Open backup")
        waitFor("That password doesn't open this backup")
        compose.screenshot("restore-password")
        compose.onNodeWithText("silver harps").assertExists("What was typed must still be there to correct")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        press("Restore from a backup")
        press("Choose backup file")
        pick(drive.uri(old.name))
        waitFor("This backup has a password")
        compose.onNode(hasText("Password")).performTextInput("silver harp")
        press("Open backup")
        waitFor("This phone has things the backup doesn't")
        compose.screenshot("restore-compare")
        press("Replace what's on this phone")
        compose.onNodeWithText("Replace what's on this phone?").assertIsDisplayed()
        compose.screenshot("restore-confirm")
        compose.onNodeWithText("Replace").performClick()
        waitFor("Your records are back")
        compose.screenshot("restore-done")
        assertTrue(runBlocking { app.db.load() }.clients.none { it.name == "Added later" })
        press("Go to Home")
        compose.onNodeWithText("Go to Home").assertDoesNotExist()
        compose.screenshot("restore-home")
        compose.onNodeWithText("Leave 1:30 pm").assertExists()
    }

    @Test fun undo() {
        fill()
        backUp()
        runBlocking {
            app.db.clients().save(Client(name = "Added later"))
            app.backups.openBackup(uri)
            app.backups.restore.first { it is RestoreStep.Compare }
            app.backups.restoreOpened()
            app.backups.restore.first { it is RestoreStep.Done }
            app.backups.leaveRestore()
        }
        open(Routes.BACKUP, dark = true)
        press("Undo the last restore")
        compose.screenshot("restore-undo-dark")
        compose.onNodeWithText("Put them back").performClick()
        waitFor("Your records are back")
        assertTrue(runBlocking { app.db.load() }.clients.any { it.name == "Added later" })
    }

    @Test fun aNewPhoneCanCarryOnWithTheSameFile() {
        fill()
        // Made by the old phone, so this one knows nothing about it.
        runBlocking { Backups(app).keepIn(uri, "silver harp").join() }
        open(Routes.RESTORE, dark = true)
        press("Choose backup file")
        pick(uri)
        waitFor("This backup has a password")
        compose.onNode(hasText("Password")).performTextInput("silver harp")
        press("Open backup")
        waitFor("Everything on this phone is also in the backup.")
        compose.screenshot("restore-compare-dark")
        press("Restore this backup")
        waitFor("Your records are back")
        compose.screenshot("restore-done-dark")
        press("Keep this backup up to date")
        waitFor("Last backed up today")
        compose.onNodeWithText("Protected by your password", substring = true).assertIsDisplayed()
        assertEquals(uri.toString(), app.backups.state.value.place!!.uri)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Leave 1:30 pm").assertExists()
    }

    @Test fun theWelcomeLeadsStraightToRestoring() {
        fill()
        // Made by the old phone. This one has never been used.
        runBlocking {
            Backups(app).keepIn(uri, "").join()
            withContext(Dispatchers.IO) { app.db.clearAllTables() }
            app.db.settings().insertIfMissing(Settings())
        }
        File(app.filesDir, "receipts").deleteRecursively()
        open(Routes.WELCOME)
        waitFor("Welcome to Harpy")
        press("Restore from a backup")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Welcome to Harpy")
        press("Restore from a backup")
        press("Choose backup file")
        pick(uri)
        waitFor("There are no records on this phone yet")
        press("Restore this backup")
        waitFor("Your records are back")
        press("Not now")
        waitFor("Leave 1:30 pm")
        compose.onNodeWithText("Welcome to Harpy").assertDoesNotExist()
        assertFalse(Welcome.isNeeded(app, runBlocking { app.db.load() }))
    }

    @Test fun refusesOtherFiles() {
        drive.file("photo.jpg").writeText("not a backup")
        open(Routes.RESTORE)
        press("Choose backup file")
        pick(drive.uri("photo.jpg"))
        waitFor("That file isn't a Harpy backup.")
        compose.screenshot("restore-refused")
    }

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun largeTextOnASmallPhone() {
        RuntimeEnvironment.setFontScale(2f)
        fill()
        backUp()
        runBlocking { app.db.clients().save(Client(name = "Added later")) }
        open(Routes.RESTORE)
        press("Choose backup file")
        pick(uri)
        waitFor("This phone has things the backup doesn't")
        compose.onNodeWithText("Quotes and invoices").performScrollTo()
        compose.screenshot("restore-large-text")
    }

    @Test fun aNewPhoneCanStartFromABackup() {
        fill()
        backUp()
        runBlocking(Dispatchers.IO) { app.db.clearAllTables() }
        File(app.filesDir, "receipts").deleteRecursively()
        val bars = compose.activity.window.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars.isAppearanceLightStatusBars = true
        open(Routes.WELCOME)
        waitFor("Welcome to Harpy")
        assertFalse("the clock is pale on green", bars.isAppearanceLightStatusBars)
        press("Restore from a backup")
        assertTrue("and dark again on a light screen", bars.isAppearanceLightStatusBars)
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Welcome to Harpy")
        assertFalse(bars.isAppearanceLightStatusBars)
        press("Restore from a backup")
        press("Choose backup file")
        pick(uri)
        waitFor("There are no records on this phone yet")
        press("Restore this backup")
        waitFor("Your records are back")
        press("Go to Home")
        compose.onNodeWithText("Needs attention").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Welcome to Harpy").assertDoesNotExist()
    }

    @Test fun homeAsksForABackup() {
        fill()
        open(null)
        compose.onNodeWithText("Back up your records").performScrollTo()
        compose.screenshot("backup-home")
        press("Back up your records")
        compose.onNodeWithText("Choose where to keep it").assertExists()
    }
}

class BackupStateTest {
    private val day = 86_400_000L
    private val now = 1_000 * day
    private val place = BackupPlace("content://x", "Harpy backup", "in Google Drive", false)

    @Test fun homeSpeaksUpOnlyWhenItMatters() {
        assertNull("nothing to lose yet", BackupState().attention(2, now))
        assertEquals("Back up your records", BackupState().attention(20, now)!!.title)
        val good = BackupState(place, savedAt = now - 40 * day, matchedAt = now - day)
        assertNull("unchanged for weeks, but checked last night", good.attention(20, now))
        assertNull(good.copy(matchedAt = now - 6 * day, problem = SaveProblem.CANT_OPEN).attention(20, now))
        assertEquals("The last backup was 8 days ago.", good.copy(matchedAt = now - 8 * day).attention(20, now)!!.detail)
        assertNull("backs up by hand", good.copy(matchedAt = now - 8 * day, nightly = false).attention(20, now))
        assertNotNull(good.copy(matchedAt = now - 15 * day, nightly = false).attention(20, now))
        assertTrue(good.copy(problem = SaveProblem.FAR_FEWER).attention(3, now)!!.urgent)
        assertNull("the first one is still being made", BackupState(place).attention(20, now))
        assertNotNull(BackupState(place, problem = SaveProblem.CANT_WRITE).attention(20, now))
    }

    @Test fun moments() {
        val perth = ZoneId.of("Australia/Perth")
        fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 12, day, hour, 5).atZone(perth).toInstant().toEpochMilli()
        assertEquals("today at 2:05 pm", at(24, 14).asMoment(at(24, 20), perth))
        assertEquals("yesterday at 2:05 am", at(23, 2).asMoment(at(24, 0), perth))
        assertEquals("Sat 5 Dec at 9:05 am", at(5, 9).asMoment(at(24, 20), perth))
    }

    @Test fun newTablesAreNamedAfterThemselves() {
        val lines = listOf(
            TableComparison("harp_strings", 3, 2, 1, 0), TableComparison("invoices", 1, 1, 0, 0), TableComparison("settings", 1, 1, 1, 1),
        ).lines()
        assertEquals(listOf("Harp strings", "Quotes and invoices", "Lists, invoice lines and settings"), lines.map { it.label })
        assertEquals(listOf(1, 0, 1), lines.map { it.onlyHere })
    }
}
