package app.harpy.feature.tax

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.feature.undo.deleting
import app.harpy.insert
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class YearLockTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), HarpyDb::class.java).build()
    private val last = FinancialYear(2026)
    private val before = LocalDate.of(2026, 3, 10).toEpochDay()
    private val after = LocalDate.of(2026, 8, 10).toEpochDay()

    @After fun close() = db.close()

    @Before fun fill() = runBlocking {
        db.insert(
            HarpyData(
                clients = listOf(Client(1, "Ana")),
                bookings = listOf(Booking(1, "Gala", BookingType.EVENT, clientId = 1, date = before)),
                invoices = listOf(Invoice(1, clientId = 1, bookingId = 1, issueDate = before, dueDate = before + 14, status = DocumentStatus.SENT)),
                invoiceLines = listOf(InvoiceLine(1, 1, "Gala", 1, 100_000)),
                payments = listOf(Payment(1, 1, before + 5, 40_000)),
                expenses = listOf(Expense(1, before, "Strings Direct", amountCents = 5_000), Expense(2, after, "Strings Direct", amountCents = 7_000)),
                trips = listOf(Trip(1, before, "Gala", kmTenths = 400, car = "Wagon", bookingId = 1)),
                equipment = listOf(Equipment(1, EquipmentKind.HARP, "Lever harp", boughtDate = before, amountCents = 400_000)),
            ),
        )
        db.tax().saveHours(listOf(HomeHours(1, before, 60)))
        db.tax().save(TaxYearDetails(2026, locked = true))
    }

    private fun load() = runBlocking { db.load() }
    private fun refused(change: suspend HarpyDb.() -> Unit) {
        val was = load()
        val year = assertThrows(YearLocked::class.java) { runBlocking { db.keepingLockedYears(change) } }.year
        assertEquals(last, year)
        assertEquals("nothing is half done", was, load())
    }
    private fun allowed(change: suspend HarpyDb.() -> Unit) {
        val was = load()
        runBlocking { db.keepingLockedYears(change) }
        assertTrue(load() != was)
    }

    @Test fun figuresOfALockedYearStay() {
        refused { expenses().save(Expense(date = before, supplier = "Forgotten", amountCents = 100)) }
        refused { expenses().save(load().expenses.single { it.id == 1L }.copy(amountCents = 6_000)) }
        refused { expenses().save(load().expenses.single { it.id == 1L }.copy(date = after)) }
        refused { expenses().save(load().expenses.single { it.id == 2L }.copy(date = before)) }
        refused { deleting("Expense") { expenses().delete(load().expenses.single { it.id == 1L }) } }
        refused { invoices().save(Payment(invoiceId = 1, date = before + 9, amountCents = 10_000)) }
        refused { invoices().delete(load().payments.single()) }
        refused { expenses().delete(load().trips.single()) }
        refused { tax().save(KmRate(2026, 50)) }
        refused { tax().saveHours(listOf(HomeHours(date = before, minutes = 30))) }
        refused { tax().save(OtherIncome(date = before, amountCents = 5_000)) }
        refused { expenses().save(load().equipment.single().copy(businessPercent = 50)) }
    }

    @Test fun everythingElseCarriesOn() {
        allowed { expenses().save(Expense(date = after, supplier = "New", amountCents = 100)) }
        allowed { invoices().save(Payment(invoiceId = 1, date = after, amountCents = 60_000)) }
        allowed { clients().save(load().client(1)!!.copy(name = "Ana Reyes", phone = "0400 000 009")) }
        allowed { bookings().delete(load().booking(1)!!) }
        allowed { expenses().save(load().equipment.single().copy(notes = "Kept in the studio")) }
        allowed { tax().save(TaxYearDetails(2026, locked = false)) }
        allowed { expenses().save(Expense(date = before, supplier = "Forgotten", amountCents = 100)) }
    }
}
