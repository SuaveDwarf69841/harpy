package app.harpy.feature.bank

import android.app.Activity
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.harpy.data.HarpyData
import app.harpy.domain.FinancialYear
import app.harpy.feature.backup.OtherApp
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate

/** From the button, through Android's own list of files, to lines that are kept. The statement is made up. */
@RunWith(RobolectricTestRunner::class)
class ChooseStatementTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()
    private val drive by lazy { OtherApp.start(folder.root) }
    private val may = LocalDate.of(2025, 5, 14).toEpochDay()

    private fun open() = LiveApp(compose, Routes.bankCheck(FinancialYear.of(LocalDate.now().toEpochDay()).endYear), HarpyData())

    private fun choose(button: String, name: String, content: ByteArray) {
        drive.file(name).writeBytes(content)
        compose.onNodeWithText(button).performScrollTo().performClick()
        val asked = shadowOf(compose.activity).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.action)
        assertTrue("text/*" in asked.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!)
        compose.runOnUiThread { shadowOf(compose.activity).receiveResult(asked, Activity.RESULT_OK, Intent().setData(drive.uri(name))) }
    }

    @Test fun aChosenFileIsAddedAndItsYearIsShown() {
        val app = open()
        val csv = "Date,Description,Debit,Credit,Balance\r\n14/05/2025,\"WATTLE STRINGS, PERTH\",45.50,,954.50\r\n12/05/2025,Transfer from P Nair,,\"1,000.00\",\"1,000.00\"\r\n"
        choose("Choose the CSV file", "statement.csv", csv.toByteArray())
        app.untilShown("Is this right?")
        compose.onNodeWithText("Add them").performClick()
        assertEquals(
            listOf(Triple(may, "WATTLE STRINGS, PERTH", -4_550L), Triple(may - 2, "Transfer from P Nair", 100_000L)),
            app.until { it.bankLines.size == 2 }.bankLines.map { Triple(it.date, it.description, it.amountCents) },
        )
        app.untilShown("2024-25")
        app.untilShown("2 lines aren't in Harpy yet")

        choose("Add another statement", "again.csv", csv.toByteArray())
        app.untilShown("Is this right?")
        compose.onNodeWithText("Add them").performClick()
        app.untilShown("You already had every line in that file.")
        assertEquals(2, app.load().bankLines.size)
    }

    @Test fun aFileThatIsNoUseSaysWhy() {
        val app = open()
        choose("Choose the CSV file", "statement.pdf", "%PDF-1.7 and so on".toByteArray())
        app.untilShown(BankFile.Problem.PDF.message)
        drive.offline = true
        choose("Choose the CSV file", "statement.csv", ByteArray(0))
        app.untilShown(BankFile.Problem.UNREADABLE.message)
        compose.onNodeWithText("Choose the CSV file").assertIsDisplayed()
        assertTrue(app.load().bankLines.isEmpty())
    }
}
