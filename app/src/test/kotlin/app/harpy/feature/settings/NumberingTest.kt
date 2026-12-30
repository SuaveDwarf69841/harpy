package app.harpy.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.harpy.SampleData
import app.harpy.data.DeletedRecord
import app.harpy.data.DocumentKind.INVOICE
import app.harpy.data.DocumentKind.QUOTE
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.catchUp
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NumberingTest {
    @get:Rule val compose = createComposeRule()
    private val sample = SampleData.create()

    @Test fun aNumberThatHasBeenUsedIsRefused() {
        assertEquals("", HarpyData().numberProblem(INVOICE, 1))
        assertEquals(5, sample.lowestNextNumber(INVOICE))
        val older = sample.copy(invoices = sample.invoices + sample.invoices.first().let { listOf(it.copy(id = 90, number = "INV-2026-014"), it.copy(id = 91, number = "INV-2025/3")) })
        assertEquals("one from another system isn't in the run", 5, older.lowestNextNumber(INVOICE))
        assertEquals("quotes are counted apart", 2, sample.lowestNextNumber(QUOTE))
        assertEquals("", sample.numberProblem(INVOICE, 5))
        assertEquals("INV-0004 has been used, so choose 5 or higher.", sample.numberProblem(INVOICE, 3))
        val gap = sample.copy(invoices = sample.invoices.filter { it.number != "INV-0002" })
        assertEquals("a gap would run into the ones after it", "INV-0004 has been used, so choose 5 or higher.", gap.numberProblem(INVOICE, 2))
    }

    @Test fun aDeletedOneCanComeBackSoItsNumberIsKept() {
        val deleted = sample.copy(invoices = sample.invoices.filter { it.number != "INV-0004" }, deleted = listOf(DeletedRecord(1, 0, "Invoice INV-0004, Harbour View Events", "")))
        assertEquals(5, deleted.lowestNextNumber(INVOICE))
        assertEquals("its week is over", 4, deleted.copy(deleted = emptyList()).lowestNextNumber(INVOICE))
    }

    @Test fun onlyAChangedNumberIsKept() {
        val opened = Settings(nextQuoteNumber = 2, nextInvoiceNumber = 5)
        val now = Settings(nextQuoteNumber = 3, nextInvoiceNumber = 6)
        assertEquals(3 to 120, catchUp(opened, opened.copy(nextInvoiceNumber = 120), now).let { it.nextQuoteNumber to it.nextInvoiceNumber })
    }

    @Test fun choosingTheNextInvoiceNumber() {
        val app = LiveApp(compose, Routes.SETTINGS, sample)
        val field = compose.onNode(hasSetTextAction() and hasText("Next invoice"))
        field.performScrollTo().performTextReplacement("3")
        compose.screenshot("settings-number")
        compose.onNodeWithText("Save").performClick()
        compose.onAllNodesWithText("INV-0004 has been used, so choose 5 or higher.").onFirst().assertIsDisplayed()
        compose.screenshot("settings-number-used")
        assertEquals(5, app.load().settings.nextInvoiceNumber)

        field.performTextReplacement("120")
        compose.onNodeWithText("It will be INV-0120").assertExists()
        compose.onNodeWithText("Save").performClick()
        app.until { it.settings.nextInvoiceNumber == 120 }
        app.write { val quote = load().invoices.first { it.kind == INVOICE }; invoices().save(quote.copy(id = 0, number = ""), emptyList()) }
        val after = app.load()
        assertEquals("INV-0120", after.invoices.maxBy { it.id }.number)
        assertEquals(121 to 2, after.settings.nextInvoiceNumber to after.settings.nextQuoteNumber)
    }
}
