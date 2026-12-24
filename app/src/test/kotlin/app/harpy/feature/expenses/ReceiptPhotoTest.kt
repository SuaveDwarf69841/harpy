package app.harpy.feature.expenses

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.ShadowPdf
import app.harpy.data.Expense
import app.harpy.data.HarpyData
import app.harpy.platform.Receipts
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Plays the part of the camera and the photo picker, which hand their pictures back to the form. */
@RunWith(RobolectricTestRunner::class)
class ReceiptPhotoTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()
    private val folder = Receipts.dir(app)

    @Before fun empty() = folder.listFiles()!!.forEach { it.delete() }

    /** Robolectric only runs this by itself in a test that also draws a PDF. */
    @After fun forget() = ShadowPdf.forgetFileProviderFolders()

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun cameraPhotoIsSavedWithTheExpense() {
        compose.openHarpy(Routes.editExpense(), HarpyData())
        compose.onNodeWithText("Take receipt photo").performClick()
        val request = shadowOf(compose.activity).nextStartedActivityForResult.intent
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, request.action)
        assertTrue("the camera app must be allowed to write", request.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
        val target = IntentCompat.getParcelableExtra(request, MediaStore.EXTRA_OUTPUT, Uri::class.java)!!
        val fullSize = File(folder, target.lastPathSegment!!).also { drawReceipt(it, 3000, 4000) }
        answer(request, null)
        waitForPhoto()
        compose.waitUntil(10_000) { !fullSize.exists() }

        compose.onNodeWithContentDescription("Receipt photo").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Receipt photo, enlarged")).fetchSemanticsNodes().isNotEmpty() }
        captureScreenRoboImage("build/screenshots/receipt-enlarged.png")
        compose.onNodeWithContentDescription("Close photo").performClick()

        compose.onNodeWithText("Amount paid").performTextInput("184.50")
        compose.onNodeWithText("Save expense").performClick()
        lateinit var saved: List<Expense>
        compose.waitUntil(10_000) { saved = runBlocking { app.db.load().expenses }; saved.isNotEmpty() }
        assertEquals(listOf(saved.single().receiptFile), folder.list()!!.toList())
    }

    @Test fun throwingTheFormAwayAlsoRemovesItsNewPhoto() {
        compose.openHarpy(Routes.editExpense(), HarpyData())
        choose(drawn("first.jpg"))
        waitForPhoto()
        choose(drawn("second.jpg"), "Choose other")
        waitForFiles(1)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard").performClick()
        waitForFiles(0)
    }

    @Test fun anUnreadablePhotoSaysSo() {
        compose.openHarpy(Routes.editExpense(), HarpyData())
        choose(File(app.cacheDir, "broken.jpg").apply { writeText("not a photo") })
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("That photo couldn't be read. Try another one.")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aSavedPhotoIsOnlyReplacedWhenTheExpenseIsSaved() {
        val expense = savedWithReceipt()
        compose.openHarpy(Routes.editExpense(expense.id), HarpyData(expenses = listOf(expense)))
        waitForPhoto()
        choose(drawn("new.jpg"), "Choose other")
        waitForFiles(2)
        compose.onNodeWithText("Save expense").performClick()
        waitForFiles(1)
        assertEquals(folder.list()!!.single(), runBlocking { app.db.load().expenses.single().receiptFile })
        assertNotEquals("saved.jpg", folder.list()!!.single())
    }

    @Test fun deletingAnExpenseDeletesItsPhoto() {
        val expense = savedWithReceipt()
        compose.openHarpy(Routes.editExpense(expense.id), HarpyData(expenses = listOf(expense)))
        compose.onNodeWithContentDescription("Delete expense").performClick()
        compose.onNodeWithText("Delete").performClick()
        waitForFiles(0)
        assertEquals(emptyList<Expense>(), runBlocking { app.db.load().expenses })
    }

    private fun savedWithReceipt(): Expense {
        drawReceipt(File(folder, "saved.jpg"), 600, 800)
        val expense = Expense(date = LocalDate.now().toEpochDay(), supplier = "Harp Strings Direct", amountCents = 18_450, receiptFile = "saved.jpg")
        return expense.copy(id = runBlocking { app.db.expenses().save(expense) })
    }

    private fun drawn(name: String) = File(app.cacheDir, name).also { drawReceipt(it, 600, 800) }

    private fun choose(photo: File, button: String = "Choose photo") {
        compose.onNodeWithText(button).performClick()
        answer(shadowOf(compose.activity).nextStartedActivityForResult.intent, Uri.fromFile(photo))
    }

    private fun answer(request: Intent, photo: Uri?) = compose.runOnUiThread {
        shadowOf(compose.activity).receiveResult(request, Activity.RESULT_OK, Intent().setData(photo))
    }

    /** waitForIdle also runs what the database hands back to the main thread, which waitUntil alone does not. */
    private fun waitForFiles(count: Int) = compose.waitUntil(10_000) { compose.waitForIdle(); folder.list()!!.size == count }

    private fun waitForPhoto() =
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Receipt photo")).fetchSemanticsNodes().isNotEmpty() }
}
