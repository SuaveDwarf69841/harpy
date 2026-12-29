package app.harpy.feature.invoices

import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.ShadowPdf
import app.harpy.data.Branding
import app.harpy.data.DocumentStatus
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.OtherIncome
import app.harpy.data.PaperStyle
import app.harpy.data.Payment
import app.harpy.domain.AmountDue
import app.harpy.domain.FinancialYear
import app.harpy.domain.summarise
import app.harpy.feature.music.LiveApp
import app.harpy.feature.paper.Paper
import app.harpy.feature.paper.writePdf
import app.harpy.feature.tax.setAsideFrom
import app.harpy.feature.tax.taxYear
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class ReceiptTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 1).toEpochDay()
    private val sample = SampleData.create(today)
    private fun HarpyData.with(vararg more: Payment) = copy(payments = (payments + more).sortedWith(compareBy({ it.date }, { it.id })))
    private fun HarpyData.receipt(id: Long): Paper = receiptPaper(payments.first { it.id == id })!!
    private fun HarpyData.message(id: Long): String = receiptMessage(payments.first { it.id == id })
    private fun Paper.total(label: String) = totals.firstOrNull { it.label.startsWith(label) }?.value
    private fun Paper.fact(label: String) = facts.firstOrNull { it.label == label }?.value
    private fun Paper.section(heading: String) = sections.firstOrNull { it.heading == heading }?.text

    @Test fun aDepositGetsItsOwnReceipt() {
        val paper = sample.receipt(1)
        assertEquals("Receipt", paper.title)
        assertEquals(listOf("13 November 2026", "Bank transfer", "INV-0001"), listOf("Date", "Paid by", "Invoice").map { paper.fact(it) })
        assertEquals("Priya Nair", paper.client.first())
        assertEquals("$1,193.00", paper.total("Total"))
        assertEquals("the amount picked out is what was paid", "Paid 13 November 2026" to "$300.00", paper.totals.last { it.strong }.let { it.label to it.value })
        assertEquals("$893.00", paper.total("Still to pay"))
        assertEquals("$893.00 by 2 December 2026", paper.section("What's left to pay"))
        assertEquals("how to pay is on the invoice", null, paper.section("How to pay"))
        assertEquals("Receipt INV-0001 Willow Harp.pdf", paper.fileName)
        assertEquals("Receipt for INV-0001 from Willow Harp", paper.subject)
    }

    @Test fun laterPaymentsDontChangeAnEarlierReceipt() {
        val paid = sample.with(Payment(9, 1, today, 89_300, "Cash"))
        assertEquals(sample.receipt(1), paid.receipt(1))
        val last = paid.receipt(9)
        assertEquals(listOf("Total", "Paid 13 November 2026", "Paid 1 December 2026", "Still to pay"), last.totals.map { it.label })
        assertEquals("$0.00", last.total("Still to pay"))
        assertEquals("Thank you.", last.section("Paid in full"))
        assertTrue("and everything is now paid." in paid.message(9))
    }

    @Test fun partOfADepositSaysWhatIsLeftOfIt() {
        val part = sample.copy(payments = sample.payments.map { if (it.id == 1L) it.copy(amountCents = 10_000) else it })
        val paper = part.receipt(1)
        assertEquals("$1,093.00", paper.total("Still to pay"))
        assertEquals("$200.00 of the deposit by 15 November 2026\nBalance of $893.00 by 2 December 2026", paper.section("What's left to pay"))
        assertTrue(part.message(1), "The $200.00 left of the deposit is due by 15 November 2026, and the balance of $893.00 is due by 2 December 2026." in part.message(1))
        assertEquals("the rest of it leaves only the balance", "$893.00 by 2 December 2026", part.with(Payment(9, 1, today, 20_000)).receipt(9).section("What's left to pay"))
        val late = part.with(Payment(9, 1, today, 5_000))
        assertTrue(late.message(9), "The $150.00 left of the deposit was due by 15 November 2026, and the balance of $893.00 is due by 2 December 2026." in late.message(9))
    }

    /** Part of a deposit was paid, then most of the bookings were called off. */
    @Test fun aDepositForTheWholeAmountLeavesNoBalance() {
        for (deposit in listOf(119_300L, 200_000L)) {
            val data = sample.copy(payments = sample.payments.map { if (it.id == 1L) it.copy(amountCents = 10_000) else it }, invoices = sample.invoices.map { if (it.id == 1L) it.copy(depositCents = deposit) else it })
            assertEquals("$1,093.00 by 2 December 2026", data.receipt(1).section("What's left to pay"))
            assertTrue(data.message(1), "The $1,093.00 left to pay is due by 2 December 2026." in data.message(1))
            assertEquals(null, data.paperFor(data.invoice(1)!!).section("When to pay"))
            assertEquals(AmountDue(109_300, data.invoice(1)!!.dueDate, isDeposit = false), data.summarise(data.invoice(1)!!, today - 20).nextDue)
        }
    }

    @Test fun afterTheFinalDateAllOfItWasDue() {
        val late = sample.copy(payments = emptyList()).with(Payment(9, 1, today + 5, 10_000))
        assertEquals("$1,093.00 by 2 December 2026", late.receipt(9).section("What's left to pay"))
        assertTrue(late.message(9), "The $1,093.00 left to pay was due by 2 December 2026." in late.message(9))
    }

    @Test fun payingTooMuchNeverLeavesLessThanNothing() {
        assertEquals("$0.00", sample.with(Payment(9, 1, today, 100_000)).receipt(9).total("Still to pay"))
    }

    @Test fun aRefundSaysSo() {
        val data = sample.with(Payment(9, 1, today, -10_000, "Card"))
        val paper = data.receipt(9)
        assertEquals("Refund receipt", paper.title)
        assertEquals("Card", paper.fact("Refunded by"))
        assertEquals("-$100.00", paper.total("Refunded 1 December 2026"))
        assertEquals(null, paper.total("Still to pay"))
        assertEquals(listOf(""), paper.sections.map { it.heading })
        assertTrue(data.message(9), "I've refunded $100.00 for your wedding on 2 December 2026 at Sandalford Estate." in data.message(9))
    }

    @Test fun aDepositThatIsKeptStillHasAReceipt() {
        val void = sample.copy(invoices = sample.invoices.map { if (it.id == 1L) it.copy(status = DocumentStatus.VOID) else it })
        val paper = void.receipt(1)
        assertEquals("Receipt", paper.title)
        assertEquals("INV-0001 (void)", paper.fact("Invoice"))
        assertEquals(null, paper.total("Still to pay"))
        assertTrue("due" !in void.message(1) && "everything" !in void.message(1))
    }

    @Test fun aReceiptIsNeverATaxInvoiceButNamesIt() {
        val gst = sample.copy(invoices = sample.invoices.map { it.copy(includesGst = true) })
        val paper = gst.receipt(1)
        assertEquals("Receipt", paper.title)
        assertEquals("$108.45", paper.total("Includes GST of"))
        assertEquals("Your tax invoice is INV-0001, dated 1 November 2026.", paper.section(""))
        assertEquals("No GST has been charged.", sample.receipt(1).section(""))
    }

    @Test fun movedCreditHasNoReceipt() {
        val moved = sample.with(Payment(9, 1, today, -5_000, CREDIT_METHOD, creditInvoiceId = 3), Payment(10, 3, today, 5_000, CREDIT_METHOD, creditInvoiceId = 1))
        assertEquals(listOf(1L), moved.receiptsFor(1).map { it.id })
        assertEquals("Moved to INV-0003", moved.with(Payment(11, 1, today + 1, 1_000)).receipt(11).totals[2].label)
    }

    @Test fun theWayTheyPaidIsPrintedAsItWasTyped() {
        assertEquals("PayPal", sample.with(Payment(9, 1, today, 5_000, "PayPal")).receipt(9).fact("Paid by"))
        assertEquals("nothing is better than Other", null, sample.with(Payment(9, 1, today, 5_000, "Other")).receipt(9).fact("Paid by"))
    }

    @Test fun theMessageSaysWhatIsLeft() {
        val message = sample.message(1)
        assertTrue(message, message.startsWith("Hi Priya"))
        assertTrue(message, "Thank you for your payment of $300.00 for your wedding on 2 December 2026 at Sandalford Estate. Your receipt is attached. The $893.00 left to pay is due by 2 December 2026." in message)
        assertTrue(message, message.endsWith("Kind regards,\nWillow Harp"))
    }

    @Test fun everyLayoutPrintsAReceiptOnOnePage() = PaperStyle.entries.forEach { style ->
        val data = sample.copy(branding = Branding(style = style)).with(Payment(9, 1, today, 89_300))
        ApplicationProvider.getApplicationContext<Context>().writePdf(data.receipt(9), null, File.createTempFile("receipt", ".pdf"))
        assertEquals(1, ShadowPdf.savePages("receipt-${style.name.lowercase()}"))
    }

    // On the screen

    @Test fun recordingAPaymentShowsItsReceipt() {
        val app = LiveApp(compose, Routes.invoice(1))
        app.write { settings().update(SampleData.create().settings) }
        app.settle()
        compose.onNodeWithText("Record a payment").performClick()
        compose.onNodeWithText("Cash").performClick()
        compose.onNodeWithText("Save").performClick()
        app.untilShown("Paid in full")
        compose.onNodeWithText("Send receipt").assertIsDisplayed()
        compose.screenshot("receipt")
        // A slip can be put right from there.
        compose.onNodeWithContentDescription("Edit payment").performClick()
        compose.onNode(hasSetTextAction() and hasText("Amount")).performTextReplacement("500")
        compose.onNodeWithText("Save").performClick()
        app.untilShown("What's left to pay")
        compose.onNodeWithText("PDF page").performClick()
        compose.onNodeWithContentDescription("Page 1 of 1, Receipt").assertIsDisplayed()
        compose.screenshot("receipt-page")
        compose.onNodeWithContentDescription("Edit payment").performClick()
        compose.onNodeWithText("Delete").performClick()
        app.untilShown("Record a payment")
        assertEquals(1, app.load().paymentsOf(1).size)
    }

    @Test fun aCommissionThatWasKeptIsAnExpense() {
        val app = LiveApp(compose, Routes.invoice(1))
        app.write { settings().update(SampleData.create().settings) }
        app.settle()
        val before = app.load().expenses.size
        compose.onNodeWithText("Record a payment").performClick()
        compose.onAllNodesWithText("kept the other", substring = true).assertCountEquals(0)
        compose.onNode(hasSetTextAction() and hasText("Amount")).performTextReplacement("793")
        compose.onNodeWithText("Someone kept the other $100.00").performClick()
        compose.onNodeWithText("Harpy records $893.00 as paid, and $100.00 as an expense.", substring = true).performScrollTo().assertIsDisplayed()
        compose.screenshot("payment-kept")
        // Whoever paid by card isn't the one with the fee.
        compose.onNode(hasSetTextAction() and hasText("Who kept it")).assert(hasText("Priya Nair"))
        compose.onNodeWithText("Card or app fee").performClick()
        compose.onNode(hasSetTextAction() and hasText("Who kept it")).assert(!hasText("Priya Nair")).performTextReplacement("Square")
        compose.onNodeWithText("Save").performClick()
        app.untilShown("Paid in full")
        val saved = app.load()
        val payment = saved.paymentsOf(1).last()
        assertEquals(89_300L, payment.amountCents)
        assertEquals("$100.00 kept by Square", saved.keptText(payment))
        assertEquals(listOf(ExpenseCategory.ADMIN, 0L, payment.date), saved.keptFrom(payment).single().run { listOf(category, gstCents, date) })

        // The two stay together when the payment is moved or deleted.
        compose.onNodeWithContentDescription("Edit payment").performClick()
        compose.onNodeWithText("$100.00 kept by Square.", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Delete").performClick()
        app.untilShown("Record a payment")
        assertEquals(before, app.load().expenses.size)
    }

    @Test fun whatWasKeptStaysWithItsOwnPayment() {
        val app = LiveApp(compose, Routes.invoice(1))
        val invoice = app.load().invoice(1)!!
        fun pay(cents: Long, kept: Long = 0) = Payment(0, 1, today, cents).let { payment ->
            app.write { savePayment(payment, invoice.number, if (kept > 0) listOf(app.load().keptExpense(payment, kept, KeptFee.COMMISSION, "Willow Events")) else emptyList()) }
            app.settle()
            app.load().payments.maxOf { it.id }
        }
        fun kept(id: Long) = app.load().run { keptFrom(payments.single { it.id == id }) }
        val (first, second) = pay(20_000, 3_000) to pay(69_300)
        assertEquals("another one that day doesn't take it", listOf(3_000L) to 0, kept(first).map { it.amountCents } to kept(second).size)

        val (payment, expenses) = app.load().payments.single { it.id == first } to kept(first)
        app.write { savePayment(payment.copy(amountCents = 21_000), invoice.number, expenses.map { it.copy(notes = it.notes + "\nTheir invoice 88") }) }
        app.settle()
        assertEquals("a corrected amount", 1 to 0, kept(first).size to kept(second).size)

        val renamed = invoice.copy(number = "W-14")
        val moved = app.load().keptUnderNewNumber(renamed)
        app.write { saveInvoice(renamed, app.load().linesOf(1), emptyList(), moved) }
        app.settle()
        assertEquals("a corrected number", 1 to 0, kept(first).size to kept(second).size)
        assertEquals("Kept from the payment of $210.00 for W-14\nTheir invoice 88", kept(first).single().notes)

        app.write { expenses().save(kept(first).single().copy(notes = "Kept from the payment for W-14")) }
        app.settle()
        assertEquals("as Harpy 1.19 wrote it", 1, kept(first).size + kept(second).size)
    }

    @Test fun onlyWhatACommissionLeftIsSetAsideFrom() {
        val (payment, year) = Payment(9, 1, today, 100_000) to FinancialYear.of(today)
        val earned = sample.copy(payments = listOf(payment), otherIncome = listOf(OtherIncome(1, today, amountCents = 5_000_000)), expenses = emptyList(), equipment = emptyList(), trips = emptyList(), homeHours = emptyList())
        val kept = earned.copy(expenses = listOf(earned.keptExpense(payment, 25_000, KeptFee.COMMISSION, "Agency").copy(id = 1)))
        assertEquals(75_000L * earned.setAsideFrom(payment, today)!!.taxCents / 100_000, kept.setAsideFrom(payment, today)!!.taxCents)
        assertEquals(earned.taxYear(year).profitCents - 25_000, kept.taxYear(year).profitCents)
    }

    @Test fun aPaymentOnTheInvoiceOpensItsReceipt() {
        compose.openHarpy(Routes.invoice(3), dark = true)
        compose.onAllNodesWithText("Send receipt").assertCountEquals(0)
        compose.onNodeWithText("Cash").performScrollTo().performClick()
        compose.onNodeWithText("Send receipt").assertIsDisplayed()
        compose.screenshot("receipt-dark")
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Change the look").performClick()
        compose.onNodeWithText("Look of your paperwork").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun aReceiptInLargeText() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.receipt(1))
        compose.onNodeWithText("Send receipt").assertIsDisplayed()
        compose.screenshot("large-receipt")
    }
}
