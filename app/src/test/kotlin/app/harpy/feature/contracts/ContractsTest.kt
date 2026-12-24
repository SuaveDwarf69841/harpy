package app.harpy.feature.contracts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.ShadowPdf
import app.harpy.data.*
import app.harpy.feature.paper.Signature
import app.harpy.feature.paper.writePdf
import app.harpy.insert
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class ContractsTest {
    private val today = LocalDate.of(2026, 12, 1).toEpochDay()
    private val data = SampleData.create(today)
    private fun Contract.clause(heading: String) = clausesOf(clauses).first { it.heading == heading }.text

    @Test fun writtenFromTheBooking() {
        val contract = data.newContract(1, null, today)
        assertEquals(1L, contract.clientId)
        assertEquals(ContractKind.PERFORMANCE, contract.kind)
        assertEquals(
            "Willow Harp (“the harpist”) will play for Priya Nair (“you”).\nEvent: Wedding\nDate: 2 December 2026\nPlaying: 3:00 pm to 5:30 pm\n" +
                "Place: Sandalford Estate, 3210 West Swan Road, Caversham WA",
            contract.clause("The booking"),
        )
        assertEquals(
            "The fee is $1,193.00. A deposit of $300.00 is due by 15 November 2026 to hold the date. The balance of $893.00 is due by 2 December 2026.",
            contract.clause("Fee and payment"),
        )
        assertTrue(contract.clause("Setting up").startsWith("The harpist will arrive at about 2:15 pm"))
        assertEquals(0, clausesOf(contract.clauses).blanks())
        assertFalse("a word in brackets was left behind", "[" in clausesOf(contract.clauses).joinToString { it.text })
    }

    @Test fun missingDetailsAreLeftBlank() {
        val contract = data.newContract(null, 3, today)
        assertEquals("The fee is $BLANK, due by $BLANK.", contract.clause("Fee and payment"))
        // Event, date, start, finish, place, fee, due date and arrival time.
        assertEquals(8, clausesOf(contract.clauses).blanks())
        val lesson = data.newContract(2, null, today)
        assertEquals(ContractKind.LESSONS, lesson.kind)
        assertTrue("Student: $BLANK" in lesson.clause("The lessons"))
    }

    @Test fun ownWordingWinsAndUnknownBracketsStay() {
        val own = listOf(Clause("Hello", "Dear [client], see [my website]. [Date]"), Clause("  ", ""))
        val mine = data.copy(contractWordings = listOf(ContractWording(ContractKind.PERFORMANCE, own.stored())))
        val clauses = clausesOf(mine.newContract(1, null, today).clauses)
        assertEquals(listOf(Clause("Hello", "Dear Priya Nair, see [my website]. 2 December 2026")), clauses)
        assertEquals(startingWording(ContractKind.LESSONS), mine.wordingFor(ContractKind.LESSONS))
    }

    @Test fun aQuoteGivesTheFeeUntilThereIsAnInvoice() {
        val quote = Invoice(9, DocumentKind.QUOTE, "Q-0009", DocumentStatus.SENT, IncomeType.EVENTS, 1, 4, today, today + 30, depositCents = 10_000, includesGst = true)
        val with = data.copy(invoices = data.invoices + quote, invoiceLines = data.invoiceLines + InvoiceLine(90, 9, "Service", 1, 55_000))
        assertEquals(
            "The fee is $550.00, including GST. A deposit of $100.00 holds the date. The balance of $450.00 is due by the date on the invoice.",
            with.copy(bookings = with.bookings.map { if (it.id == 4L) it.copy(clientId = 1) else it }).newContract(4, null, today).clause("Fee and payment"),
        )
    }

    @Test fun signaturesSurviveStorage() {
        val drawn = scribble()
        assertEquals(drawn, Signature.decode(drawn.encode()))
        assertTrue(drawn.isReal)
        assertTrue(Signature.decode("").isEmpty)
        assertTrue(Signature.decode("nonsense|1,b").isEmpty)
        assertFalse("a tap is not a signature", Signature.decode("500,200 504,203").isReal)
    }

    @Test fun signingConfirmsAnEnquiryAndHappensOnce() = runBlocking {
        val db = ApplicationProvider.getApplicationContext<HarpyApp>().db
        db.insert(data.copy(bookings = data.bookings.map { if (it.id == 4L) it.copy(clientId = 1) else it }))
        val id = db.contracts().save(Contract(clientId = 1, bookingId = 4, date = today, clauses = listOf(Clause("A", "B")).stored()))
        val draft = db.load().contract(id)!!
        db.signContract(draft.copy(signerName = "Priya Nair", signature = scribble().encode(), signedDate = today))
        db.signContract(draft.copy(signerName = "Someone else", signedDate = today + 1))
        val after = db.load()
        assertEquals(ContractStatus.SIGNED, after.contract(id)!!.status)
        assertEquals("Priya Nair", after.contract(id)!!.signerName)
        assertEquals(BookingStatus.CONFIRMED, after.booking(4)!!.status)
    }

    @Test fun keepingASignatureLeavesTheRestOfTheBranding() = runBlocking {
        val db = ApplicationProvider.getApplicationContext<HarpyApp>().db
        db.contracts().save(Branding(tagline = "Harp for weddings", style = PaperStyle.STRINGS))
        db.contracts().saveSignature("1,2 3,4")
        assertEquals(Branding(tagline = "Harp for weddings", style = PaperStyle.STRINGS, signature = "1,2 3,4"), db.load().branding)
    }

    @Test fun cancelledContractsNoLongerCountForTheBooking() {
        val all = data.withContracts(today)
        assertEquals(1L, all.contractFor(1)?.id)
        val cancelled = all.copy(contracts = all.contracts.map { it.copy(status = ContractStatus.CANCELLED) })
        assertEquals(null, cancelled.contractFor(1))
        assertEquals("Performance agreement (cancelled)", cancelled.paperFor(cancelled.contracts.first()).title)
    }

    @Test fun printedInEveryLook() {
        val all = data.withContracts(today)
        val context = ApplicationProvider.getApplicationContext<Context>()
        PaperStyle.entries.forEach { style ->
            val styled = all.copy(branding = all.branding.copy(style = style))
            context.writePdf(styled.paperFor(styled.contracts[0]), null, File.createTempFile("contract", ".pdf"))
            assertTrue(ShadowPdf.savePages("contract-${style.name.lowercase()}") in 2..3)
        }
        val unsigned = all.paperFor(all.contracts[1])
        assertEquals(listOf("Date:", "Date:"), unsigned.signatures.map { it.note })
        assertEquals("Performance agreement Harbour View Events Willow Harp.pdf", unsigned.fileName)
        context.writePdf(unsigned, null, File.createTempFile("contract", ".pdf"))
        ShadowPdf.savePages("contract-unsigned")
        assertEquals("Signed on screen\n13 November 2026 at 2:05 pm", all.paperFor(all.contracts[0]).signatures[0].note)
    }
}
