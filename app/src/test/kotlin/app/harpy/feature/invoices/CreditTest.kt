package app.harpy.feature.invoices

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.harpy.data.Client
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.InvoiceLine
import app.harpy.data.Payment
import app.harpy.data.Settings
import app.harpy.domain.FinancialYear
import app.harpy.domain.InvoiceState
import app.harpy.domain.gstIn
import app.harpy.domain.summarise
import app.harpy.feature.bank.moneyRecords
import app.harpy.feature.tax.setAsideFrom
import app.harpy.feature.tax.taxYear
import app.harpy.feature.undo.CantPutBack
import app.harpy.feature.undo.deleting
import app.harpy.feature.undo.putBack
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class CreditTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), HarpyDb::class.java).allowMainThreadQueries().build()
    private val today = LocalDate.of(2027, 2, 10).toEpochDay()
    private val year = FinancialYear.of(today)

    @After fun close() = db.close()

    /** Four lessons were paid for, and then one was called off. The next invoice is a draft. */
    private fun fill(gst: Boolean = false, next: Long = 18_000, nextStatus: DocumentStatus = DocumentStatus.DRAFT) = runBlocking {
        db.settings().insertIfMissing(Settings())
        db.settings().update(Settings(businessName = "Willow Harp", gstRegistered = gst, paymentDetails = "BSB 000-000"))
        listOf("Tom Whitlam", "Priya Nair").forEach { db.clients().save(Client(name = it)) }
        fun invoice(client: Long, status: DocumentStatus) = Invoice(status = status, incomeType = IncomeType.LESSONS, clientId = client, issueDate = today - 20, dueDate = today + 5, includesGst = gst)
        db.invoices().save(invoice(1, DocumentStatus.SENT), listOf(InvoiceLine(invoiceId = 0, description = "Harp lesson", quantity = 3, unitCents = 6_000)))
        db.invoices().save(Payment(invoiceId = 1, date = today - 15, amountCents = 24_000))
        db.invoices().save(invoice(1, nextStatus), listOf(InvoiceLine(invoiceId = 0, description = "Harp lesson", quantity = 1, unitCents = next)))
        db.invoices().save(invoice(2, DocumentStatus.SENT), listOf(InvoiceLine(invoiceId = 0, description = "Wedding", quantity = 1, unitCents = 50_000)))
        db.load()
    }

    private fun HarpyData.owing(id: Long) = summarise(invoice(id)!!, today).owingCents
    private fun use(from: Long, to: Long): HarpyData = runBlocking { db.useCredit(from, to, today); db.load() }

    @Test fun whatWasPaidTooMuchCanGoToTheNextInvoice() {
        val before = fill()
        assertEquals(listOf(Credit(before.invoice(1)!!, 6_000)), before.creditsToUse(before.invoice(2)!!))
        assertEquals(listOf(2L), before.placesForCredit(before.invoice(1)!!).map { it.id })
        assertTrue("another client's money is never offered", before.creditsToUse(before.invoice(3)!!).isEmpty())
        val after = use(1, 2)
        assertEquals(0L, after.owing(1))
        assertEquals(12_000L, after.owing(2))
        assertEquals(InvoiceState.PAID, after.summarise(after.invoice(1)!!, today).state)
        assertTrue(after.creditsFor(1).isEmpty())
        assertEquals(listOf("Moved to INV-0002"), after.paymentsOf(1).mapNotNull(after::creditLabel))
        assertEquals(listOf("Credit from INV-0001"), after.paymentsOf(2).mapNotNull(after::creditLabel))
        assertEquals("a second tap has nothing left to move", after, use(1, 2))
    }

    @Test fun onlyWhatIsLeftToPayMoves() {
        fill(next = 4_000)
        val after = use(1, 2)
        assertEquals(0L, after.owing(2))
        assertEquals(2_000L, after.creditsFor(1).single().cents)
        assertTrue("nothing goes to someone else's invoice", use(1, 3) == after)
    }

    @Test fun aVoidInvoiceOffersAllThatWasPaid() {
        runBlocking { db.invoices().update(fill().invoice(1)!!.copy(status = DocumentStatus.VOID)) }
        val data = runBlocking { db.load() }
        val credit = data.creditsToUse(data.invoice(2)!!).single()
        assertEquals(24_000L, credit.cents)
        assertEquals("it may be a deposit they're keeping", false, credit.isOwed)
        val after = use(1, 2)
        assertEquals(0L, after.owing(2))
        assertEquals(6_000L, after.creditOn(after.invoice(1)!!))
    }

    @Test fun creditIsNeverCountedAsIncomeAgain() {
        val before = fill(gst = true, nextStatus = DocumentStatus.SENT)
        val after = use(1, 2)
        val (old, new) = before.taxYear(year) to after.taxYear(year)
        assertEquals(old.receivedCents, new.receivedCents)
        // The GST printed on two invoices, each to the nearest cent, can differ by one from the GST on the lot.
        assertTrue(kotlin.math.abs(old.gstCollectedCents - new.gstCollectedCents) <= 1)
        assertTrue(kotlin.math.abs(old.profitCents - new.profitCents) <= 1)
        assertEquals("the GST on each follows what was paid for it", listOf(gstIn(18_000), gstIn(6_000)), listOf(1L, 2L).map { id -> new.income.filter { it.invoice?.id == id }.sumOf { it.gstCents } })
        assertEquals(before.receivedByMonth(year), after.receivedByMonth(year))
        assertEquals("the bank never saw it", before.moneyRecords(), after.moneyRecords())
        assertNull("nor is there more to set aside", after.setAsideFrom(after.paymentsOf(2).single(), today))
    }

    @Test fun itCanBePutBackAndUndone() = runBlocking {
        val before = fill()
        val used = use(1, 2)
        val record = db.deleting("Credit") { takeBackCredit(used.paymentsOf(2).single()) }!!
        assertEquals(before.payments, db.load().payments)
        db.putBack(record)
        assertEquals(used.payments, db.load().payments)
        // It works from the other end too.
        db.takeBackCredit(used.paymentsOf(1).last())
        assertEquals(before.payments, db.load().payments)
    }

    @Test fun deletingADraftReturnsItsCredit() = runBlocking {
        val before = fill()
        val used = use(1, 2)
        val record = db.deleting("Draft") { invoices().delete(used.invoice(2)!!) }!!
        val after = db.load()
        assertNull(after.invoice(2))
        assertEquals(before.payments, after.payments)
        assertEquals(6_000L, after.creditsFor(1).single().cents)
        db.putBack(record)
        assertEquals(used.payments, db.load().payments)
        assertEquals(used.invoices.toSet(), db.load().invoices.toSet())
    }

    @Test fun creditThatWentElsewhereCannotComeBackTwice() = runBlocking {
        fill()
        val used = use(1, 2)
        val draft = db.deleting("Draft") { invoices().delete(used.invoice(2)!!) }!!
        db.invoices().save(used.invoice(2)!!.copy(id = 0, number = ""), listOf(InvoiceLine(invoiceId = 0, description = "Harp lesson", quantity = 1, unitCents = 9_000)))
        val newer = db.load().invoices.maxOf { it.id }
        val before = use(1, newer)
        assertThrows(CantPutBack::class.java) { runBlocking { db.putBack(draft) } }
        assertEquals("nothing is put back by halves", before.copy(deleted = emptyList()), db.load().copy(deleted = emptyList()))
        // Once the credit is free again, the draft can have it back.
        db.takeBackCredit(before.paymentsOf(newer).single())
        db.putBack(draft)
        assertEquals(0L, db.load().owing(1))
        assertEquals(12_000L, db.load().owing(2))
    }

    @Test fun theClientSeesIt() {
        fill()
        val data = use(1, 2)
        val paper = data.paperFor(data.invoice(2)!!)
        assertEquals(listOf("Total" to "$180.00", "Credit from INV-0001" to "$60.00", "Still to pay" to "$120.00"), paper.totals.map { it.label to it.value })
        assertTrue(data.coverMessage(data.invoice(2)!!, today), "$120.00 is due by 15 February 2027, after your credit of $60.00." in data.coverMessage(data.invoice(2)!!, today))
        assertTrue("Moved to INV-0002" in data.paperFor(data.invoice(1)!!).totals.map { it.label })
    }

    @Test fun anInvoiceThatCreditCoversSaysSo() {
        fill(next = 5_000)
        val data = use(1, 2)
        assertTrue("Your credit covers it, so there's nothing to pay." in data.coverMessage(data.invoice(2)!!, today))
    }
}
