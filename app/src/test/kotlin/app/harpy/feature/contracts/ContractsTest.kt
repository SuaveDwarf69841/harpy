package app.harpy.feature.contracts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.ShadowPdf
import app.harpy.data.*
import app.harpy.domain.summarise
import app.harpy.feature.bookings.BookingForm
import app.harpy.feature.bookings.LooseEnd
import app.harpy.feature.bookings.followOn
import app.harpy.feature.bookings.save
import app.harpy.feature.bookings.takeCancelledOff
import app.harpy.feature.bookings.toSettle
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

    @Test fun theFeeOnTheBookingFillsItInUntilThereIsAQuote() {
        val agreed = data.copy(bookings = data.bookings.map { if (it.id == 4L) it.copy(clientId = 1, feeCents = 48_000) else it })
        assertEquals("The fee is $480.00, due by $BLANK.", agreed.newContract(4, null, today).clause("Fee and payment"))
        val withPa = agreed.copy(bookings = agreed.bookings.map { if (it.id == 4L) it.copy(paCents = 15_000) else it })
        assertEquals("The fee is $630.00, due by $BLANK.", withPa.newContract(4, null, today).clause("Fee and payment"))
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
        assertEquals("Performance agreement Harbour View Events Pty Ltd Willow Harp.pdf", unsigned.fileName)
        context.writePdf(unsigned, null, File.createTempFile("contract", ".pdf"))
        ShadowPdf.savePages("contract-unsigned")
        assertEquals("Signed on screen\n13 November 2026 at 2:05 pm", all.paperFor(all.contracts[0]).signatures[0].note)
    }

    /** Five evenings from 12 March 2027 on one quote. */
    private val first = LocalDate.of(2027, 3, 12).toEpochDay()
    private val evenings = (0L..4L).map {
        Booking(50 + it, "Lobby music", BookingType.EVENT, BookingStatus.ENQUIRY, 1, first + 7 * it, 1080, 1200, venue = "Harbour View", setupMinutes = 30, seriesId = 50)
    }
    private val quote = Invoice(9, DocumentKind.QUOTE, "Q-0009", DocumentStatus.SENT, IncomeType.EVENTS, 1, null, today, today + 30, depositCents = 50_000)
    private val residency = data.copy(
        bookings = data.bookings + evenings, invoices = data.invoices + quote, invoiceLines = data.invoiceLines + InvoiceLine(90, 9, "Lobby music", 5, 40_000),
        invoiceBookings = data.invoiceBookings + evenings.map { InvoiceBooking(9, it.id) },
    )

    @Test fun oneAgreementCoversEveryEveningOnTheQuote() {
        val contract = residency.newContract(50, null, today).copy(id = 8)
        assertEquals(
            "Willow Harp (“the harpist”) will play for Priya Nair (“you”).\nEvent: Lobby music\nDate: 12, 19 and 26 March, 2 and 9 April 2027\nPlaying: 6:00 pm to 8:00 pm\nPlace: Harbour View",
            contract.clause("The booking"),
        )
        assertEquals("The fee is $2,000.00. A deposit of $500.00 holds the dates. The balance of $1,500.00 is due by the date on the invoice.", contract.clause("Fee and payment"))

        val with = residency.copy(contracts = listOf(contract))
        assertEquals("the same one, whichever evening is open", List(5) { 8L }, evenings.map { with.contractFor(it.id)?.id })
        assertFalse(with.missesDate(contract, today))
        assertTrue(with.coverMessage(contract), "Here is our agreement for 5 bookings." in with.coverMessage(contract))
        // An evening that joins the quote later isn't in what they agreed to.
        val sixth = evenings.last().copy(id = 60, date = first + 35)
        val later = with.copy(bookings = with.bookings + sixth, invoiceBookings = with.invoiceBookings + InvoiceBooking(9, 60))
        assertEquals(null, later.contractFor(60))
        assertEquals(5, later.bookingsUnder(contract).size)
    }

    /** The first evening is called off, which is also the one the agreement was written from. */
    private fun withoutTheFirst(contract: Contract, document: Invoice = quote, payments: List<Payment> = emptyList()): HarpyData {
        val now = residency.copy(
            bookings = residency.bookings.map { if (it.id == 50L) it.copy(status = BookingStatus.CANCELLED) else it },
            invoices = residency.invoices.map { if (it.id == 9L) document else it }, contracts = listOf(contract), payments = residency.payments + payments,
        )
        val (form, contracts) = now.takeCancelledOff(document)
        return now.copy(
            invoices = now.invoices.map { if (it.id == 9L) form.savedInvoice() else it }, contracts = contracts.ifEmpty { now.contracts },
            invoiceLines = now.invoiceLines.filter { it.invoiceId != 9L } + form.savedLines().map { it.copy(invoiceId = 9) },
            invoiceBookings = now.invoiceBookings.filter { it.invoiceId != 9L } + form.covers.map { InvoiceBooking(9, it) },
        )
    }

    @Test fun takingAnEveningOffTheQuoteChangesTheAgreementToMatch() {
        val contract = residency.newContract(50, null, today).copy(id = 8)
        val after = withoutTheFirst(contract)
        assertEquals("a quarter up front, as before", 160_000L to 40_000L, after.invoice(9)!!.let { after.summarise(it, today).totalCents to it.depositCents })
        val changed = after.contract(8)!!
        assertTrue(changed.clause("The booking"), "Date: 19 and 26 March, 2 and 9 April 2027\n" in changed.clause("The booking"))
        assertEquals("The fee is $1,600.00. A deposit of $400.00 holds the dates. The balance of $1,200.00 is due by the date on the invoice.", changed.clause("Fee and payment"))
        assertEquals("it's still found from the others", listOf(null, 8L, 8L, 8L, 8L), evenings.map { after.contractFor(it.id)?.id })

        val signed = contract.copy(status = ContractStatus.SIGNED, signedDate = today)
        val kept = withoutTheFirst(signed)
        assertEquals("what was signed is never reworded", signed.clauses, kept.contract(8)!!.clauses)
        assertEquals(listOf(null, 8L, 8L, 8L, 8L), evenings.map { kept.contractFor(it.id)?.id })
        assertTrue("and it doesn't look finished with", kept.toSettle(kept.booking(50)!!, today).isEmpty())
    }

    @Test fun takingTheFirstEveningOffAnInvoiceMovesItsBalance() {
        val contract = residency.newContract(50, null, today).copy(id = 8)
        val invoice = quote.copy(kind = DocumentKind.INVOICE, number = "INV-0009", dueDate = first, depositDueDate = today + 14)
        fun HarpyData.terms() = invoice(9)!!.let { Triple(it.depositCents, it.depositDueDate, it.dueDate) }
        assertEquals(Triple(40_000L, today + 14, first + 7), withoutTheFirst(contract, invoice).terms())
        assertEquals("a deposit that's been paid stays", Triple(50_000L, today + 14, first + 7), withoutTheFirst(contract, invoice, listOf(Payment(90, 9, today, 50_000))).terms())
        assertEquals("a date of the harpist's own choice too", first + 3, withoutTheFirst(contract, invoice.copy(dueDate = first + 3)).invoice(9)!!.dueDate)
    }

    @Test fun anUnsignedAgreementPointsOutDaysThatAreCancelled() {
        val contract = residency.newContract(50, null, today).copy(id = 8)
        assertTrue(residency.cancelledDates(contract, today).isEmpty())
        val fewer = residency.copy(bookings = residency.bookings.map { if (it.id == 51L || it.id == 53L) it.copy(status = BookingStatus.CANCELLED) else it })
        assertEquals(listOf(first + 7, first + 21), fewer.cancelledDates(contract, today))
        assertTrue("only while it can still be changed", fewer.cancelledDates(contract.copy(status = ContractStatus.SIGNED), today).isEmpty())
        val other = fewer.copy(bookings = fewer.bookings + evenings[1].copy(id = 70, title = "Garden party"))
        assertEquals("something else is on that day for them", listOf(first + 21), other.cancelledDates(contract, today))
    }

    @Test fun anAgreementLeavesOutTimesThatDiffer() {
        val early = residency.copy(bookings = residency.bookings.map { if (it.id == 52L) it.copy(startMinute = 1020) else it })
        assertTrue("Playing: $BLANK to 8:00 pm" in early.newContract(50, null, today).clause("The booking"))
        // With a price of its own, an evening has an agreement of its own.
        val own = residency.copy(invoices = residency.invoices + quote.copy(id = 10, bookingId = 50), invoiceLines = residency.invoiceLines + InvoiceLine(91, 10, "Lobby music", 1, 45_000))
        assertTrue("Date: 12 March 2027\n" in own.newContract(50, null, today).clause("The booking"))
        // Lessons go on after the ones on a quote, so their agreement gives the first.
        val lessons = residency.copy(bookings = residency.bookings.map { if (it.id in 50..54) it.copy(type = BookingType.LESSON) else it }).newContract(50, null, today)
        assertTrue("First lesson: 12 March 2027, 6:00 pm" in lessons.clause("The lessons"))
        assertEquals("The fee is $BLANK, due by $BLANK.", lessons.clause("Fees"))
    }

    @Test fun signingForSeveralConfirmsThemAll() = runBlocking {
        val db = ApplicationProvider.getApplicationContext<HarpyApp>().db
        // The database numbers invoices in order, so here the quote is the only one.
        val alone = residency.copy(invoices = listOf(quote.copy(id = 1)), invoiceLines = listOf(InvoiceLine(90, 1, "Lobby music", 5, 40_000)), payments = emptyList(), invoiceBookings = evenings.map { InvoiceBooking(1, it.id) })
        db.insert(alone)
        val id = db.contracts().save(alone.newContract(50, null, today))
        // One evening moves before anyone signs, and the draft follows it.
        val moved = residency.booking(53)!!.let { it.copy(date = it.date + 1) }
        db.save(BookingForm(moved))
        val draft = db.load().contract(id)!!
        val follows = alone.copy(contracts = listOf(draft)).followOn(listOf(residency.booking(53)!! to moved), today).contracts.single()
        assertTrue(follows.clause("The booking"), "Date: 12, 19 and 26 March, 3 and 9 April 2027" in follows.clause("The booking"))
        db.contracts().save(follows)
        db.signContract(follows.copy(signerName = "Priya Nair", signedDate = today))
        val signed = db.load()
        assertEquals(List(5) { BookingStatus.CONFIRMED }, (50L..54L).map { signed.booking(it)!!.status })

        // Calling off one evening leaves the agreement for the others.
        fun without(vararg gone: Long) = signed.copy(bookings = signed.bookings.map { if (it.id in gone) it.copy(status = BookingStatus.CANCELLED) else it })
        fun HarpyData.steps() = toSettle(booking(50)!!, today).map { it.what }
        assertFalse(LooseEnd.CONTRACT in without(50).steps())
        assertTrue(LooseEnd.CONTRACT in without(50, 51, 52, 53, 54).steps())
    }
}
