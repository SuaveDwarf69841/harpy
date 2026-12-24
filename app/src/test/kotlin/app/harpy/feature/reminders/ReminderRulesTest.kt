package app.harpy.feature.reminders

import app.harpy.data.*
import app.harpy.ui.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderRulesTest {
    private val today = LocalDate.of(2026, 12, 24).toEpochDay() // a Thursday
    private val fivePm = 17 * 60

    private fun gig(id: Long, date: Long, start: Int = 15 * 60, travel: Int = 45, setup: Int = 45, status: BookingStatus = BookingStatus.CONFIRMED, type: BookingType = BookingType.WEDDING) =
        Booking(id, "Gig $id", type, status, 1, date, start, (start + 120) % 1440, travel, setup, "Hall")

    private fun list(bookingId: Long, packed: Int, total: Int) =
        List(total) { PackingItem(bookingId * 100 + it, bookingId, "Item $it", it < packed, it) }

    private fun data(bookings: List<Booking> = emptyList(), packing: List<PackingItem> = emptyList(), invoices: List<Invoice> = emptyList(), payments: List<Payment> = emptyList()) = HarpyData(
        clients = listOf(Client(1, "Priya Nair")), bookings = bookings, packing = packing, invoices = invoices, payments = payments,
        invoiceLines = invoices.map { InvoiceLine(it.id, it.id, "Playing", 1, 50_000) },
        // Every gig here is a wedding a few days away, which FollowUpsTest covers.
        settings = Settings(followDetails = false),
    )

    private fun invoice(id: Long, due: Long, status: DocumentStatus = DocumentStatus.SENT, kind: DocumentKind = DocumentKind.INVOICE, bookingId: Long? = null) =
        Invoice(id, kind, "INV-%04d".format(id), status, clientId = 1, bookingId = bookingId, issueDate = today - 60, dueDate = due)

    // Packing

    @Test fun packingIsRaisedForTomorrowAndIsUrgentToday() {
        val both = data(listOf(gig(1, today + 1), gig(2, today, start = 20 * 60)), list(1, 1, 4) + list(2, 0, 4)).needsAttention(today, fivePm)
        assertEquals(
            listOf(
                Attention("Pack for Gig 2", "Nothing packed yet. Leave today at 6:30 pm.", "packing/2", urgent = true),
                Attention("Pack for Gig 1", "1 of 4 packed. Leave tomorrow at 1:30 pm.", "packing/1"),
            ),
            both,
        )
    }

    @Test fun packingIsNotRaisedOnceItCannotHelp() {
        fun raised(booking: Booking, packed: Int = 0, total: Int = 4) = data(listOf(booking), list(1, packed, total)).needsAttention(today, fivePm).isNotEmpty()
        assertTrue(raised(gig(1, today + 1)))
        assertEquals("everything packed", false, raised(gig(1, today + 1), packed = 4))
        assertEquals("nothing on the list", false, raised(gig(1, today + 1), total = 0))
        assertEquals("already left", false, raised(gig(1, today, start = 18 * 60)))
        assertEquals("two days away", false, raised(gig(1, today + 2)))
        assertEquals("only an enquiry", false, raised(gig(1, today + 1, status = BookingStatus.ENQUIRY)))
        assertEquals("cancelled", false, raised(gig(1, today + 1, status = BookingStatus.CANCELLED)))
        assertEquals("completed", false, raised(gig(1, today + 1, status = BookingStatus.COMPLETED)))
        assertEquals("lesson at home", false, raised(gig(1, today + 1, travel = 0, setup = 0, type = BookingType.LESSON)))
        assertTrue("lesson away from home", raised(gig(1, today + 1, type = BookingType.LESSON)))
    }

    @Test fun aGigAfterMidnightCountsFromWhenToLeave() {
        val late = data(listOf(gig(1, today + 2, start = 15)), list(1, 0, 1))
        assertEquals("Nothing packed yet. Leave tomorrow at 10:45 pm.", late.needsAttention(today, fivePm).single().detail)
        assertEquals("Sat 26 Dec. Leave tomorrow at 10:45 pm, starts at 12:15 am.", late.dailyNotices(today, fivePm).single().lines.first())
    }

    @Test fun usualItemsMissingIgnoresCapitalsAndBlankLines() {
        val data = data(listOf(gig(1, today)), listOf(PackingItem(1, 1, "stool "))).copy(settings = Settings(packingTemplate = "Stool\n\n Tuning key \n"))
        assertEquals(listOf("Tuning key"), data.usualItemsMissing(1))
    }

    // Payments

    @Test fun paymentsAreRaisedWhenLateOrNearlyDue() {
        val list = data(invoices = listOf(invoice(1, today + 3), invoice(2, today - 6), invoice(3, today + 4), invoice(4, today))).needsAttention(today, fivePm)
        assertEquals(
            listOf(
                Attention("Priya Nair owes $500.00", "INV-0002 was due Fri 18 Dec", "invoice/2", urgent = true),
                Attention("Priya Nair owes $500.00", "INV-0004 is due today", "invoice/4"),
                Attention("Priya Nair owes $500.00", "INV-0001 is due Sun 27 Dec", "invoice/1"),
            ),
            list,
        )
    }

    @Test fun onlySentInvoicesWithMoneyOwingAreRaised() {
        val late = today - 1
        val quiet = data(
            invoices = listOf(invoice(1, late, DocumentStatus.DRAFT), invoice(2, late, DocumentStatus.VOID), invoice(3, late, kind = DocumentKind.QUOTE), invoice(4, late)),
            payments = listOf(Payment(1, 4, late, 50_000)),
        )
        assertEquals(emptyList<Attention>(), quiet.needsAttention(today, fivePm))
        assertEquals(emptyList<Notice>(), quiet.dailyNotices(today, fivePm))
    }

    @Test fun lateDepositsSaySo() {
        val withDeposit = invoice(1, today + 60).copy(depositCents = 20_000, depositDueDate = today - 1)
        val part = data(invoices = listOf(withDeposit), payments = listOf(Payment(1, 1, today - 5, 5_000)))
        assertEquals(Attention("Priya Nair owes a $150.00 deposit", "INV-0001 was due Wed 23 Dec", "invoice/1", urgent = true), part.needsAttention(today, fivePm).single())
    }

    @Test fun aLongListOfPaymentsIsCutShort() {
        fun late(count: Int) = data(invoices = List(count) { invoice(it + 1L, today - 20 + it) }).needsAttention(today, fivePm)
        assertEquals(4, late(4).size)
        assertEquals(4, late(6).size)
        assertEquals(Attention("3 more payments due", "$1,500.00 altogether", "money", urgent = true), late(6).last())
    }

    @Test fun mostPressingComesFirst() {
        val everything = data(
            listOf(gig(1, today + 1), gig(2, today, start = 20 * 60)), list(1, 0, 2) + list(2, 0, 2), listOf(invoice(1, today + 1), invoice(2, today - 1)),
        )
        assertEquals(listOf("packing/2", "invoice/2", "packing/1", "invoice/1"), everything.needsAttention(today, fivePm).map { it.route })
        assertEquals(emptyList<Attention>(), HarpyData().needsAttention(today, fivePm))
    }

    // The daily notification

    @Test fun aBookingNoticeHasEverythingForTomorrow() {
        val data = data(listOf(gig(1, today + 1)), list(1, 1, 4), listOf(invoice(1, today + 1, bookingId = 1)), listOf(Payment(1, 1, today - 20, 20_000)))
        assertEquals(
            Notice(
                "Gig 1", listOf("Tomorrow, Fri 25 Dec. Leave at 1:30 pm, starts at 3:00 pm.", "Hall", "1 of 4 packed.", "$300.00 still to be paid."),
                "booking/1", "packing/1",
            ),
            data.dailyNotices(today, fivePm).single(),
        )
    }

    @Test fun enquiriesAndLessonsAtHomeAreSimpler() {
        val notices = data(
            listOf(
                gig(1, today + 1, status = BookingStatus.ENQUIRY),
                gig(2, today + 1, start = 16 * 60, travel = 0, setup = 0, type = BookingType.LESSON).copy(venue = ""),
            ),
            list(1, 0, 4) + list(2, 0, 4),
        ).dailyNotices(today, fivePm)
        assertEquals("Still an enquiry, not confirmed.", notices[0].lines.last())
        assertNull(notices[0].packingRoute)
        assertEquals(listOf("Tomorrow, Fri 25 Dec. Starts at 4:00 pm."), notices[1].lines)
    }

    @Test fun latePaymentsAreMentionedTheNextDayAndThenOnMondays() {
        val data = data(invoices = listOf(invoice(1, today - 1)))
        assertEquals(Notice("Priya Nair owes $500.00", listOf("INV-0001 was due Wed 23 Dec."), "invoice/1"), data.dailyNotices(today, fivePm).single())
        assertEquals(listOf(4L), (1L..7L).filter { data.dailyNotices(today + it, fivePm).isNotEmpty() }) // Monday 28 December
    }

    @Test fun severalLatePaymentsShareOneNotice() {
        val notice = data(invoices = listOf(invoice(1, today - 1), invoice(2, today - 9), invoice(3, today + 1))).dailyNotices(today, fivePm).single()
        assertEquals("2 payments are late", notice.title)
        assertEquals("$1,000.00 altogether", notice.lines.first())
        assertEquals("money", notice.route)
    }

    @Test fun aTeachingDayIsOneNotice() {
        fun lesson(id: Long, start: Int, date: Long = today + 1) = gig(id, date, start, 0, 0, type = BookingType.LESSON).copy(endMinute = start + 45)
        val notice = data(listOf(lesson(1, 960), lesson(2, 1020), lesson(3, 930))).dailyNotices(today, fivePm).single()
        assertEquals("3 lessons", notice.title)
        assertEquals("Tomorrow, Fri 25 Dec. From 3:30 pm to 5:45 pm.", notice.lines.first())
        assertEquals(listOf("3:30 pm  Gig 3", "4:00 pm  Gig 1", "5:00 pm  Gig 2"), notice.lines.drop(1))
        assertEquals("calendar", notice.route)
        assertEquals(2, data(listOf(lesson(1, 960), gig(2, today + 1))).dailyNotices(today, fivePm).size)
    }

    // Harps

    private val harp = Equipment(1, EquipmentKind.HARP, "Celtic harp")
    private val job = CareJob(1, 1, "Regulation", everyMonths = 12, countFrom = today - 365)
    private fun care(job: CareJob) = HarpyData(equipment = listOf(harp), careJobs = listOf(job))

    @Test fun dueCareIsRaisedButNeverUrgent() {
        assertEquals(Attention("Regulation for Celtic harp", "Due today", "harp/1"), care(job).needsAttention(today, fivePm).single())
        assertEquals("Was due yesterday", care(job).needsAttention(today + 1, fivePm).single().detail)
        assertEquals(emptyList<Attention>(), care(job).needsAttention(today - 29, fivePm))
        assertEquals(emptyList<Attention>(), care(job.copy(bookedFor = today + 40)).needsAttention(today, fivePm))
        assertEquals(
            Attention("Did the visit for Celtic harp go ahead?", "Regulation was booked for yesterday", "harp/1"),
            care(job.copy(bookedFor = today - 1)).needsAttention(today, fivePm).single(),
        )
        assertEquals("a sold harp", emptyList<Attention>(), care(job).copy(equipment = listOf(harp.copy(soldDate = today))).needsAttention(today, fivePm))
    }

    @Test fun careIsMentionedInTimeToBookAndThenMonthly() {
        val days = (-60L..60L).filter { care(job).dailyNotices(today + it, fivePm).isNotEmpty() }.map { LocalDate.ofEpochDay(today + it).toString() }
        assertEquals(listOf("2026-11-26", "2026-12-24", "2027-01-04", "2027-02-01"), days)
        val visit = care(job.copy(bookedFor = today + 1)).dailyNotices(today, fivePm).single()
        assertEquals(listOf("The visit is tomorrow, Fri 25 Dec."), visit.lines)
    }

    // Loose ends

    @Test fun finishedGigsWithoutAnInvoiceAreRaisedForAFortnight() {
        fun raised(booking: Booking, vararg invoices: Invoice) = data(listOf(booking), invoices = invoices.toList()).needsAttention(today, fivePm).filter { it.title.startsWith("No invoice") }
        assertEquals(listOf(Attention("No invoice yet for Gig 1", "Played yesterday", "editInvoice/0?quote=0&booking=1&client=1")), raised(gig(1, today - 1)))
        assertEquals(1, raised(gig(1, today - 14)).size)
        assertEquals(0, raised(gig(1, today - 15)).size)
        assertEquals(0, raised(gig(1, today)).size)
        assertEquals(0, raised(gig(1, today - 1, type = BookingType.LESSON)).size)
        assertEquals(0, raised(gig(1, today - 1, status = BookingStatus.CANCELLED)).size)
        assertEquals(0, raised(gig(1, today - 1), invoice(1, today + 9, DocumentStatus.DRAFT, bookingId = 1)).size)
        assertEquals("a quote or a void invoice isn't enough", 1, raised(gig(1, today - 1), invoice(1, today + 9, DocumentStatus.VOID, bookingId = 1), invoice(2, today + 9, kind = DocumentKind.QUOTE, bookingId = 1)).size)
    }

    @Test fun quotesAboutToExpireAreRaised() {
        fun raised(due: Long, status: DocumentStatus = DocumentStatus.SENT) = data(invoices = listOf(invoice(1, due, status, DocumentKind.QUOTE))).needsAttention(today, fivePm)
        assertEquals(Attention("INV-0001 for Priya Nair is about to expire", "Last day is tomorrow", "invoice/1"), raised(today + 1).single())
        assertEquals(0, (raised(today + 4) + raised(today - 1) + raised(today, DocumentStatus.ACCEPTED)).count { "expire" in it.title })
    }

    // Time to leave

    private fun at(day: Long, hour: Int, minute: Int = 0) = day * 1440 + hour * 60 + minute

    @Test fun theNextLeaveAlertIsAnHourBeforeLeaving() {
        val data = data(listOf(gig(1, today + 1), gig(2, today + 3), gig(3, today, status = BookingStatus.ENQUIRY), gig(4, today, travel = 0, type = BookingType.LESSON)))
        assertEquals(at(today + 1, 12, 30), data.nextLeaveAlert(at(today, 9)))
        assertEquals("once it has gone off, the one after", at(today + 3, 12, 30), data.nextLeaveAlert(at(today + 1, 12, 30)))
        assertNull(data.nextLeaveAlert(at(today + 3, 12, 30)))
        assertNull(data.copy(settings = Settings(leaveAlertMinutes = 0)).nextLeaveAlert(at(today, 9)))
        assertEquals(at(today + 1, 11, 30), data.copy(settings = Settings(leaveAlertMinutes = 120)).nextLeaveAlert(at(today, 9)))
    }

    @Test fun aLeaveAlertSaysWhereAndWhen() {
        val data = data(listOf(gig(1, today).copy(address = "1 Example Street", accessNotes = "Ramp at the back.")), list(1, 1, 4))
        val (leave, notice) = data.leaveNotices(at(today, 12, 30)).single()
        assertEquals(at(today, 13, 30), leave)
        assertEquals(
            Notice(
                "Leave at 1:30 pm", listOf("Gig 1, Hall", "Starts at 3:00 pm, 45 min away.", "Ramp at the back.", "1 of 4 packed."),
                "booking/1", "packing/1", "Hall, 1 Example Street",
            ),
            notice,
        )
        assertEquals("too early", 0, data.leaveNotices(at(today, 12, 29)).size)
        assertEquals("too late", 0, data.leaveNotices(at(today, 13, 30)).size)
    }

    // When it runs

    @Test fun nextReminderIsLaterTodayOrTomorrow() {
        val zone = ZoneId.of("Australia/Perth")
        val now = ZonedDateTime.of(2026, 12, 24, 16, 59, 0, 0, zone)
        assertEquals(now.plusMinutes(1), nextReminder(now, fivePm))
        assertEquals(now.plusMinutes(1).plusDays(1), nextReminder(now.plusMinutes(1), fivePm))
    }

    @Test fun nextReminderKeepsClockTimeWhenDaylightSavingStarts() {
        val before = ZonedDateTime.of(2026, 10, 3, 17, 0, 0, 0, ZoneId.of("Australia/Sydney"))
        val next = nextReminder(before, fivePm)
        assertEquals(17, next.hour)
        assertEquals(23 * 3600L, next.toEpochSecond() - before.toEpochSecond())
    }

    @Test fun homeWarnsAboutTheGstLimit() {
        fun rows(cents: Long, registered: Boolean = false) = HarpyData(
            clients = listOf(Client(1, "A")), settings = Settings(gstRegistered = registered),
            invoices = listOf(Invoice(1, status = DocumentStatus.SENT, clientId = 1, issueDate = 20_800, dueDate = 20_900)),
            invoiceLines = listOf(InvoiceLine(1, 1, "a", 1, cents)),
        ).needsAttention(20_800, 0).filter { it.route == Routes.TAX }
        assertEquals(0, rows(5_999_999).size)
        assertEquals(listOf(false), rows(6_000_000).map { it.urgent })
        assertEquals(listOf(true), rows(7_500_000).map { it.urgent })
        assertEquals(0, rows(7_500_000, registered = true).size)
    }

    @Test fun activityStatementIsRaisedUntilItIsDue() {
        fun rows(month: Int, day: Int, registered: Boolean = true) =
            data().copy(
                settings = Settings(gstRegistered = registered),
                expenses = listOf(Expense(date = LocalDate.of(2026, 8, 3).toEpochDay(), supplier = "Strings", amountCents = 11_000, gstCents = 1_000)),
            ).needsAttention(LocalDate.of(2026, month, day).toEpochDay(), 0)
        assertEquals(listOf(Attention("Activity statement due today", "GST for July to September 2026", Routes.TAX)), rows(10, 28))
        assertEquals(1, rows(10, 1).size)
        assertEquals(0, rows(9, 30).size)
        assertEquals(0, rows(10, 29).size)
        assertEquals(0, rows(10, 28, registered = false).size)
    }
}
