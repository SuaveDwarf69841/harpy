package app.harpy.feature.invoices

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.IdlingPolicies
import app.harpy.SampleData
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
        compose.onNodeWithText("6 days late").assertIsDisplayed()
        compose.screenshot("money")
    }

    @Test fun moneyDark() {
        compose.openHarpy(Routes.MONEY, dark = true)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Drafts"))
        compose.onNodeWithText("Drafts").performClick()
        compose.screenshot("money-dark")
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
