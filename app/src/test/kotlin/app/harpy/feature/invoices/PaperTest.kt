package app.harpy.feature.invoices

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.ShadowPdf
import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.domain.summarise
import app.harpy.feature.paper.Paper
import app.harpy.feature.paper.spacedAbn
import app.harpy.feature.paper.writePdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
class PaperTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.of(2026, 12, 1).toEpochDay()
    private val data = SampleData.create(today)
    private fun Paper.total(label: String) = totals.firstOrNull { it.label.startsWith(label) }?.value
    private fun Paper.section(heading: String) = sections.firstOrNull { it.heading == heading }?.text

    /** Prints it, and keeps the pages to look at in app/build/screenshots. Returns how many there are. */
    private fun draw(paper: Paper, name: String): Int {
        context.writePdf(paper, null, File.createTempFile("paper", ".pdf"))
        return ShadowPdf.savePages(name)
    }

    @Test fun onlyGstRegisteredBusinessesIssueTaxInvoices() {
        val plain = data.paperFor(data.invoice(1)!!)
        assertEquals("Invoice", plain.title)
        assertEquals("No GST has been charged.", plain.section(""))
        assertEquals(null, plain.total("Includes GST"))

        val taxed = data.paperFor(data.invoice(1)!!.copy(includesGst = true))
        assertEquals("Tax invoice", taxed.title)
        assertEquals("$108.45", taxed.total("Includes GST")) // 1,193.00 / 11 = 108.4545
        assertEquals(null, taxed.section(""))
        assertTrue("ABN 51 824 753 556" in taxed.brand.details)
        assertEquals("51 824 753 556", spacedAbn("51824753556"))
        assertEquals("Priya Nair", taxed.client.first())
        assertEquals("Quote", data.paperFor(data.invoice(5)!!.copy(includesGst = true)).title)
    }

    @Test fun partPaidInvoiceShowsWhatIsLeft() {
        val paper = data.paperFor(data.invoice(1)!!)
        assertEquals("$1,193.00", paper.total("Total"))
        assertEquals("$300.00", paper.total("Paid"))
        assertEquals("$893.00", paper.total("Still to pay"))
        assertEquals("Wedding on 2 December 2026 at Sandalford Estate", paper.occasion)
        assertEquals(1, draw(paper, "paper-part-paid"))
    }

    @Test fun draftShowsDepositAndBalance() {
        val draft = data.invoice(4)!!.copy(depositCents = 20_000, depositDueDate = today + 7, includesGst = true, notes = "Please keep the harp out of direct sun.")
        val paper = data.paperFor(draft)
        assertEquals("Deposit of $200.00 by 8 December 2026\nBalance of $520.00 by 15 December 2026", paper.section("When to pay"))
        assertTrue(paper.section("How to pay")!!.endsWith("Reference: INV-0004"))
        draw(paper, "paper-tax-invoice")
    }

    @Test fun paidAndVoidInvoicesDoNotAskForMoney() {
        assertEquals("$0.00", data.paperFor(data.invoice(3)!!).total("Still to pay"))
        assertEquals(null, data.paperFor(data.invoice(3)!!).section("How to pay"))
        val void = data.paperFor(data.invoice(1)!!.copy(status = DocumentStatus.VOID))
        assertEquals("Invoice (void)", void.title)
        assertEquals(null, void.total("Still to pay"))
        assertEquals(null, void.section("How to pay"))
    }

    @Test fun longInvoicesRunOverSeveralPages() {
        val many = data.copy(
            invoiceLines = (1L..40).map { InvoiceLine(it, 4, "Performance $it\nTwo sets of forty minutes in the atrium, with a short break between them and requests taken", 2, 45_000) },
        )
        val paper = many.paperFor(data.invoice(4)!!.copy(notes = "A long note about parking, stairs and shade. ".repeat(120)))
        assertTrue(draw(paper, "paper-long") >= 4)
    }

    @Test fun fileAndSubjectNameTheInvoice() {
        val paper = data.paperFor(data.invoice(1)!!)
        assertEquals("INV-0001 Willow Harp.pdf", paper.fileName)
        assertEquals("Invoice INV-0001 from Willow Harp", paper.subject)
    }

    @Test fun coverMessageSaysWhatHappensNext() {
        val partPaid = data.coverMessage(data.invoice(1)!!, today)
        assertEquals(
            "Hi Priya Nair,\n\nHere is invoice INV-0001 for your wedding on 2 December 2026 at Sandalford Estate. $893.00 is due by 2 December 2026.\n\nKind regards,\nWillow Harp",
            partPaid,
        )
        val draft = data.invoice(4)!!.copy(depositCents = 20_000, depositDueDate = today + 7)
        assertTrue(data.coverMessage(draft, today).contains("Here is invoice INV-0004 for Christmas in the atrium on 10 December 2026 at Harbour View Hotel. A deposit of $200.00 is due by 8 December 2026, and the balance by 15 December 2026."))
        assertTrue(data.coverMessage(data.invoice(3)!!, today).contains("Thank you for your payment."))
        assertTrue(data.coverMessage(data.invoice(5)!!, today).contains("Here is my quote, for $1,600.00."))
        assertTrue("deposit" !in data.coverMessage(data.invoice(5)!!, today))
        assertTrue(data.coverMessage(data.invoice(5)!!.copy(depositCents = 40_000), today).contains("It's valid until 29 December 2026, and a deposit of $400.00 holds the date."))
        assertEquals(
            "Hi Priya Nair,\n\nHere is an updated copy of invoice INV-0001 for your wedding on 2 December 2026 at Sandalford Estate. $893.00 is due by 2 December 2026. Please use it in place of the one I sent before.\n\nKind regards,\nWillow Harp",
            data.coverMessage(data.invoice(1)!!, today, again = true),
        )
        assertTrue(data.coverMessage(data.invoice(5)!!, today, again = true).contains("Here is an updated copy of my quote, for $1,600.00. It's valid until"))
        // Nothing about money that is no longer owed.
        assertTrue("due" !in data.coverMessage(data.invoice(1)!!.copy(status = DocumentStatus.VOID), today))
    }

    @Test fun monthsAddUpToTheYear() {
        val year = FinancialYear.of(today)
        val payments = listOf(Payment(1, 1, today, 30_000), Payment(2, 1, today + 1, 5_000), Payment(3, 1, today + 40, -2_000), Payment(4, 1, year.firstDay - 1, 99_000))
        val months = data.copy(payments = payments).receivedByMonth(year)
        assertEquals(12, months.size)
        assertEquals(YearMonth.of(2026, 7), months.first().month)
        assertEquals(35_000L, months.first { it.month == YearMonth.of(2026, 12) }.cents)
        assertEquals(-2_000L, months.first { it.month == YearMonth.of(2027, 1) }.cents)
        assertEquals(33_000L, months.sumOf { it.cents })
    }

    @Test fun searchFindsByNameNumberOccasionAndAmount() {
        val first = data.summarise(data.invoice(1)!!, today)
        listOf("priya", "0001", "sandalford wedding", "1193", "1,193.00", "part paid", " ").forEach { assertTrue(it, data.matches(first, it)) }
        listOf("harbour", "priya 0002").forEach { assertTrue(it, !data.matches(first, it)) }
    }
}
