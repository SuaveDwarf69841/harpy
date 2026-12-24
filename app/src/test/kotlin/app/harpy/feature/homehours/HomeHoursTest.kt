package app.harpy.feature.homehours

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.feature.tax.homeClaim
import app.harpy.feature.tax.homeRate
import app.harpy.feature.tax.returnLines
import app.harpy.feature.tax.taxYear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HomeHoursTest {
    private val today = LocalDate.of(2026, 5, 20).toEpochDay()
    private val year = FinancialYear.of(today)
    private val phone = Expense(1, today - 30, "Wattle Mobile", ExpenseCategory.PHONE, 6_600, 600, 50)
    private val strings = Expense(2, today - 20, "Harp Strings Direct", ExpenseCategory.STRINGS, 10_000)
    private fun hours(id: Long, minutes: Int, date: Long = today - id, booking: Long? = null) = HomeHours(id, date, minutes, bookingId = booking)

    @Test fun theRateReplacesPhoneBills() {
        val data = HarpyData(expenses = listOf(phone, strings), homeHours = listOf(hours(1, 90), hours(2, 45)))
        val tax = data.taxYear(year)
        assertEquals(135, tax.home.minutes)
        assertEquals("2 hours 15 minutes at 70c is 157.5, rounded up", 158, tax.homeCents)
        assertEquals(listOf(phone), tax.coveredExpenses)
        assertEquals(10_000L, tax.expensesCents)
        assertEquals("GST on the bill can still be claimed", 600L, tax.gstPaidCents)
        assertEquals(-10_158L, tax.profitCents)
        assertEquals(tax.profitCents, tax.returnLines().resultCents)
    }

    @Test fun turnedOffOrWithNoHoursTheBillsCount() {
        val off = HarpyData(expenses = listOf(phone, strings), homeHours = listOf(hours(1, 90)), taxYearDetails = listOf(TaxYearDetails(2026, claimHomeHours = false))).taxYear(year)
        assertEquals(0L, off.homeCents)
        assertEquals("half the bill, less its GST", 12_700L, off.expensesCents)
        val none = HarpyData(expenses = listOf(phone, strings), homeHours = listOf(hours(1, 0, booking = 4))).taxYear(year)
        assertEquals("a lesson that wasn't at home doesn't take the phone bill away", 12_700L, none.expensesCents)
    }

    @Test fun ratesByYear() {
        fun rate(end: Int, data: HarpyData = HarpyData()) = data.homeRate(FinancialYear(end)).let { it.cents to it.confirmed }
        assertEquals(listOf(67 to true, 67 to true, 70 to true, 70 to true), (2023..2026).map(::rate))
        assertEquals("nothing published when this was written", 70 to false, rate(2027))
        assertEquals(72 to true, rate(2027, HarpyData(taxYearDetails = listOf(TaxYearDetails(2027, homeRateCents = 72)))))
        assertEquals(0L, HarpyData().homeClaim(year).claimCents)
    }

    @Test fun onlyFinishedLessonsWithNoTravelAreOffered() {
        fun lesson(id: Long, date: Long, start: Int = 960, travel: Int = 0, status: BookingStatus = BookingStatus.CONFIRMED, type: BookingType = BookingType.LESSON) =
            Booking(id, type = type, status = status, date = date, startMinute = start, endMinute = start + 45, travelMinutes = travel)
        val data = HarpyData(
            bookings = listOf(
                lesson(1, today - 7), lesson(2, today - 14, travel = 20), lesson(3, today - 1, status = BookingStatus.CANCELLED), lesson(4, today - 2, type = BookingType.EVENT),
                lesson(5, today, start = 600), lesson(6, today, start = 1_000), lesson(7, today - 3), lesson(8, today - 400), lesson(9, today - 4, status = BookingStatus.ENQUIRY),
            ),
            homeHours = listOf(hours(1, 0, today - 3, booking = 7)),
        )
        val found = data.lessonsToCount(year, today, minute = 700)
        assertEquals(listOf(1L, 5L), found.map { it.id })
        val saved = hoursFromLessons(found, atHome = setOf(1L))
        assertEquals(listOf(45, 0), saved.map { it.minutes })
        assertTrue(data.copy(homeHours = data.homeHours + saved).lessonsToCount(year, today, 700).isEmpty())
        assertTrue(data.copy(taxYearDetails = listOf(TaxYearDetails(year.endYear, locked = true))).lessonsToCount(year, today, 700).isEmpty())
    }

    @Test fun aDayHasOnlySoManyHours() {
        val data = HarpyData(homeHours = listOf(hours(1, 600, today), hours(2, 300, today), hours(3, 60, today - 1)))
        assertEquals(900, data.otherMinutesOn(today, except = 0))
        assertEquals(300, data.otherMinutesOn(today, except = 1))
        assertEquals(listOf(600, 300, 60), data.usualMinutes(HomeWork.PRACTICE))
        assertFalse(data.usualMinutes(HomeWork.TEACHING).isNotEmpty())
    }
}
