package app.harpy.feature.invoices

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.harpy.SampleData
import app.harpy.data.DocumentKind
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Looking a quote or invoice over before it is saved. */
@RunWith(RobolectricTestRunner::class)
class PreviewTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val sample = SampleData.create()

    @Test fun thePreviewIsWhatGetsSaved() {
        val app = LiveApp(compose, Routes.HOME)
        listOf(true, false).forEach { quote ->
            val before = app.load()
            val form = before.newInvoiceForm(quote, bookingId = 1, clientId = null, today = today)
                .let { before.withDeposit(it.add(LineForm(0, description = "Ceremony", cents = 65_000)).add(LineForm(0, LineKind.DISCOUNT, "Friends", cents = 5_000)), true) }
                .edit { copy(depositCents = 10_000, notes = " Dry, level ground please ", shows = 2, otherCalls = 1, otherCallsName = " interview ", callMinute = 840).withSets(listOf(SetTime(900, 945), SetTime(960, 1_050))) }
            val preview = before.paperFor(form)
            app.write { invoices().save(form.savedInvoice(), form.savedLines(), form.covers) }
            val after = app.load()
            assertEquals(after.paperFor(after.invoices.maxBy { it.id }), preview)
        }
        // One that is already saved, and paid for in part, with something changed.
        val before = app.load()
        val form = before.invoiceFormFor(before.invoice(1)!!).let { it.editLine(it.lines.first().key) { copy(cents = 90_000) } }
        val preview = before.paperFor(form)
        app.write { invoices().save(form.savedInvoice(), form.savedLines(), form.covers) }
        assertEquals(app.load().let { it.paperFor(it.invoice(1)!!) }, preview)
        assertEquals("$693.00", preview.totals.last().value)
    }

    @Test fun aQuoteCanBeLookedOverWhileItIsFilledIn() {
        val app = LiveApp(compose, Routes.editInvoice(bookingId = 1, quote = true))
        app.write { settings().update(sample.settings) }
        app.settle()
        compose.onNodeWithText("+ From price list").performScrollTo().performClick()
        compose.onNodeWithText("Ceremony and drinks").performClick()
        compose.onNodeWithText("Note to client").performScrollTo().performTextInput("Shade for the harp, please")
        compose.screenshot("form-with-preview")
        compose.onNodeWithText("Preview").performClick()
        compose.onNodeWithText("Q-0002").assertIsDisplayed()
        compose.onNodeWithText("Priya Nair").assertIsDisplayed()
        compose.screenshot("form-preview")
        compose.onNodeWithText("Shade for the harp, please").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("PDF page").performClick()
        compose.onNodeWithContentDescription("Page 1 of 1, Quote Q-0002").assertIsDisplayed()

        // Going back leaves the form as it was, at the same place.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNode(hasSetTextAction() and hasText("Note to client")).assertIsDisplayed().assertTextContains("Shade for the harp, please")
        assertEquals("nothing is saved by looking", 5, app.load().invoices.size)

        compose.onNodeWithText("Preview").performClick()
        compose.onNodeWithText("Save draft").performClick()
        val saved = app.until { it.invoices.size == 6 }.invoices.first { it.number == "Q-0002" }
        assertEquals(DocumentKind.QUOTE to "Shade for the harp, please", saved.kind to saved.notes)
        app.untilShown("Send as PDF")
        compose.screenshot("quote-draft")
    }

    @Test fun savingFromThePreviewGoesBackToWhatIsMissing() {
        compose.openHarpy(Routes.editInvoice(quote = true), dark = true)
        compose.onNodeWithText("Preview").performClick()
        compose.onNodeWithText("Before you can save: choose a client.").assertIsDisplayed()
        compose.screenshot("form-preview-empty-dark")
        compose.onNodeWithText("Save draft").performClick()
        compose.onAllNodesWithText("Choose a client").assertCountEquals(2)
    }

    @Test fun theInvoiceShowsWhatTheClientSees() {
        compose.openHarpy(Routes.invoice(4), sample.copy(settings = sample.settings.copy(gstRegistered = true), invoices = sample.invoices.map { it.copy(includesGst = true) }))
        compose.onNodeWithText("Tax invoice").performScrollTo().assertIsDisplayed()
        compose.screenshot("invoice-sheet")
        compose.onNodeWithText("Tax invoice").performClick()
        compose.onNodeWithContentDescription("Page 1 of 1, Tax invoice INV-0004").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun theFormInLargeText() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.editInvoice(1))
        compose.screenshot("large-form-buttons")
        compose.onNodeWithContentDescription("Preview").performClick()
        compose.onNodeWithText("Easy to read").assertIsDisplayed()
        compose.screenshot("large-form-preview")
    }
}
