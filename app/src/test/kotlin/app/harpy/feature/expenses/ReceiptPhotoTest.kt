package app.harpy.feature.expenses

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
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
import app.harpy.data.Expense
import app.harpy.feature.undo.forgetDeleted
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.platform.Receipts
import app.harpy.platform.TextPiece
import app.harpy.platform.TextReader
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
    private val usual = TextReader.current

    @Before fun empty() = folder.listFiles()!!.forEach { it.delete() }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun cameraPhotoIsSavedWithTheExpense() {
        compose.openHarpy(Routes.editExpense(), HarpyData())
        compose.onNodeWithText("Take photo").performClick()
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
        compose.onNodeWithText("Change receipt").performClick()
        choose(drawn("second.jpg"))
        waitForFiles(1)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard").performClick()
        waitForFiles(0)
    }

    @Test fun anUnreadablePhotoSaysSo() {
        compose.openHarpy(Routes.editExpense(), HarpyData())
        choose(File(app.cacheDir, "broken.jpg").apply { writeText("not a photo") })
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("That receipt couldn't be opened. Try a photo of it.")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aSavedPhotoIsOnlyReplacedWhenTheExpenseIsSaved() {
        val expense = savedWithReceipt()
        compose.openHarpy(Routes.editExpense(expense.id), HarpyData(expenses = listOf(expense)))
        waitForPhoto()
        compose.onNodeWithText("Change receipt").performClick()
        choose(drawn("new.jpg"))
        waitForFiles(2)
        compose.onNodeWithText("Save expense").performClick()
        compose.waitUntil(10_000) { compose.waitForIdle(); saved().single().receiptFile != "saved.jpg" }
        assertEquals("the old photo can be put back for a week", setOf("saved.jpg", saved().single().receiptFile), folder.list()!!.toSet())
        assertEquals("receipts/saved.jpg", runBlocking { app.db.load().deleted.single().files })
    }

    @Test fun deletingAnExpenseKeepsItsPhotoForAWeek() {
        val expense = savedWithReceipt()
        compose.openHarpy(Routes.editExpense(expense.id), HarpyData(expenses = listOf(expense)))
        compose.onNodeWithContentDescription("Delete expense").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(10_000) { compose.waitForIdle(); saved().isEmpty() }
        assertEquals(listOf("saved.jpg"), folder.list()!!.toList())
        runBlocking { app.db.forgetDeleted(app, now = System.currentTimeMillis() + 8 * 86_400_000L) }
        assertEquals(0, folder.list()!!.size)
    }

    /** The real text reader only runs on a phone, so this one is told what it sees. */
    private fun receiptSays(vararg rows: String) {
        TextReader.current = TextReader { rows.mapIndexed { i, row -> TextPiece(row, 0f, i * 30f, 20f) } }
    }

    @After fun usualReader() {
        TextReader.current = usual
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun aReceiptFillsInTheEmptyFields() {
        receiptSays("CITY PARKING", LocalDate.now().minusDays(3).toString(), "TOTAL 18.40", "GST 1.67")
        compose.openHarpy(Routes.editExpense(), HarpyData(settings = Settings(gstRegistered = true)))
        choose(drawn("parking.jpg"))
        waitForText("Filled in the amount, date, shop, GST and category from the receipt. Please check them.")
        captureScreenRoboImage("build/screenshots/receipt-read.png")
        compose.onNodeWithText("Save expense").performClick()
        val expected = Expense(date = LocalDate.now().toEpochDay() - 3, supplier = "City Parking", category = ExpenseCategory.PARKING, amountCents = 1_840, gstCents = 167)
        compose.waitUntil(10_000) { compose.waitForIdle(); saved().map { it.copy(id = 0, receiptFile = null) } == listOf(expected) }
    }

    @Test fun aReceiptNeverChangesWhatWasTyped() {
        receiptSays("CITY PARKING", "TOTAL 18.40")
        compose.openHarpy(Routes.editExpense(), HarpyData())
        compose.onNodeWithText("Amount paid").performTextInput("20")
        choose(drawn("parking.jpg"))
        waitForText("Filled in the shop and category from the receipt. Please check them.")
        compose.onNodeWithText("Save expense").performClick()
        compose.waitUntil(10_000) { compose.waitForIdle(); saved().map { it.amountCents to it.supplier } == listOf(2_000L to "City Parking") }
    }

    @Test fun aShopUsedBeforeBringsItsCategoryAndShare() {
        receiptSays("Thanks for choosing Wattle Mobile", "Amount due", "65.00")
        val past = Expense(1, LocalDate.now().toEpochDay() - 30, "Wattle Mobile", ExpenseCategory.PHONE, 6_000, businessPercent = 40)
        compose.openHarpy(Routes.editExpense(), HarpyData(expenses = listOf(past)))
        choose(drawn("phone.jpg"))
        waitForText("${'$'}26.00 of this is for the business", substring = true)
        compose.onNodeWithText("Phone and internet").assertExists()
    }

    @Test fun aReceiptThatCouldBeAnythingIsNotFiledUnderStrings() {
        receiptSays("WATTLE HARDWARE", "TOTAL 47.85")
        compose.openHarpy(Routes.editExpense(), HarpyData())
        choose(drawn("hardware.jpg"))
        waitForText("Filled in the amount and shop from the receipt. Please check them.")
        compose.onNodeWithText("Other").assertExists()
    }

    @Test fun nothingReadableLeavesTheFormAlone() {
        receiptSays()
        compose.openHarpy(Routes.editExpense(), HarpyData())
        choose(drawn("blurry.jpg"))
        waitForPhoto()
        compose.waitForIdle()
        compose.onNodeWithText("Strings").assertExists()
        compose.onAllNodes(hasText("Filled in", substring = true)).assertCountEquals(0)
    }

    @Test fun equipmentIsFilledInToo() {
        receiptSays("WATTLE AUDIO", LocalDate.now().toString(), "TOTAL 1,250.00")
        compose.openHarpy(Routes.editEquipment(), HarpyData())
        choose(drawn("amp.jpg"))
        waitForText("Filled in the amount, date and shop from the receipt. Please check them.")
        compose.onNodeWithText("Name").performTextInput("Small amp")
        compose.onNodeWithText("Save equipment").performClick()
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            runBlocking { app.db.load().equipment }.map { Triple(it.amountCents, it.boughtDate, it.supplier) } == listOf(Triple(125_000L, LocalDate.now().toEpochDay(), "Wattle Audio"))
        }
    }

    @Test fun aSharedReceiptOpensItsOwnFormAndEndsAtTheExpenses() {
        receiptSays("CITY PARKING", "TOTAL 18.40")
        compose.openHarpy(Routes.editExpense(shared = Uri.fromFile(drawn("shared receipt.jpg"))), HarpyData())
        waitForText("Filled in the amount, shop and category from the receipt. Please check them.")
        compose.onNodeWithText("Save expense").performClick()
        waitForText("Trip log")
        assertEquals("City Parking", saved().single().supplier)
    }

    private fun saved(): List<Expense> = runBlocking { app.db.load().expenses }

    private fun waitForText(text: String, substring: Boolean = false) =
        compose.waitUntil(10_000) { compose.waitForIdle(); compose.onAllNodes(hasText(text, substring)).fetchSemanticsNodes().isNotEmpty() }

    private fun savedWithReceipt(): Expense {
        drawReceipt(File(folder, "saved.jpg"), 600, 800)
        val expense = Expense(date = LocalDate.now().toEpochDay(), supplier = "Harp Strings Direct", amountCents = 18_450, receiptFile = "saved.jpg")
        return expense.copy(id = runBlocking { app.db.expenses().save(expense) })
    }

    private fun drawn(name: String) = File(app.cacheDir, name).also { drawReceipt(it, 600, 800) }

    private fun choose(photo: File) {
        compose.onNodeWithText("Choose photo").performClick()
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
