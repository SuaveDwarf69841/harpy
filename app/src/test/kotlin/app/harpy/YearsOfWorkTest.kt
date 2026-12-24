package app.harpy

import app.harpy.data.BookingType
import app.harpy.domain.FinancialYear
import app.harpy.domain.unpaidInvoices
import app.harpy.feature.bank.bankCheck
import app.harpy.feature.followups.toFollowUp
import app.harpy.feature.invoices.lessonsToBill
import app.harpy.feature.invoices.lessonsWithoutClient
import app.harpy.feature.invoices.receivedByMonth
import app.harpy.feature.invoices.sentCopies
import app.harpy.feature.reminders.dailyNotices
import app.harpy.feature.reminders.needsAttention
import app.harpy.feature.tax.gstTurnover
import app.harpy.feature.tax.setAside
import app.harpy.feature.tax.taxYear
import app.harpy.feature.tax.yearChecks
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import kotlin.system.measureTimeMillis

/** Every screen works its figures out again whenever a record changes, so none may slow down as the years go by. */
class YearsOfWorkTest {
    private val today = LocalDate.of(2027, 2, 10).toEpochDay()
    private val data = yearsOfWork(today)

    @Test fun nothingGetsSlowerWithTheYears() {
        val year = FinancialYear.of(today)
        val sums = mapOf<String, () -> Any?>(
            "gst" to { data.copy().gstTurnover(today) },
            "lessons" to { data.copy().lessonsToBill(today) },
            "lessons with no client" to { data.copy().lessonsWithoutClient(today) },
            "sent copies" to { data.copy().sentCopies(emptyMap()) },
            "follow-ups" to { data.copy().toFollowUp(today) },
            "attention" to { data.copy().needsAttention(today, 600) },
            "notices" to { data.copy().dailyNotices(today, 600) },
            "unpaid" to { data.copy().unpaidInvoices(today) },
            "months" to { data.copy().receivedByMonth(year) },
            "tax" to { data.copy().taxYear(year) },
            "set aside" to { data.copy().setAside(today) },
            "bank" to { data.copy().bankCheck(year) },
            "checklist" to { data.copy().yearChecks(year, today, 600, null) },
        )
        // The best of three, because the first includes loading the code, and other work can hold one up.
        val times = sums.mapValues { (_, sum) -> (1..3).minOf { measureTimeMillis { sum() } } }
        assertEquals("These take too long, in milliseconds", emptyMap<String, Long>(), times.filterValues { it > 500 })
    }

    @Test fun lookingUpFindsWhatSearchingWould() {
        for (booking in data.bookings.filter { it.id % 40 < 2 || it.type != BookingType.LESSON }) {
            val pairs = data.invoiceBookings.filter { it.bookingId == booking.id }.map { it.invoiceId }.toSet()
            assertEquals(data.invoices.filter { it.bookingId == booking.id || it.id in pairs }, data.invoicesCovering(booking.id))
            assertEquals(data.invoices.filter { it.bookingId == booking.id }, data.invoicesFor(booking.id))
            assertEquals(data.packing.filter { it.bookingId == booking.id }, data.packingFor(booking.id))
            assertEquals(data.setListItems.filter { it.bookingId == booking.id }, data.setListFor(booking.id))
        }
        for (invoice in data.invoices) {
            val ids = data.invoiceBookings.filter { it.invoiceId == invoice.id }.map { it.bookingId }.toSet()
            assertEquals(data.bookings.filter { it.id in ids }, data.bookingsOn(invoice.id))
        }
    }
}
