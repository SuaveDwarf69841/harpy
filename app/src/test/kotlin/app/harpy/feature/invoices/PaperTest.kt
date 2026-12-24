package app.harpy.feature.invoices

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class PaperTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.of(2026, 12, 1).toEpochDay()
    private val data = SampleData.create(today)
    private fun Paper.total(label: String) = totals.firstOrNull { it.label.startsWith(label) }?.value
    private fun Paper.section(heading: String) = sections.firstOrNull { it.heading == heading }?.text

    /** Draws the pages as pictures, to look at in app/build/screenshots. */
    private fun draw(paper: Paper, name: String): Int {
        val pages = mutableListOf<Bitmap>()
        val scale = 2
        PaperPrinter(context) {
            val page = Bitmap.createBitmap(PAPER_WIDTH * scale, PAPER_HEIGHT * scale, Bitmap.Config.ARGB_8888)
            pages += page
            Canvas(page).apply { drawColor(Color.WHITE); scale(scale.toFloat(), scale.toFloat()) }
        }.print(paper)
        pages.forEachIndexed { i, page ->
            val file = File("build/screenshots/$name-${i + 1}.png").apply { parentFile!!.mkdirs() }
            file.outputStream().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return pages.size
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
        assertTrue("ABN 51 824 753 556" in taxed.businessDetails)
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

    // Robolectric has no PdfDocument, so writing the file itself has to be checked on a phone.
    @Test fun fileAndSubjectNameTheInvoice() {
        val paper = data.paperFor(data.invoice(1)!!)
        assertEquals("INV-0001 Willow Harp.pdf", paper.fileName())
        assertEquals("Invoice INV-0001 from Willow Harp", paper.subject())
    }
}
