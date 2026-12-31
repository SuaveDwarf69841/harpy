package app.harpy.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.insert
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HarpyDbTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), HarpyDb::class.java).build()

    @After fun close() = db.close()

    @Test fun newBookingGetsItsOwnPackingList() = runBlocking {
        db.settings().insertIfMissing(Settings(packingTemplate = "Harp\n\n Stool "))
        val id = db.bookings().save(Booking(date = 100))
        assertEquals(listOf("Harp", "Stool"), db.load().packingFor(id).map { it.label })
        assertEquals(id, db.bookings().save(db.load().booking(id)!!.copy(venue = "Hall")))
        assertEquals("editing must not add the list again", 2, db.load().packingFor(id).size)
    }

    @Test fun numbersRunSeparatelyAndLinesAreReplaced() = runBlocking {
        val client = db.clients().save(Client(name = "A"))
        fun doc(kind: DocumentKind) = Invoice(kind = kind, clientId = client, issueDate = 1, dueDate = 2)
        val first = db.invoices().save(doc(DocumentKind.INVOICE), listOf(InvoiceLine(description = "x"), InvoiceLine(description = "y")))
        db.invoices().save(doc(DocumentKind.QUOTE), emptyList())
        db.invoices().save(doc(DocumentKind.INVOICE), emptyList())
        assertEquals(setOf("INV-0001", "Q-0001", "INV-0002"), db.load().invoices.map { it.number }.toSet())
        db.invoices().save(db.load().invoice(first)!!, listOf(InvoiceLine(description = "z")))
        assertEquals(listOf("z"), db.load().linesOf(first).map { it.description })
    }

    @Test fun deletingABookingKeepsItsInvoice() = runBlocking {
        val client = db.clients().save(Client(name = "A"))
        val booking = db.bookings().save(Booking(date = 1, clientId = client))
        val invoice = db.invoices().save(Invoice(clientId = client, bookingId = booking, issueDate = 1, dueDate = 2), emptyList())
        db.bookings().delete(db.load().booking(booking)!!)
        assertNull(db.load().invoice(invoice)!!.bookingId)
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { db.clients().delete(db.load().client(client)!!) } }
        Unit
    }

    @Test fun deletingAPackageKeepsWhatWasAgreed() = runBlocking {
        val ceremony = db.invoices().save(ServicePackage(name = "Ceremony", pedalCents = 65_000, leverCents = 50_000))
        val other = db.invoices().save(ServicePackage(name = "Reception", priceCents = 90_000))
        assertEquals("changing one keeps its id", ceremony, db.invoices().save(db.load().packages.first { it.id == ceremony }.copy(leverCents = 52_000)))
        val booking = db.bookings().save(Booking(date = 1, harp = HarpType.LEVER, packageId = ceremony, feeCents = 50_000, paCents = 0))
        db.bookings().save(Booking(date = 2, packageId = other))
        db.invoices().delete(db.load().packages.first { it.id == ceremony })
        val left = db.load()
        assertEquals(Booking(booking, date = 1, harp = HarpType.LEVER, feeCents = 50_000, paCents = 0), left.booking(booking)!!.copy(addedOn = null))
        assertEquals(listOf(null, other), left.bookings.map { it.packageId })
        assertEquals(listOf(other), left.packages.map { it.id })
    }

    @Test fun anInvoiceCanCoverSeveralBookings() = runBlocking<Unit> {
        val client = db.clients().save(Client(name = "Rosa"))
        val lessons = List(3) { db.bookings().save(Booking(type = BookingType.LESSON, clientId = client, date = 20_000L + 7 * it)) }
        val invoice = db.invoices().save(Invoice(clientId = client, issueDate = 20_020, dueDate = 20_034), listOf(InvoiceLine(description = "Lessons", quantity = 3, unitCents = 5_500)))
        db.invoices().cover(invoice, lessons.reversed())
        assertEquals("in date order", lessons, db.load().bookingsOn(invoice).map { it.id })
        assertEquals(listOf(invoice), db.load().invoicesCovering(lessons[1]).map { it.id })
        db.invoices().save(db.load().invoice(invoice)!!.copy(notes = "Thanks"), db.load().linesOf(invoice))
        assertEquals("saving it again keeps them", 3, db.load().bookingsOn(invoice).size)
        db.invoices().cover(invoice, lessons.take(1))
        assertTrue(db.load().invoicesCovering(lessons[1]).isEmpty())
        db.bookings().delete(db.load().booking(lessons[0])!!)
        assertTrue(db.load().invoiceBookings.isEmpty())
    }

    @Test fun aClientsContactsAreSavedInOrderAndGoWithThem() = runBlocking {
        val priya = db.clients().save(Client(name = "Priya"), listOf(ClientContact(name = "Sam"), ClientContact(name = "Jo")))
        val tom = db.clients().save(Client(name = "Tom"), listOf(ClientContact(name = "Ana")))
        val (sam, jo) = db.load().contactsOf(priya)
        db.clients().save(db.load().client(priya)!!, listOf(jo, ClientContact(name = "Lee"), sam.copy(role = "Groom")))
        assertEquals(listOf(jo.id to "Jo", 4L to "Lee", sam.id to "Sam"), db.load().contactsOf(priya).map { it.id to it.name })
        assertEquals("Groom", db.load().contactsOf(priya).last().role)
        db.clients().save(db.load().client(priya)!!.copy(phone = "04"))
        assertEquals("changing only the client leaves them there", 3, db.load().contactsOf(priya).size)
        db.clients().delete(db.load().client(priya)!!)
        assertEquals(listOf(tom to "Ana"), db.load().clientContacts.map { it.clientId to it.name })
    }

    @Test fun aPurchaseIsNeverInBothPlaces() = runBlocking {
        val id = db.expenses().save(Expense(date = 9, supplier = "Shop", category = ExpenseCategory.EQUIPMENT, amountCents = 500, receiptFile = "a.jpg"))
        db.expenses().moveToEquipment(db.load().expenses.single { it.id == id }, EquipmentKind.SOUND, "Amp")
        assertEquals(emptyList<Expense>(), db.load().expenses)
        assertEquals(Equipment(1, EquipmentKind.SOUND, "Amp", supplier = "Shop", boughtDate = 9, amountCents = 500, receiptFile = "a.jpg"), db.load().equipment.single())
    }

    @Test fun observeSeesWrites() = runBlocking {
        db.insert(SampleData.create())
        assertEquals(3, db.observe().first().clients.size)
        db.clients().save(Client(name = "New"))
        assertEquals(4, db.observe().first { it.clients.size == 4 }.clients.size)
    }
}
