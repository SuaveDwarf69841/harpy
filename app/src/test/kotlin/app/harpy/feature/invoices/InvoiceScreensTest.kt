package app.harpy.feature.invoices

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.espresso.IdlingPolicies
import app.harpy.SampleData
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Payment
import app.harpy.data.Settings
import app.harpy.data.TaxYearDetails
import app.harpy.domain.FinancialYear
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class InvoiceScreensTest {
    @get:Rule val compose = createComposeRule()
    // Fail quickly if a screen never settles, instead of after a minute.
    @Before fun impatient() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val sample = SampleData.create()
    private val gst = sample.copy(settings = sample.settings.copy(gstRegistered = true), invoices = sample.invoices.map { it.copy(includesGst = true) })

    /** A picture of just the dialog or menu that is open. */
    private fun popup(name: String) = compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/$name.png")

    @Test fun moneyShowsWhoOwesWhat() {
        compose.openHarpy(Routes.MONEY)
        compose.onNodeWithText("$1,373.00").assertIsDisplayed() // 893 left of INV-0001 and 480 of INV-0002
        compose.onNodeWithText("$480.00 is overdue").assertIsDisplayed()
        compose.onNodeWithText("6 days late").assertIsDisplayed()
        compose.screenshot("money")
    }

    @Test fun moneyDark() {
        compose.openHarpy(Routes.MONEY, dark = true)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Drafts"))
        compose.onNode(hasScrollToNodeAction()).performTouchInput { swipeUp() } // Out from under the New button.
        compose.onNodeWithText("Drafts").performClick()
        compose.screenshot("money-dark")
    }

    @Test fun moneyChartShowsTheMonthYouTouch() {
        val now = LocalDate.now()
        val year = FinancialYear.of(now.toEpochDay())
        // A month the sample payments, all from the last few weeks, can't be in.
        val quiet = if (now.monthValue in 9..10) LocalDate.of(year.endYear, 3, 10) else LocalDate.of(year.endYear - 1, 9, 10)
        compose.openHarpy(Routes.MONEY, sample.copy(payments = sample.payments + Payment(9, 3, quiet.toEpochDay(), 123_450)))
        compose.onNodeWithContentDescription("$1,234.50", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("$1,234.50").assertIsDisplayed()
        compose.screenshot("money-chart")
    }

    @Test fun manyDocumentsCanBeSearched() {
        val copies = (10L..30).map { sample.invoices[4].copy(id = it, number = "Q-00$it", issueDate = sample.invoices[4].issueDate - it * 3) }
        compose.openHarpy(Routes.MONEY, sample.copy(invoices = sample.invoices + copies), dark = true)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Search names, numbers, amounts"))
        compose.screenshot("money-many-dark")
        compose.onNodeWithText("Search names, numbers, amounts").performTextInput("q-0017")
        compose.screenshot("money-search")
        compose.onNodeWithText("Q-0017", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("Q-0018", substring = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("zzz")
        compose.onNodeWithText("Nothing matches “zzz”.").assertIsDisplayed()
    }

    @Test fun moneyEmpty() {
        compose.openHarpy(Routes.MONEY, HarpyData())
        compose.onNodeWithText("No quotes or invoices yet").assertIsDisplayed()
        compose.screenshot("money-empty")
    }

    @Test fun invoicePartPaid() {
        compose.openHarpy(Routes.invoice(1), gst)
        compose.onNodeWithText("$893.00 balance due tomorrow").assertIsDisplayed()
        compose.screenshot("invoice")
        compose.onNodeWithText("Record a payment").performClick()
        popup("payment")
    }

    @Test fun aPaymentInALockedYearIsStoppedBeforeItsFormCloses() {
        val year = FinancialYear.of(LocalDate.now().toEpochDay())
        compose.openHarpy(Routes.invoice(1), gst.copy(taxYearDetails = listOf(TaxYearDetails(year.endYear, locked = true))))
        compose.onNodeWithText("Record a payment").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("${year.label} is locked.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Amount").assertIsDisplayed()
    }

    @Test fun aPaymentSaysWhatToKeepForTax() {
        // No other profit this year, so the $20 of GST inside $220 is all there is to keep.
        compose.openHarpy(Routes.invoice(3), gst.copy(payments = gst.payments.filter { it.invoiceId == 3L }.map { it.copy(date = LocalDate.now().toEpochDay()) }))
        compose.onNodeWithText("Set aside about $20 of the last payment for tax and GST.").performScrollTo().assertIsDisplayed()
        compose.screenshot("invoice-paid")
        compose.onAllNodesWithText("Receipt").onFirst().performScrollTo().assertIsDisplayed()
    }

    @Test fun anInvoiceSentBeforeHarpyCanHaveItsOwnNumber() {
        val app = LiveApp(compose, Routes.editInvoice(1))
        val number = compose.onNode(hasSetTextAction() and hasText("Invoice number"))
        number.performScrollTo().performTextReplacement("inv-0002")
        compose.onNodeWithText("Save").performClick()
        compose.onAllNodesWithText("INV-0002 is already used for Harbour View Events").onFirst().assertExists()
        compose.screenshot("invoice-number-used")
        number.performScrollTo().performTextReplacement("2026/14 ")
        compose.onNodeWithText("Save").performClick()
        val after = app.until { it.invoice(1)?.number == "2026/14" }
        assertEquals("Harpy's own carry on as they were", 5, after.settings.nextInvoiceNumber)
    }

    @Test fun invoiceDark() {
        compose.openHarpy(Routes.invoice(2), dark = true)
        compose.onNodeWithText("6 days late").assertIsDisplayed()
        compose.screenshot("invoice-dark")
    }

    @Test fun refundCannotBeMoreThanWasPaid() {
        compose.openHarpy(Routes.invoice(1))
        compose.onNodeWithContentDescription("More").performClick()
        popup("invoice-menu")
        compose.onNodeWithText("Record a refund").performClick()
        compose.onNodeWithText("Amount").performTextInput("300.01")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("You've only received $300.00").assertIsDisplayed()
        popup("refund")
    }

    @Test fun aRefundStartsAsWhatWasPaidTooMuch() {
        val payment = sample.payments.first { it.invoiceId == 1L }.copy(id = 90, amountCents = 100_000) // 893 is owed
        compose.openHarpy(Routes.invoice(1), sample.copy(payments = sample.payments + payment))
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Record a refund").performClick()
        compose.onNode(hasSetTextAction() and hasText("Amount")).assertTextContains("107.00")
    }

    @Test fun draftWarnsAboutMissingDetails() {
        compose.openHarpy(Routes.invoice(4), sample.copy(settings = Settings()))
        compose.onNodeWithText("Before you send this").assertIsDisplayed()
        compose.screenshot("invoice-draft")
    }

    @Test fun quote() {
        compose.openHarpy(Routes.invoice(5))
        compose.screenshot("quote")
        compose.onNodeWithText("Accepted: make the invoice").performClick()
        compose.onNodeWithText("Make an invoice from this quote?").assertIsDisplayed()
    }

    @Test fun acceptedQuoteLinksToItsInvoice() {
        val linked = sample.copy(
            invoices = sample.invoices.map { if (it.id == 5L) it.copy(status = DocumentStatus.ACCEPTED) else if (it.id == 4L) it.copy(quoteId = 5) else it },
        )
        compose.openHarpy(Routes.invoice(5), linked)
        compose.onNodeWithText("Invoice INV-0004").assertIsDisplayed()
        compose.onAllNodesWithText("Make the invoice").assertCountEquals(0)
        compose.onNodeWithText("Invoice INV-0004").performClick()
        compose.onNodeWithText("Quote Q-0001").assertIsDisplayed()
    }

    @Test fun newInvoiceForABooking() {
        compose.openHarpy(Routes.editInvoice(bookingId = 1), gst)
        compose.onNodeWithText("Travel, 62 km").assertIsDisplayed()
        compose.onNodeWithText("+ From price list").performScrollTo().performClick()
        popup("edit-price-list")
        compose.onNodeWithText("Ceremony and drinks").performClick()
        compose.screenshot("edit-invoice")
        compose.onNodeWithText("$1,193.00").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ask for a deposit").performScrollTo().performClick()
        compose.onNodeWithText("25%").performScrollTo().performClick()
        compose.onNodeWithText("298.25").assertIsDisplayed()
        compose.onNodeWithText("For your tax records").performScrollTo()
        compose.screenshot("edit-invoice-lower")
        compose.onAllNodesWithContentDescription("Remove item").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("25%").performScrollTo().assertIsSelected()
        compose.onNodeWithText("23.25").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard your changes?").assertIsDisplayed()
    }

    @Test fun editDarkShowsWhatToFix() {
        compose.openHarpy(Routes.editInvoice(quote = true), sample.copy(packages = emptyList()), dark = true)
        compose.onNodeWithText("Save draft").performClick()
        compose.onAllNodesWithText("Choose a client").assertCountEquals(2)
        compose.screenshot("edit-quote-dark")
    }

    @Test fun travelIsWorkedOutFromTheDistance() {
        compose.openHarpy(Routes.editInvoice(clientId = 1))
        compose.onNodeWithText("+ Travel").performScrollTo().performClick()
        compose.onNodeWithText("Distance, there and back").performTextInput("40.5")
        compose.onNodeWithText("$60.75").assertIsDisplayed()
        popup("travel")
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("Travel, 40.5 km").performScrollTo().assertIsDisplayed()
    }

    @Test fun newPackageStartsFromAnIdea() {
        compose.openHarpy(Routes.PACKAGES)
        compose.onNodeWithContentDescription("Add package").performClick()
        popup("price-list-new")
        compose.onAllNodesWithText("Ceremony").assertCountEquals(1) // Only the one already on the list.
        compose.onNodeWithText("Funeral service").performClick()
        compose.onAllNodesWithText("Reception").assertCountEquals(0)
    }

    @Test fun priceList() {
        compose.openHarpy(Routes.PACKAGES)
        compose.screenshot("price-list")
        compose.onNodeWithText("Ceremony").performClick()
        compose.onNodeWithText("Name").performTextReplacement("")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Give it a name").assertIsDisplayed()
        popup("price-list-edit")
    }
}
