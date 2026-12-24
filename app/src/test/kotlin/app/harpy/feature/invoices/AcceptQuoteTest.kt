package app.harpy.feature.invoices

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.harpy.data.*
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
}
