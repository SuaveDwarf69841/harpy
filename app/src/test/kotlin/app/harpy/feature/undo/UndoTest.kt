package app.harpy.feature.undo

import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.insert
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UndoTest {
    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()
    private val db = app.db
    private val now = System.currentTimeMillis()

    @Before fun fill() = runBlocking { db.insert(SampleData.create()) }

    private fun load() = runBlocking { db.load() }
    private fun HarpyData.records() = copy(deleted = emptyList())
    private fun file(name: String) = File(app.filesDir, "receipts/$name").apply { parentFile!!.mkdirs(); writeText(name) }

    /** Deletes something, checks that it went, and that putting it back leaves every record as it was. */
    private fun thereAndBack(title: String, delete: suspend HarpyDb.(HarpyData) -> Unit) = runBlocking {
        val before = load()
        val record = db.deleting(title) { delete(before) }!!
        assertTrue(title, load().records() != before.records())
        assertEquals(listOf(title), load().deleted.map { it.title })
        db.putBack(record)
        assertEquals(title, before, load())
    }

    @Test fun everythingADeletionReachesComesBack() {
        runBlocking { db.clients().save(Client(9, "New"), listOf(ClientContact(name = "Sam", role = "Groom"), ClientContact(role = "Work", phone = "08 5550 0001"))) }
        thereAndBack("A client with nothing but their contacts") { clients().delete(it.client(9)!!) }
        thereAndBack("A booking, with its list and links") { bookings().delete(it.booking(1)!!) }
        thereAndBack("A booking that was billed") { bookings().delete(it.booking(5)!!) }
        thereAndBack("A student, with their notes and lessons") { students().delete(it.student(1)!!) }
        thereAndBack("A harp, with its care") { expenses().delete(it.equipment(1)!!) }
        thereAndBack("An invoice, with its lines") { invoices().delete(it.invoice(4)!!) }
        runBlocking { db.invoices().cover(4, listOf(2)) }
        thereAndBack("A lesson billed with others") { bookings().delete(it.booking(2)!!) }
        thereAndBack("An invoice for several lessons") { invoices().delete(it.invoice(4)!!) }
        thereAndBack("A song on a set list") { music().delete(it.songs.first { song -> song.id == 1L }) }
        thereAndBack("Everything on a packing list") { data -> data.packingFor(1).forEach { packing().delete(it) } }
    }

    @Test fun nothingDeletedKeepsNothing() = runBlocking {
        assertNull(db.deleting("Nothing") {})
        assertTrue(load().deleted.isEmpty())
    }

    @Test fun whatNeedsAnotherRecordSaysSo() = runBlocking {
        val client = db.clients().save(Client(name = "Ana"))
        val student = db.students().save(Student(clientId = client, name = "Ben"))
        val gone = db.deleting("Student") { students().delete(load().student(student)!!) }!!
        val parent = db.deleting("Client") { clients().delete(load().client(client)!!) }!!
        val problem = assertThrows(CantPutBack::class.java) { runBlocking { db.putBack(gone) } }
        assertEquals("It belongs to something else that was deleted. Put that back first.", problem.message)
        assertEquals("still there for later", 2, load().deleted.size)
        db.putBack(parent)
        db.putBack(gone)
        assertEquals("Ben", load().student(student)!!.name)
    }

    @Test fun aLinkIsLeftOutWhenItsRecordHasGoneForGood() = runBlocking {
        val trip = Trip(50, 20_000, "Wedding", bookingId = 1)
        db.expenses().save(trip)
        val gone = db.deleting("Trip") { expenses().delete(trip) }!!
        db.bookings().delete(load().booking(1)!!)
        db.putBack(gone)
        assertNull(load().trips.single { it.id == 50L }.bookingId)
    }

    @Test fun aBookingComesBackWithWhoeverGetsItsInvoice() = runBlocking {
        val payer = db.clients().save(Client(name = "Ana"))
        db.bookings().save(load().booking(1)!!.copy(invoiceClientId = payer))
        thereAndBack("Wedding") { bookings().delete(it.booking(1)!!) }
        // Nothing holds on to them once the booking has gone.
        val gone = db.deleting("Booking") { bookings().delete(load().booking(1)!!) }!!
        db.clients().delete(load().client(payer)!!)
        db.putBack(gone)
        assertEquals("somebody still has to pay", 1L, load().booking(1)!!.let { assertNull(it.invoiceClientId); it.payerId })
    }

    @Test fun aLessonComesBackWithoutTheInvoiceItWasOn() = runBlocking {
        val lesson = load().booking(2)!!
        db.invoices().cover(4, listOf(2))
        val gone = db.deleting("Lesson") { bookings().delete(lesson) }!!
        db.invoices().delete(load().invoice(4)!!)
        db.putBack(gone)
        assertEquals(lesson, load().booking(2))
        assertTrue(load().invoiceBookings.isEmpty())
    }

    /** Android can't read back a row that big, and Harpy reads them all whenever it opens. */
    @Test fun moreThanCanBeKeptIsDeletedAllTheSame() = runBlocking {
        db.bank().add(List(20) { BankLine(date = 20_000, description = "x".repeat(100_000), amountCents = -100) })
        assertNull(db.deleting("Bank statement lines") { bank().remove(20_000, 20_000) })
        assertTrue(load().bankLines.none { it.date == 20_000L })
        assertTrue(load().deleted.isEmpty())
    }

    @Test fun aLinkChangedSinceIsLeftAlone() = runBlocking {
        val before = load().invoice(2)!!
        assertEquals(5L, before.bookingId)
        val gone = db.deleting("Booking") { bookings().delete(load().booking(5)!!) }!!
        db.invoices().save(load().invoice(2)!!.copy(bookingId = 3), load().linesOf(2))
        db.putBack(gone)
        assertEquals(3L, load().invoice(2)!!.bookingId)
    }

    @Test fun filesGoWithTheRecordAWeekLater() = runBlocking {
        val photo = file("one.jpg")
        val shared = file("two.jpg")
        val expense = Expense(60, 20_000, "Shop", receiptFile = "one.jpg")
        db.expenses().save(expense)
        db.expenses().save(Expense(61, 20_000, "Other shop", receiptFile = "two.jpg"))
        db.deleting("Expense", listOf("receipts/one.jpg", "receipts/two.jpg"), now) { expenses().delete(expense) }
        db.forgetDeleted(app, now = now + 6 * 86_400_000L)
        assertTrue(photo.exists())
        assertEquals(1, load().deleted.size)
        db.forgetDeleted(app, now = now + 8 * 86_400_000L)
        assertFalse(photo.exists())
        assertTrue("another record still uses it", shared.exists())
        assertTrue(load().deleted.isEmpty())
    }

    @Test fun aRemovedPhotoComesBackWithoutUndoingTheRest() = runBlocking {
        file("old.jpg")
        val expense = Expense(60, 20_000, "Shop", amountCents = 100, receiptFile = "old.jpg")
        db.expenses().save(expense)
        val gone = db.droppingFile("Receipt photo", "receipts/old.jpg") { expenses().save(expense.copy(receiptFile = null, amountCents = 200)) }!!
        assertNull(load().expenses.single { it.id == 60L }.receiptFile)
        db.putBack(gone)
        assertEquals("old.jpg" to 200L, load().expenses.single { it.id == 60L }.let { it.receiptFile to it.amountCents })
    }
}
