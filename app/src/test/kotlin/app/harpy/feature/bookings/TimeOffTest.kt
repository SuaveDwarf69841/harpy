package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.InvoiceBooking
import app.harpy.data.InvoiceLine
import app.harpy.data.Payment
import app.harpy.data.TimeOff
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeOffTest {
    /** Term 2 starts on Tuesday 20 April 2027, and the July holidays come before its end. */
    private val tuesday = LocalDate.of(2027, 6, 22).toEpochDay()
    private val july = TimeOff(1, LocalDate.of(2027, 7, 3).toEpochDay(), LocalDate.of(2027, 7, 18).toEpochDay(), "July holidays")
    private val lessons = BookingForm(Booking(type = BookingType.LESSON, date = tuesday), everyWeeks = 1, times = 5)

    private fun dates(form: BookingForm, timeOff: List<TimeOff> = listOf(july)) = form.bookings(timeOff).map { it.date - tuesday }

    @Test fun aRunStepsOverTimeOffAndKeepsItsLength() {
        assertEquals(listOf(0L, 7, 28, 35, 42), dates(lessons))
        assertEquals(listOf(tuesday + 14, tuesday + 21), lessons.daysOff(listOf(july)))
        assertEquals("unless they work through it", listOf(0L, 7, 14, 21, 28), dates(lessons.copy(skipTimeOff = false)))
        assertEquals("and they can see what that includes", 2, lessons.copy(skipTimeOff = false).daysOff(listOf(july)).size)
        assertEquals(listOf(0L, 7, 14, 21, 28), dates(lessons, emptyList()))
        assertEquals("every second week", listOf(0L, 28, 42, 56, 70), dates(lessons.copy(everyWeeks = 2)))
    }

    @Test fun theFirstAndLastDaysAreOffToo() {
        assertEquals(listOf(7L, 14, 21, 28, 35), dates(lessons, listOf(TimeOff(1, tuesday - 5, tuesday))))
        assertEquals(listOf(7L, 14, 21, 28, 35), dates(lessons, listOf(TimeOff(1, tuesday, tuesday + 5))))
        assertEquals("time off after the last one makes no difference", emptyList<Long>(), lessons.daysOff(listOf(TimeOff(1, tuesday + 35, tuesday + 40))))
    }

    @Test fun oneBookingIsLeftWhereItIs() {
        val one = lessons.copy(everyWeeks = 0, booking = lessons.booking.copy(date = july.firstDay))
        assertEquals(listOf(july.firstDay), one.bookings(listOf(july)).map { it.date })
        assertEquals(emptyList<Long>(), one.daysOff(listOf(july)))
        val stored = lessons.copy(booking = lessons.booking.copy(id = 4, date = july.firstDay))
        assertEquals("nor is one that is being changed", listOf(july.firstDay), stored.bookings(listOf(july)).map { it.date })
    }

    @Test fun cancelledOnesStillOnAnInvoiceAreFound() {
        fun lesson(id: Long, status: BookingStatus = BookingStatus.CANCELLED) = Booking(id, type = BookingType.LESSON, status = status, clientId = 1, date = july.firstDay + id)
        fun invoice(id: Long, status: DocumentStatus, booking: Long? = null) = Invoice(id, DocumentKind.INVOICE, "INV-000$id", status, IncomeType.LESSONS, 1, booking, 0, 14)
        val data = HarpyData(
            clients = listOf(Client(1, "Tom Whitlam")),
            bookings = listOf(lesson(1), lesson(2, BookingStatus.CONFIRMED), lesson(3), lesson(4), lesson(5)),
            // One for two lessons, one that is paid, and one that was voided with the money kept.
            invoices = listOf(invoice(1, DocumentStatus.SENT), invoice(2, DocumentStatus.SENT, booking = 3), invoice(3, DocumentStatus.VOID, booking = 4)),
            invoiceBookings = listOf(InvoiceBooking(1, 1), InvoiceBooking(1, 2)),
            invoiceLines = (1L..3).map { InvoiceLine(it, it, "Harp lesson", 1, 6_000) }, payments = listOf(Payment(1, 2, 0, 6_000), Payment(2, 3, 0, 6_000)),
        )
        assertEquals(listOf(1L to listOf("INV-0001"), 3L to listOf("INV-0002")), data.stillInvoiced(july, tuesday).map { (booking, invoices) -> booking.id to invoices.map { it.number } })
    }

    @Test fun whatIsBookedInItIsFound() {
        fun booking(id: Long, day: Long, status: BookingStatus = BookingStatus.CONFIRMED, type: BookingType = BookingType.LESSON) = Booking(id, type = type, status = status, date = day, startMinute = 600, endMinute = 645)
        val data = HarpyData(
            timeOff = listOf(july),
            bookings = listOf(
                booking(1, july.firstDay - 1), booking(2, july.firstDay), booking(3, july.lastDay), booking(4, july.lastDay + 1),
                booking(5, july.firstDay + 2, BookingStatus.CANCELLED), booking(6, july.firstDay + 3, BookingStatus.ENQUIRY, BookingType.WEDDING), booking(7, july.firstDay, BookingStatus.COMPLETED),
            ),
        )
        assertEquals(listOf(2L, 3, 6), data.bookingsIn(july, tuesday, 0).map { it.id })
        assertEquals("the weddings are for the harpist to sort out", listOf(2L, 3), data.bookingsIn(july, tuesday, 0).lessons().map { it.id })
        assertEquals("days that have gone aren't", listOf(3L, 6), data.bookingsIn(july, july.firstDay + 1, 0).map { it.id })
        assertEquals("nor are this morning's lessons", listOf(3L, 6), data.bookingsIn(july, july.firstDay, 12 * 60).map { it.id })
        assertEquals("July holidays", data.timeOff.on(july.lastDay)?.name())
        assertNull(data.timeOff.on(july.lastDay + 1))
        assertEquals("Time off", TimeOff(2, 0, 0, " ").name())
        assertEquals("3 July 2027 to 18 July 2027", july.days())
        assertEquals("3 July 2027", july.copy(lastDay = july.firstDay).days())
        assertEquals(listOf(july), listOf(july, TimeOff(2, tuesday - 9, tuesday - 1)).ahead(tuesday))
    }
}
