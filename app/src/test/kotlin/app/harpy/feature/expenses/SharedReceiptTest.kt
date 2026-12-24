package app.harpy.feature.expenses

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.MainActivity
import app.harpy.data.Client
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What happens when another app shares something with Harpy. */
@RunWith(RobolectricTestRunner::class)
class SharedReceiptTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()

    private fun share(address: String, type: String) = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, Uri.parse(address))

    private fun shows(text: String, count: Int = 1) =
        compose.waitUntil(10_000) { compose.waitForIdle(); compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size == count }

    @Test fun harpyIsOfferedForPhotosAndPdfsOnly() {
        fun found(type: String) = app.packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType(type), 0).any { it.activityInfo.packageName == app.packageName }
        assertEquals(listOf(true, true, false), listOf("image/jpeg", "application/pdf", "text/plain").map(::found))
    }

    @Test fun aSharedReceiptOpensANewExpense() {
        val address = "content://com.example.mail/invoice 7"
        shadowOf(app.contentResolver).registerInputStreamSupplier(Uri.parse(address)) { "not a receipt".byteInputStream() }
        ActivityScenario.launch<MainActivity>(share(address, "application/pdf")).use {
            shows("New expense")
            shows("That receipt couldn't be opened. Try a photo of it.")
        }
    }

    @Test fun harpysOwnFilesAreRefused() {
        // Someone who already uses Harpy, or the welcome would open instead of Home.
        runBlocking { app.db.clients().save(Client(name = "Priya Nair")) }
        listOf("content://${app.packageName}.files/receipts/a.jpg", "content://0@${app.packageName}.files/receipts/a.jpg", "file:///data/data/${app.packageName}/databases/harpy.db").forEach { address ->
            ActivityScenario.launch<MainActivity>(share(address, "image/jpeg")).use {
                compose.waitForIdle(); Thread.sleep(1500); compose.waitForIdle()
                println("SEEN " + runBlocking { app.db.load().let { d -> listOf(d.clients.size, d.settings.businessName, app.db.openHelper.writableDatabase.path) } } + compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("all") { true }).fetchSemanticsNodes().map { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null } })
                shows("Home")
                shows("New expense", count = 0)
            }
        }
    }
}
