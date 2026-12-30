package app.harpy.domain

import app.harpy.data.*
import app.harpy.feature.settings.isValidAbn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DomainTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()

    @Test fun money() {
        assertEquals("$1,234.50", 123_450L.asMoney())
        assertEquals("-$0.05", (-5L).asMoney())
        assertEquals(123_450L, parseCents("$1,234.5"))
        assertEquals(1L, parseCents("0.005"))
        assertNull(parseCents("abc"))
        assertNull(parseCents(""))
        assertEquals("38.4 km", 384L.asKm())
        assertEquals(384L, parseTenths("38.4"))
        assertNull(parseTenths("-1"))
    }

    @Test fun gstIsOneEleventhToTheNearestCent() {
        assertEquals(1000L, gstIn(11_000))
        assertEquals(909L, gstIn(10_000)) // 909.09
        assertEquals(1L, gstIn(6)) // 0.545
        assertEquals(0L, gstIn(5)) // 0.4545
        assertEquals(0L, gstIn(0))
    }

    @Test fun times() {
        assertEquals("12:00 am", 0.asTime())
        assertEquals("12:30 pm", 750.asTime())
        assertEquals("11:30 pm", (-30).asTime())
        assertEquals("1 hr 30 min", 90.asDuration())
    }

    @Test fun financialYearTurnsOverOnTheFirstOfJuly() {
        assertEquals(2026, FinancialYear.of(day(2026, 6, 30)).endYear)
        assertEquals(2027, FinancialYear.of(day(2026, 7, 1)).endYear)
        assertEquals("2026-27", FinancialYear(2027).label)
        assertEquals("1999-00", FinancialYear(2000).label)
        assertTrue(day(2027, 6, 30) in FinancialYear(2027))
        assertFalse(day(2027, 7, 1) in FinancialYear(2027))
    }

    @Test fun blocksCrossMidnightAndClash() {
        val late = Booking(1, date = 100, startMinute = 22 * 60, endMinute = 60, travelMinutes = 30, setupMinutes = 30)
        val block = late.timeBlock()
        assertEquals("9:00 pm", block.leave.blockTime())
        assertEquals(180L, block.end - block.start)
        assertEquals("1:30 am", block.home.blockTime())
        val early = Booking(2, date = 101, startMinute = 75, endMinute = 120)
        assertEquals(listOf(late), listOf(late, early).clashesWith(early))
        assertTrue(listOf(late.copy(status = BookingStatus.CANCELLED)).clashesWith(early).isEmpty())
        // Back to back is fine.
        assertTrue(listOf(late).clashesWith(early.copy(startMinute = 90)).isEmpty())
    }

    @Test fun oneDriveDoesForLessonsInARow() {
        fun lesson(id: Long, start: Int, client: Long = id, venue: String = "Hillside College", date: Long = 100) =
            Booking(id, type = BookingType.LESSON, clientId = client, date = date, startMinute = start, endMinute = start + 30, travelMinutes = 25, returnKmTenths = 300, venue = venue)
        val school = listOf(lesson(1, 540), lesson(2, 570), lesson(3, 660, venue = " hillside college"), lesson(4, 980), lesson(5, 610, venue = "Town Hall"), lesson(6, 570, date = 101))
        assertEquals(listOf(listOf(1L, 2L, 3L), listOf(5L), listOf(4L), listOf(6L)), school.visits().map { visit -> visit.map { it.id } })
        assertEquals("three visits and another day", 1_200L, school.drivenKmTenths())
        assertTrue("no travel between them", school.take(2).clashesWith(school[1]).isEmpty())
        assertEquals("but nobody can teach two at once", 1, school.take(1).clashesWith(lesson(7, 560)).size)
        assertEquals("nor get across town in time", listOf(1L, 2L), school.take(2).clashesWith(school[4]).map { it.id })
        // With no place written down, one client's are together and two clients' aren't.
        assertTrue(lesson(1, 960, client = 1, venue = "").sameVisit(lesson(2, 990, client = 1, venue = "")))
        assertFalse(lesson(1, 960, client = 1, venue = "").sameVisit(lesson(2, 990, client = 2, venue = "")))
        assertTrue("an address says more", lesson(1, 960).copy(address = "3 Sample St").sameVisit(lesson(2, 990)))
        assertFalse(lesson(1, 960).copy(address = "3 Sample St").sameVisit(lesson(2, 990).copy(address = "9 Sample St")))
    }

    @Test fun invoiceStates() {
        val invoice = Invoice(1, status = DocumentStatus.SENT, clientId = 1, issueDate = 0, dueDate = 50, depositCents = 300, depositDueDate = 10, includesGst = true)
        fun at(today: Long, vararg paid: Long, inv: Invoice = invoice) = HarpyData(
            invoices = listOf(inv), invoiceLines = listOf(InvoiceLine(1, 1, "a", 2, 550)),
            payments = paid.mapIndexed { i, p -> Payment(i + 1L, 1, 1, p) },
        ).summarise(inv, today)
        assertEquals(1100L, at(5).totalCents)
        assertEquals(100L, at(5).gstCents)
        assertEquals(AmountDue(300, 10, true), at(5).nextDue)
        assertEquals(InvoiceState.UNPAID, at(10).state)
        assertEquals("unpaid deposit counts as overdue", InvoiceState.OVERDUE, at(11).state)
        assertEquals(InvoiceState.PART_PAID, at(11, 300).state)
        assertEquals(AmountDue(800, 50, false), at(11, 300).nextDue)
        assertEquals(InvoiceState.OVERDUE, at(51, 300).state)
        assertEquals("whole amount once the due date has passed", AmountDue(1100, 50, false), at(51).nextDue)
        assertEquals(InvoiceState.PAID, at(51, 300, 800).state)
        assertNull(at(51, inv = invoice.copy(status = DocumentStatus.VOID)).nextDue)
        assertEquals(InvoiceState.EXPIRED, at(51, inv = invoice.copy(kind = DocumentKind.QUOTE)).state)
    }

    @Test fun abnCheckDigit() {
        assertTrue(isValidAbn("51 824 753 556"))
        assertFalse(isValidAbn("51 824 753 557"))
        assertFalse(isValidAbn("123"))
    }
}
