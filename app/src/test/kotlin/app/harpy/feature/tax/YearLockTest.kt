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
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class YearLockTest {
    private var db = open()
    private fun open() = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), HarpyDb::class.java).build()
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

    /** Changes made-up businesses at random. Each one is either refused, or leaves everything the accountant was sent as it was. */
    @Test fun whateverIsAcceptedLeavesTheLockedYearAsItWas() = runBlocking {
        val today = LocalDate.of(2026, 12, 24).toEpochDay()
        val years = (2024..2027).map(::FinancialYear)
        fun HarpyData.sent() = taxYear(last).let { tax -> listOf(tax.document(settings, today).sections.map { it.lines }, tax.returnLines(), basQuarters(last, today).filter { it.gstOnSalesCents != 0L || it.gstOnPurchasesCents != 0L }, tax.income.size, tax.expenses.size, tax.trips.size) }
        var accepted = 0
        var refused = 0
        (1..6).forEach { seed ->
            db.close()
            db = open()
            val start = madeUpBusiness(seed, today, years)
            db.insert(start)
            start.kmRates.forEach { db.tax().save(it) }
            start.taxYearDetails.forEach { db.tax().save(it) }
            db.lock(last)
            val sent = load().sent()
            val other = madeUpBusiness(seed + 100, today, years)
            fun <T> List<T>.any() = shuffled(Random(accepted * 31 + refused)).firstOrNull()
            repeat(45) { turn ->
                val now = load()
                val change: suspend HarpyDb.() -> Unit = when (turn % 15) {
                    0 -> ({ other.expenses.any()?.let { expenses().save(it.copy(id = 0)) } })
                    1 -> ({ now.expenses.any()?.let { expenses().save(it.copy(amountCents = it.amountCents + 1_100)) } })
                    2 -> ({ now.expenses.any()?.let { expenses().delete(it) } })
                    3 -> ({ other.otherIncome.any()?.let { tax().save(it.copy(id = 0)) } })
                    4 -> ({ now.otherIncome.any()?.let { tax().delete(it) } })
                    5 -> ({ now.payments.any()?.let { invoices().delete(it) } })
                    6 -> ({ now.payments.any()?.let { invoices().save(it.copy(date = other.expenses.any()?.date ?: today)) } })
                    7 -> ({ now.invoices.any()?.let { invoices().update(it.copy(includesGst = !it.includesGst)) } })
                    8 -> ({ other.equipment.any()?.let { expenses().save(it.copy(id = 0)) } })
                    9 -> ({ now.equipment.any()?.let { expenses().save(it.copy(soldDate = today, soldCents = 50_000)) } })
                    10 -> ({ now.equipment.any()?.let { expenses().delete(it) } })
                    11 -> ({ other.trips.any()?.let { expenses().save(it.copy(id = 0)) } })
                    12 -> ({ other.homeHours.any()?.let { tax().saveHours(listOf(it.copy(id = 0))) } })
                    13 -> ({ settings().update(now.settings.copy(depreciation = DepreciationRules.entries.any()!!, gstRegistered = !now.settings.gstRegistered)) })
                    else -> ({ now.taxYearDetails.any()?.let { tax().save(it.copy(claimHomeHours = !it.claimHomeHours)) } })
                }
                try {
                    db.keepingLockedYears(change)
                    accepted++
                } catch (e: YearLocked) {
                    refused++
                    assertEquals("refused, so nothing changed", now, load())
                }
                assertEquals("business $seed, turn $turn", sent, load().sent())
            }
        }
        assertTrue("$accepted accepted, $refused refused", accepted > 60 && refused > 40)
    }

    @Test fun aGuessedRateIsKeptWithTheYear() = runBlocking {
        val open = FinancialYear(2027)
        db.lock(open)
        assertEquals(atoHomeRate(open).cents, load().detailsFor(open).homeRateCents)
        assertTrue("2026-27 has a car rate", load().kmRates.isEmpty())
        db.unlock(open)
        assertTrue(!load().isLocked(open))
        assertEquals("a known rate needs no copy", null, load().detailsFor(last).homeRateCents)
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
