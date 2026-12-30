package app.harpy.feature.invoices

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The harpist's own wording for the email with an invoice. */
@RunWith(RobolectricTestRunner::class)
class InvoiceEmailTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.of(2026, 12, 1).toEpochDay()
    private val sample = SampleData.create(today)

    private fun HarpyData.says(wording: String) = copy(settings = settings.copy(invoiceEmail = wording))
    private fun HarpyData.message(invoice: Long, again: Boolean = false) = coverMessage(invoice(invoice)!!, today, again)

    @Test fun ownWordingGoesOnEveryInvoice() {
        val own = sample.says("Hello [name]!\n\nThank you for having me play for [event].\n[invoice number] comes to [total].\n\n[what to pay]\n\nWarmly")
        assertEquals(
            "Hello Priya Nair!\n\nThank you for having me play for your wedding on 2 December 2026 at Sandalford Estate.\nINV-0001 comes to \$1,193.00.\n\n\$893.00 is due by 2 December 2026.\n\nWarmly",
            own.message(1),
        )
        assertEquals("only invoices", sample.message(5), own.message(5))
        assertEquals("spaces alone aren't a message", sample.message(1), sample.says(" \n").message(1))
    }

    @Test fun aPartWithNothingToSayLeavesNoGap() {
        val unpaidVoid = sample.copy(invoices = sample.invoices.map { if (it.id == 4L) it.copy(status = DocumentStatus.VOID) else it })
        assertTrue(unpaidVoid.message(4).endsWith("at Harbour View Hotel."))
        assertEquals("Hi.\n\nThanks", unpaidVoid.says("Hi.\n\n[what to pay]\n\nThanks").message(4))
        assertEquals("Hi.\nThanks", unpaidVoid.says("Hi.\n[what to pay] Thanks").message(4))
        assertEquals("Thanks", unpaidVoid.says("[what to pay]\nThanks").message(4))
        assertEquals("Hi.", unpaidVoid.says("Hi. [what to pay]").message(4))
    }

    @Test fun anUpdatedCopyAlwaysSaysSo() {
        val replaces = "Please use it in place of the one I sent before."
        assertEquals("Hi", sample.says("Hi").message(1))
        assertEquals("Hi\n\n$replaces", sample.says("Hi").message(1, again = true))
        assertEquals("\$893.00 is due by 2 December 2026. $replaces\n\nBye", sample.says("[what to pay]\n\nBye").message(1, again = true))
        assertEquals("An updated copy of invoice INV-0001 for your wedding on 2 December 2026 at Sandalford Estate\n\n$replaces", sample.says("[invoice]").message(1, again = true))
    }

    @Test fun bracketsHarpyDoesNotKnowAreCaught() {
        assertEquals("", invoiceEmailProblem(INVOICE_EMAIL))
        assertEquals("", invoiceEmailProblem("[Name] [INVOICE NUMBER]"))
        assertEquals("Harpy can't fill in [amount]. Choose one from the list, or take the brackets off.", invoiceEmailProblem("[name] owes [amount]"))
        assertEquals("" to "", invoiceEmailToSave(" $INVOICE_EMAIL\n") to invoiceEmailToSave("  "))
    }

    @Test fun thereIsAnExampleBeforeTheFirstInvoice() {
        val example = HarpyData(settings = sample.settings).invoiceEmailExample(INVOICE_EMAIL, today)
        assertEquals("It could say", example.title)
        assertEquals("Hi Alex,\n\nHere is invoice INV-0024 for your wedding on 10 January 2027. \$1,190.00 is due by 15 December 2026.", example.message)
    }

    private val message = hasSetTextAction() and hasText("Message")

    /** Before the screen opens. */
    private fun store(wording: String) = runBlocking {
        ApplicationProvider.getApplicationContext<HarpyApp>().db.settings().run { insertIfMissing(Settings()); update(get()!!.copy(invoiceEmail = wording)) }
    }

    @Test fun changingItAndGoingBackToHarpys() {
        val app = LiveApp(compose, Routes.SETTINGS)
        compose.onNode(hasSetTextAction() and hasText("Business or trading name")).performTextReplacement("Willow and Co")
        compose.onNodeWithText("Invoice email").performScrollTo().performClick()
        compose.screenshot("invoice-email")
        compose.onNodeWithText("Go back to Harpy's wording").assertDoesNotExist()

        compose.onNode(message).performTextReplacement("Hello [name],\n\nThe amount is [amount].")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Harpy can't fill in [amount]. Choose one from the list, or take the brackets off.").assertIsDisplayed()
        compose.screenshot("invoice-email-problem")

        // A chip goes where the cursor is.
        compose.onNode(message).performTextReplacement("Hello ,\n\nThank you for your booking.")
        compose.onNode(message).performTextInputSelection(TextRange(6))
        compose.onNodeWithText("name").performScrollTo().performClick()
        compose.onNode(message).performTextInput(" and all")
        compose.onNodeWithText("Save").performClick()
        app.until { it.settings.invoiceEmail == "Hello [name] and all,\n\nThank you for your booking." }

        // Settings was open underneath the whole time, and saving it keeps the new wording.
        compose.onNodeWithText("Save").performClick()
        assertEquals("Hello [name] and all,\n\nThank you for your booking.", app.until { it.settings.businessName == "Willow and Co" }.settings.invoiceEmail)
    }

    @Test fun goingBackToHarpysWording() {
        store("Hello [name], this is [invoice]. [what to pay]")
        val app = LiveApp(compose, Routes.INVOICE_EMAIL, dark = true)
        compose.screenshot("invoice-email-own-dark")
        compose.onNodeWithText("Go back to Harpy's wording").performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        app.until { it.settings.invoiceEmail.isEmpty() }
    }

    @Test fun emptyingItGoesBackToo() {
        store("Hello [name]")
        val app = LiveApp(compose, Routes.INVOICE_EMAIL)
        compose.onNode(hasSetTextAction() and hasText("Hello [name]")).assertExists()
        compose.onNode(message).performTextClearance()
        compose.onNodeWithText("Save").performClick()
        app.until { it.settings.invoiceEmail.isEmpty() }
    }

    @Test fun aQuoteDoesNotOfferIt() {
        compose.openHarpy(Routes.invoice(5), sample)
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Change the email's wording").assertDoesNotExist()
    }

    @Test fun itOpensFromAnInvoice() {
        compose.openHarpy(Routes.invoice(1), sample)
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Change the email's wording").performClick()
        compose.onNodeWithText("With INV-", substring = true).performScrollTo().assertIsDisplayed()
    }
}
