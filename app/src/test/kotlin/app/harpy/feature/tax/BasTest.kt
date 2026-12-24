package app.harpy.feature.tax

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.domain.toDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BasTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private val year = FinancialYear(2027)
    private val today = day(2026, 12, 24)

    private fun business(vararg payments: Payment, expenses: List<Expense> = emptyList(), equipment: List<Equipment> = emptyList(), registered: Boolean = true) = HarpyData(
        settings = Settings(gstRegistered = registered),
        invoices = listOf(
            Invoice(1, status = DocumentStatus.SENT, clientId = 1, issueDate = 0, dueDate = 0, includesGst = true),
            Invoice(2, status = DocumentStatus.VOID, clientId = 1, issueDate = 0, dueDate = 0, includesGst = true),
        ),
        payments = payments.toList(), expenses = expenses, equipment = equipment,
    )

    @Test fun quartersAndTheirDueDates() {
        assertEquals(listOf("July to September 2026", "October to December 2026", "January to March 2027", "April to June 2027"), (1..4).map { Quarter(year, it).label })
        // 28 February 2027 is a Sunday.
        assertEquals(listOf("2026-10-28", "2027-03-01", "2027-04-28", "2027-07-28"), (1..4).map { Quarter(year, it).dueDay.toDate().toString() })
        assertEquals("28 October 2028 is a Saturday", "2028-10-30", Quarter(FinancialYear(2029), 1).dueDay.toDate().toString())
        assertEquals(Quarter(year, 1), Quarter.of(day(2026, 7, 1)))
        assertEquals(Quarter(year, 2), Quarter.of(day(2026, 12, 31)))
        assertEquals(Quarter(year, 3), Quarter.of(day(2027, 1, 1)))
        assertEquals(Quarter(year, 4), Quarter.of(day(2027, 6, 30)))
    }

    @Test fun boxesAreWholeDollarsWithTheCentsLeftOff() {
        val bas = Bas(Quarter(year, 1), 123_456_99, 11_223_36, 1_000_99)
        assertEquals(listOf(123_456L, 11_223L, 1_000L, 10_223L), listOf(bas.g1, bas.a1, bas.b1, bas.toPay))
        assertEquals(-50L, Bas(Quarter(year, 1), 0, 0, 50_99).toPay)
    }

    @Test fun countsMoneyOnTheDayItMoved() {
        val data = business(
            Payment(1, 1, day(2026, 9, 30), 1_100_00), Payment(2, 1, day(2026, 10, 1), 2_200_00),
            Payment(3, 1, day(2026, 11, 1), -550_00), // refunded
            Payment(4, 2, day(2026, 11, 2), 330_00), // a deposit kept from a void invoice
            expenses = listOf(Expense(1, day(2026, 10, 5), "Strings", ExpenseCategory.STRINGS, 110_00, 10_00), Expense(2, day(2027, 1, 1), "Later", ExpenseCategory.STRINGS, 110_00, 10_00)),
            equipment = listOf(
                Equipment(1, name = "Harp", boughtDate = day(2026, 12, 1), amountCents = 5_500_00, gstCents = 500_00),
                Equipment(2, name = "Old amp", boughtDate = day(2024, 12, 1), amountCents = 550_00, gstCents = 50_00, soldDate = day(2026, 12, 5), soldCents = 220_00, soldGstCents = 20_00),
            ),
        )
        assertEquals(Bas(Quarter(year, 1), 1_100_00, 100_00, 0), data.bas(Quarter(year, 1)))
        assertEquals(Bas(Quarter(year, 2), 2_200_00 - 550_00 + 330_00 + 220_00, 200_00 - 50_00 + 30_00 + 20_00, 510_00), data.bas(Quarter(year, 2)))
    }

    @Test fun showsQuartersFromTheFirstWithGst() {
        val data = business(Payment(1, 1, day(2026, 10, 1), 1_100_00))
        assertEquals(listOf(3, 2), data.basQuarters(year, day(2027, 1, 5)).map { it.quarter.number })
        assertEquals(emptyList<Bas>(), data.basQuarters(FinancialYear(2026), today))
        assertEquals("just registered", listOf(2), business().basQuarters(year, today).map { it.quarter.number })
        assertEquals(emptyList<Bas>(), business(registered = false).basQuarters(year, today))
        assertEquals("GST turned off later", listOf(2), data.copy(settings = Settings()).basQuarters(year, day(2027, 1, 5)).map { it.quarter.number })
    }

    @Test fun theLastQuarterIsToLodgeUntilItsDueDate() {
        val data = business(Payment(1, 1, day(2026, 8, 1), 1_100_00))
        assertEquals(Quarter(year, 1), data.basToLodge(day(2026, 10, 28))?.quarter)
        assertNull(data.basToLodge(day(2026, 10, 29)))
        assertEquals("across the new financial year", Quarter(year, 4), data.basToLodge(day(2027, 7, 3))?.quarter)
        assertNull("before there was any GST", data.basToLodge(day(2026, 7, 3)))
        assertNull(data.copy(settings = Settings()).basToLodge(day(2026, 10, 1)))
    }
}
