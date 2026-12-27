package app.harpy.feature.invoices

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.IdlingPolicies
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.InvoiceLine
import app.harpy.data.Payment
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class CreditScreensTest {
    @get:Rule val compose = createComposeRule()
    @Before fun impatient() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val today = LocalDate.now().toEpochDay()

    /** Tom paid $55 too much on INV-0003, and has a new invoice for two lessons. */
    private fun data(next: DocumentStatus = DocumentStatus.DRAFT): HarpyData = SampleData.create().let {
        it.copy(
            payments = it.payments + Payment(3, 3, today - 2, 5_500),
            invoices = it.invoices + Invoice(6, DocumentKind.INVOICE, "INV-0005", next, IncomeType.LESSONS, 2, null, today, today + 14),
            invoiceLines = it.invoiceLines + InvoiceLine(7, 6, "45 minute lesson", 2, 5_500),
        )
    }

    @Test fun creditIsUsedOnTheNextInvoiceAndPutBack() {
        val app = LiveApp(compose, Routes.invoice(6), data())
        compose.onNodeWithText("\$55.00 in credit from INV-0003").assertIsDisplayed()
        compose.screenshot("credit-offer")
        compose.onNodeWithText("Use it here").performClick()
        compose.onNodeWithText("Put \$55.00 towards INV-0005?").assertIsDisplayed()
        compose.screenshot("credit-ask")
        assertEquals("nothing moves until they say so", 3, app.load().payments.size)
        compose.onNodeWithText("Use the credit").performClick()
        app.until { it.payments.size == 5 }
        app.untilShown("Credit from INV-0003")
        compose.onAllNodesWithText("Use it here").assertCountEquals(0)
        // The invoice itself says it first, and then the list of payments.
        compose.onAllNodesWithText("Credit from INV-0003").onLast().performScrollTo()
        compose.screenshot("credit-used")
        compose.onAllNodesWithText("Credit from INV-0003").onLast().performClick()
        compose.onNodeWithText("Put it back").performClick()
        app.until { it.payments.size == 3 }
        app.untilShown("Use it here")
    }

    @Test fun theInvoiceItCameFromOffersItToo() {
        val app = LiveApp(compose, Routes.invoice(3), data(DocumentStatus.SENT))
        compose.onNodeWithText("\$55.00 in credit").assertIsDisplayed()
        compose.screenshot("credit-from")
        compose.onNodeWithText("Put it towards INV-0005").performClick()
        compose.onNodeWithText("You've already sent INV-0005", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Use the credit").performClick()
        app.until { it.paymentsOf(6).size == 1 }
        app.untilShown("Moved to INV-0005")
    }

    @Test fun theClientAndTheirNextInvoiceMentionIt() {
        compose.openHarpy(Routes.client(2), data())
        compose.onNodeWithText("\$55.00 in credit").performScrollTo().assertIsDisplayed()
        compose.screenshot("credit-client")
    }

    @Test fun aNewInvoiceSaysItIsThere() {
        compose.openHarpy(Routes.editInvoice(clientId = 2), data())
        compose.onNodeWithText("Tom Whitlam has \$55.00 in credit. You can put it towards this once you've saved it.").performScrollTo().assertIsDisplayed()
    }

    @Test fun aPaidLessonThatIsCancelledCanBecomeCredit() {
        val lesson = Booking(30, type = BookingType.LESSON, status = BookingStatus.CANCELLED, clientId = 2, date = today + 2, startMinute = 600, endMinute = 645, studentId = 1)
        val start = data().let { d ->
            d.copy(
                bookings = d.bookings + lesson, payments = SampleData.create().payments + Payment(4, 7, today - 1, 6_000),
                invoices = d.invoices + Invoice(7, DocumentKind.INVOICE, "INV-0006", DocumentStatus.SENT, IncomeType.LESSONS, 2, 30, today - 3, today + 11), invoiceLines = d.invoiceLines + InvoiceLine(8, 7, "Harp lesson", 1, 6_000),
            )
        }
        val app = LiveApp(compose, Routes.booking(30), start)
        compose.onNodeWithText("They've paid you \$60.00").performScrollTo().assertIsDisplayed()
        compose.screenshot("credit-cancelled")
        compose.onNodeWithText("Void it and keep the credit").performScrollTo().performClick()
        val after = app.until { it.invoice(7)!!.status == DocumentStatus.VOID }
        assertEquals(6_000L, after.creditsToUse(after.invoice(6)!!).single().cents)
        assertTrue("the money is still there", after.paymentsOf(7).single().amountCents == 6_000L)
    }

    @Test fun aStudentsUsualPriceGoesOnTheirInvoice() {
        val start = SampleData.create().let { d -> d.copy(bookings = d.bookings + Booking(30, type = BookingType.LESSON, clientId = 2, date = today - 2, startMinute = 600, endMinute = 645, studentId = 1)) }
        val app = LiveApp(compose, Routes.editStudent(1), start)
        compose.onNodeWithText("Usual price of a lesson").performScrollTo().performTextInput("62.50")
        compose.onNodeWithText("isn't on an invoice yet, so it would be charged at this price too. Invoice it first if it was at the old one.", substring = true).performScrollTo().assertIsDisplayed()
        compose.screenshot("student-price")
        compose.onNodeWithText("Save").performClick()
        val data = app.until { it.student(1)!!.lessonCents == 6_250L }
        val form = data.newInvoiceForm(quote = false, bookingId = null, clientId = 2, today = today, toBill = true)
        assertEquals("ahead of the \$55 they paid last time", 6_250L, form.lines.single().cents)
        assertEquals(5_500L, start.newInvoiceForm(quote = false, bookingId = null, clientId = 2, today = today, toBill = true).lines.single().cents)
    }

    @Test fun inTheDark() {
        compose.openHarpy(Routes.invoice(6), data(), dark = true)
        compose.screenshot("credit-dark")
    }

    @Test fun largestText() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h1400dp-xhdpi")
        compose.openHarpy(Routes.invoice(6), data())
        compose.screenshot("credit-large")
    }
}
