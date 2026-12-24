package app.harpy.feature.invoices

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.harpy.data.*
import app.harpy.domain.summarise
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AcceptQuoteTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), HarpyDb::class.java).build()

    @After fun close() = db.close()

    @Test fun acceptingConfirmsTheBookingAndMakesOneInvoice() = runBlocking {
        val client = db.clients().save(Client(name = "Priya"))
        val booking = db.bookings().save(Booking(date = 160, clientId = client, status = BookingStatus.ENQUIRY))
        val quote = db.invoices().save(
            Invoice(kind = DocumentKind.QUOTE, status = DocumentStatus.SENT, clientId = client, bookingId = booking, issueDate = 90, dueDate = 120, depositCents = 100),
            listOf(InvoiceLine(description = "Ceremony", unitCents = 650), InvoiceLine(description = "Travel", unitCents = 50)),
        )
        val invoice = db.acceptQuote(quote, 100)
        assertEquals("a second tap changes nothing", invoice, db.acceptQuote(quote, 100))

        val now = db.load()
        assertEquals(DocumentStatus.ACCEPTED, now.invoice(quote)!!.status)
        assertEquals(BookingStatus.CONFIRMED, now.booking(booking)!!.status)
        assertEquals(listOf("INV-0001", "Q-0001"), now.invoices.map { it.number }.sorted())
        assertEquals(quote, now.invoice(invoice)!!.quoteId)
        assertEquals(listOf("Ceremony", "Travel"), now.linesOf(invoice).map { it.description })
        assertEquals("the quote keeps its lines", 2, now.linesOf(quote).size)

        // If that draft is thrown away, the quote can make another.
        db.invoices().delete(now.invoice(invoice)!!)
        val second = db.acceptQuote(quote, 100)
        assertEquals("INV-0002", db.load().invoice(second)!!.number)
    }

    @Test fun acceptingAQuoteForSeveralConfirmsThemAllOnOneInvoice() = runBlocking {
        val client = db.clients().save(Client(name = "Harbour View"))
        val evenings = (0..3).map { db.bookings().save(Booking(title = "Lobby music", date = 160L + 7 * it, startMinute = 1080, endMinute = 1200, clientId = client, status = BookingStatus.ENQUIRY, seriesId = 5)) }
        val form = db.load().newInvoiceForm(quote = true, bookingId = evenings[0], clientId = null, today = 90).let { form -> form.editLine(form.lines.single().key) { copy(cents = 40_000) } }
        assertEquals(evenings, form.covers)
        val quote = db.invoices().save(form.savedInvoice(), form.savedLines(), form.covers)
        // One of them fell through before they answered.
        db.bookings().save(db.load().booking(evenings[1])!!.copy(status = BookingStatus.CANCELLED))
        // And the last was already paid for on its own.
        db.invoices().save(Invoice(status = DocumentStatus.SENT, clientId = client, issueDate = 95, dueDate = 109), listOf(InvoiceLine(description = "Lobby music", unitCents = 40_000)), listOf(evenings[3]))
        val invoice = db.acceptQuote(quote, 100)

        val now = db.load()
        assertEquals(listOf(BookingStatus.CONFIRMED, BookingStatus.CANCELLED, BookingStatus.CONFIRMED, BookingStatus.CONFIRMED), evenings.map { now.booking(it)!!.status })
        assertEquals(listOf(evenings[0], evenings[2]), now.bookingsOn(invoice).map { it.id })
        assertEquals(2 to 40_000L, now.linesOf(invoice).single().let { it.quantity to it.unitCents })
        assertEquals("what was offered stays as it was", 4, now.linesOf(quote).single().quantity)
    }

    @Test fun theDepositFollowsWhatIsLeftOfTheQuote() = runBlocking {
        db.settings().insertIfMissing(Settings(paymentTermDays = 14))
        val client = db.clients().save(Client(name = "Harbour View"))
        val evenings = (0..3).map { db.bookings().save(Booking(title = "Lobby music", date = 160L + 7 * it, startMinute = 1080, endMinute = 1200, clientId = client, status = BookingStatus.ENQUIRY, seriesId = 5)) }
        val form = db.load().newInvoiceForm(quote = true, bookingId = evenings[0], clientId = null, today = 90)
            .let { form -> form.editLine(form.lines.single().key) { copy(cents = 40_000) } }.copy(asksDeposit = true).edit { copy(depositCents = 50_000) }
        val quote = db.invoices().save(form.savedInvoice(), form.savedLines(), form.covers)
        // Only the last is still going ahead, and the deposit alone would have been more than it costs.
        evenings.take(3).forEach { db.bookings().save(db.load().booking(it)!!.copy(status = BookingStatus.CANCELLED)) }
        val id = db.acceptQuote(quote, 100)

        val data = db.load()
        val invoice = data.invoice(id)!!
        assertEquals(40_000L, data.summarise(invoice, 100).totalCents)
        assertEquals("the same share as 500 of 1,600 dollars", 12_500L, invoice.depositCents)
        assertEquals("by the usual time, and the rest on the evening that is left", 114L to 181L, invoice.depositDueDate to invoice.dueDate)
        assertEquals("the quote stays as it was", 50_000L, data.invoice(quote)!!.depositCents)
        assertEquals("", data.invoiceFormFor(invoice).problems().first.orEmpty())
    }
}
