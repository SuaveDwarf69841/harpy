package app.harpy.feature.contracts

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import app.harpy.SampleData
import app.harpy.data.Payment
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

/** Quotes, invoices and contracts on a small phone with Android's largest text. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp-xhdpi")
class LargeTextTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()

    private fun look(route: String, name: String, button: String) {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(route, SampleData.create(today).withContracts(today))
        compose.screenshot(name)
        compose.onNodeWithText(button).assertIsDisplayed()
    }

    @Test fun monthlyChart() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.MONEY, SampleData.create(today).copy(payments = listOf(Payment(1, 1, today, 52_000))))
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Received in", substring = true))
        compose.onNodeWithContentDescription("$520.00", substring = true).performScrollTo()
        compose.screenshot("large-chart")
        val amounts = compose.onAllNodesWithText("$520.00").fetchSemanticsNodes()
        assertEquals("the year's total and the month's", 2, amounts.size)
        amounts.forEach { amount ->
            val layout = mutableListOf<TextLayoutResult>()
            amount.config[SemanticsActions.GetTextLayoutResult].action!!(layout)
            assertEquals("an amount is broken over two lines", 1, layout.first().lineCount)
        }
    }

    @Test fun invoice() = look(Routes.invoice(1), "large-invoice", "Record a payment")
    @Test fun invoiceForm() {
        look(Routes.editInvoice(1), "large-invoice-form", "Save")
        compose.onAllNodesWithText("Quantity").onFirst().performScrollTo()
        compose.screenshot("large-invoice-lines")
    }
    @Test fun contract() = look(Routes.contract(2), "large-contract", "Sign now, on this phone")
    @Test fun branding() = look(Routes.BRANDING, "large-branding", "Save")
    @Test fun invoiceEmail() = look(Routes.INVOICE_EMAIL, "large-invoice-email", "Save")
    @Test fun signing() {
        look(Routes.signContract(2), "large-signing", "Next: your client signs")
        compose.onNodeWithText("Next: your client signs").performClick()
        compose.onNodeWithText("Sign the agreement").assertIsDisplayed()
    }
}
