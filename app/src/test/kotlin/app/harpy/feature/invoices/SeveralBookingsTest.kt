package app.harpy.feature.invoices

import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.FollowUpKind
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.InvoiceBooking
import app.harpy.data.InvoiceLine
import app.harpy.data.ServicePackage
import app.harpy.data.Settings
import app.harpy.data.Student
import app.harpy.domain.summarise
import app.harpy.feature.followups.toFollowUp
import app.harpy.feature.reminders.needsAttention
import app.harpy.feature.tax.gstTurnover
import app.harpy.ui.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SeveralBookingsTest {
    private val today = LocalDate.of(2026, 12, 21).toEpochDay()
    private fun day(month: Int, day: Int) = LocalDate.of(2026, month, day).toEpochDay()
    private fun lesson(id: Long, date: Long, student: Long = 1, client: Long = 1) =
        Booking(id, type = BookingType.LESSON, clientId = client, date = date, startMinute = 16 * 60, endMinute = 16 * 60 + 45, studentId = student)

    /** Tom pays for Isla and Finn, who both come on Thursdays. */
    private val data = HarpyData(
        settings = Settings(),
        clients = listOf(Client(1, "Tom Whitlam"), Client(2, "Harbour View Events")),
        students = listOf(Student(1, 1, "Isla"), Student(2, 1, "Finn")),
        bookings = listOf(
            lesson(1, day(11, 26)), lesson(2, day(12, 3)), lesson(3, day(12, 10)), lesson(4, day(12, 17)),
            lesson(5, day(12, 24)), lesson(6, day(12, 31)), lesson(7, day(12, 17), student = 2),
        ),
    )

    private fun HarpyData.with(form: InvoiceForm, id: Long = 90, status: DocumentStatus = DocumentStatus.SENT) = copy(
        invoices = listOf(form.savedInvoice().copy(id = id, number = "INV-00$id", status = status)) + invoices,
        invoiceLines = invoiceLines + form.savedLines().mapIndexed { i, line -> line.copy(id = id * 100 + i, invoiceId = id, position = i) },
        invoiceBookings = invoiceBookings + form.covers.map { InvoiceBooking(id, it) },
    )

    private fun start(data: HarpyData = this.data, client: Long = 1) = data.newInvoiceForm(quote = false, bookingId = null, clientId = client, today = today, toBill = true)

    @Test fun lessonsThatHaveHappenedShareALineForEachStudent() {
        val form = start()
        assertEquals(listOf(1L, 2L, 3L, 4L, 7L), form.covers.sorted())
        assertEquals(
            listOf("Harp lesson, Isla, 45 min\n26 November, 3, 10 and 17 December 2026" to 4, "Harp lesson, Finn, 45 min\n17 December 2026" to 1),
            form.lines.map { it.description to it.quantity },
        )
        assertEquals(IncomeType.LESSONS, form.invoice.incomeType)
        assertEquals("the price has to be filled in the first time", "Add the price", form.problems().first)
        assertEquals("nor can one line of two go without", "Add the price", form.editLine(form.lines.first().key) { copy(cents = 6_000) }.problems().first)
    }

    @Test fun thePriceComesFromLastTime() {
        val first = data.withBookings(start(), listOf(data.booking(1)!!))
        val billed = data.with(first.editLine(first.lines.single().key) { copy(cents = 6_000) })
        val next = start(billed)
        assertEquals(listOf(2L, 3L, 4L, 7L), next.covers.sorted())
        // Finn's is for a different student, so it is a guess that Harpy leaves alone.
        assertEquals(listOf(6_000L, 0L), next.lines.map { it.cents })
    }

    @Test fun nextTermCanBeInvoicedBeforeTheHolidays() {
        val term = (0..9L).map { lesson(20 + it, LocalDate.of(2027, 2, 4).toEpochDay() + it * 7) }
        val planned = data.copy(bookings = data.bookings + term + lesson(40, LocalDate.of(2027, 4, 29).toEpochDay()))
        assertTrue("to the last week", planned.billable(1, today).map { it.id }.containsAll(term.map { it.id }))
        assertEquals(listOf(listOf(5L, 6L), term.map { it.id }, listOf(40L)), planned.billable(1, today).filter { it.date > today }.byTerm().map { part -> part.map { it.id } })
        assertEquals("fortnightly lessons stay together", 1, (0..5L).map { lesson(it, today + it * 14) }.byTerm().size)
        assertEquals(0, emptyList<Booking>().byTerm().size)
        assertEquals("and two on one day", 1, listOf(lesson(1, today), lesson(2, today, student = 2)).byTerm().size)
    }

    @Test fun hiringOutAHarpIsntALessonAnInvoiceForgotToName() {
        fun billedFor(vararg what: String, quantity: Int = 1) = data.copy(
            invoices = listOf(Invoice(80, clientId = 1, number = "INV-0080", status = DocumentStatus.SENT, issueDate = day(12, 18), dueDate = day(12, 30), incomeType = IncomeType.LESSONS)),
            invoiceLines = what.mapIndexed { i, words -> InvoiceLine(800L + i, 80, words, quantity, 4_000, position = i) },
        )
        assertEquals("the lessons still have to be paid for", 5, billedFor("Harp hire, December", "New strings").lessonsToBill(today).single().lessons.size)
        assertEquals("nor is it what a lesson costs", 0L, start(billedFor("Harp hire", quantity = 3)).lines.first().cents)
        assertTrue("this could be anything", billedFor("December").lessonsToBill(today).isEmpty())
        assertTrue(billedFor("Harp lessons and hire").lessonsToBill(today).isEmpty())
        assertTrue(billedFor("Harp lessons", "Harp hire").lessonsToBill(today).isEmpty())
    }

    @Test fun whatElseWasOnTheirLastInvoiceIsOfferedAgain() {
        val first = data.withBookings(start(), listOf(data.booking(1)!!)).let { it.add(LineForm(0, description = "Harp hire\nNovember", cents = 4_000)).add(LineForm(0, LineKind.DISCOUNT, "Discount", cents = 500)) }
        val billed = data.with(first)
        val next = start(billed)
        assertEquals(listOf("Harp hire\nNovember" to 4_000L), billed.alsoLastTime(next).map { it.description to it.cents })
        assertEquals("and stays in its place", listOf("Harp lesson, Isla, 45 min", "Harp hire", "Harp lesson, Finn, 45 min"), billed.withBookings(first.copy(covers = listOf(1L)), listOf(1L, 2L, 7L).map { billed.booking(it)!! }).lines.filter { it.kind == LineKind.ITEM }.map { it.description.firstLine() })
        assertEquals("once is enough", 0, billed.alsoLastTime(next.add(billed.alsoLastTime(next).single())).size)
        assertEquals("only beside lessons or bookings", 0, billed.alsoLastTime(billed.newInvoiceForm(false, null, 1, today)).size)
        assertEquals("and never on one already saved", 0, billed.alsoLastTime(billed.invoiceFormFor(billed.invoice(90)!!)).size)
    }

    @Test fun aFamilyPaysForTheDriveOnce() {
        val away = data.copy(settings = Settings(travelFeeCentsPerKm = 100), bookings = listOf(lesson(1, today - 7), lesson(2, today - 7, student = 2).copy(startMinute = 16 * 60 + 45, endMinute = 17 * 60 + 30), lesson(3, today - 1)).map { it.copy(venue = "Their place", returnKmTenths = 200) })
        assertEquals("two days of 20 km", listOf("Travel, 40 km" to 4_000L), start(away).lines.filter { it.kind == LineKind.TRAVEL }.map { it.description to it.cents })
    }

    @Test fun thePriceComesFromAnOlderInvoiceForSeveralLessonsOrThePriceList() {
        val old = Invoice(1, DocumentKind.INVOICE, "INV-0001", DocumentStatus.SENT, IncomeType.LESSONS, 1, null, day(11, 1), day(11, 15))
        fun priced(vararg lines: InvoiceLine) = start(data.copy(invoices = listOf(old), invoiceLines = lines.toList())).lines.first().cents
        assertEquals(5_500L, priced(InvoiceLine(1, 1, "45 minute lesson", 4, 5_500)))
        assertEquals("one line for the month doesn't say what a lesson costs", 0L, priced(InvoiceLine(1, 1, "October lessons", 1, 22_000)))
        val list = listOf(ServicePackage(1, "Ceremony", "", 65_000), ServicePackage(2, "45 minute lesson", "", 7_000))
        assertEquals(7_000L, start(data.copy(packages = list)).lines.first().cents)
        assertEquals("two prices for lessons could be either", 0L, start(data.copy(packages = list + ServicePackage(3, "Lesson, 1 hour", "", 9_000))).lines.first().cents)
    }

    @Test fun whatIsWaitingIsCountedApart() {
        fun lessons(vararg ids: Long) = ids.map { data.booking(it)!! }
        assertEquals("2 lessons aren't on an invoice yet", waitingToBill(lessons(1, 2), lessons(5, 6), lessons(1, 2, 5, 6)))
        assertEquals("only the ones ahead", "2 lessons aren't on an invoice yet, all still to come", waitingToBill(emptyList(), lessons(5, 6), lessons(1, 2, 5, 6)))
        assertEquals("1 lesson isn't on an invoice yet, still to come", waitingToBill(emptyList(), lessons(5), lessons(5)))
        assertEquals("2 lessons from before your last invoice", waitingToBill(emptyList(), emptyList(), lessons(1, 2)))
    }

    @Test fun changingTheLessonsKeepsThePriceAndTheWords() {
        val form = start().let { form -> form.editLine(form.lines.first().key) { copy(description = description.replace("Harp lesson, Isla, 45 min", "Isla's lessons") + "\nThanks for a great term", cents = 6_000) } }
        val more = data.withBookings(form, listOf(1L, 2L, 5L).map { data.booking(it)!! })
        assertEquals("Isla's lessons\n26 November, 3 and 24 December 2026\nThanks for a great term", more.lines.single().description)
        assertEquals(3 to 6_000L, more.lines.single().let { it.quantity to it.cents })
        assertEquals(listOf(1L, 2L, 5L), more.covers)

        val none = data.withBookings(more, emptyList())
        assertTrue(none.covers.isEmpty() && none.lines.single().isBlank)
    }

    /** Four Friday evenings that Harbour View has asked about, and one it has already said yes to. */
    private val evenings = data.copy(
        bookings = data.bookings + (0..4).map { i ->
            Booking(20L + i, "Lobby music", BookingType.EVENT, if (i == 0) BookingStatus.CONFIRMED else BookingStatus.ENQUIRY, 2, today + 11 + 7 * i, 1080, 1200, venue = "Harbour View Hotel", seriesId = 5)
        },
    )
    private fun HarpyData.quote(booking: Long? = null, client: Long? = null) = newInvoiceForm(quote = true, bookingId = booking, clientId = client, today = today)

    @Test fun aQuoteForAnEnquiryIsForTheWholeRun() {
        val form = evenings.quote(booking = 22)
        assertEquals(listOf(21L, 22L, 23L, 24L), form.covers)
        assertEquals("Lobby music, 2 hr\n8, 15, 22 and 29 January 2027" to 4, form.lines.single().let { it.description to it.quantity })
        assertEquals("they have to answer before the first evening", today + 18, form.invoice.dueDate)
        assertEquals(IncomeType.EVENTS to 2L, form.invoice.incomeType to form.invoice.clientId)

        assertEquals("one they've confirmed is quoted for alone", listOf(20L), evenings.quote(booking = 20).covers)
        assertEquals("a client starts with none", emptyList<Long>(), evenings.quote(client = 2).covers)
        assertEquals(listOf(20L, 21L, 22L, 23L, 24L), evenings.quotable(2, today).map { it.id })
        assertEquals("lessons already taught aren't quoted for", listOf(5L, 6L), evenings.quotable(1, today).map { it.id })

        val single = evenings.copy(bookings = evenings.bookings.map { if (it.id == 22L) it.copy(seriesId = null) else it }).quote(booking = 22)
        assertEquals(22L to emptyList<Long>(), single.invoice.bookingId to single.covers)
    }

    @Test fun aPriceListItemPricesTheEvenings() {
        val priced = evenings.quote(booking = 22).add(Price(ServicePackage(1, "Two hours of background music", "Harp and amplifier", 40_000), null, 40_000))
        val line = priced.lines.single()
        assertEquals("Lobby music, 2 hr\n8, 15, 22 and 29 January 2027\nTwo hours of background music\nHarp and amplifier" to 160_000L, line.description to line.totalCents)
        val fewer = evenings.withBookings(priced, listOf(21L, 22L).map { evenings.booking(it)!! })
        assertEquals("Lobby music, 2 hr\n8 and 15 January 2027\nTwo hours of background music\nHarp and amplifier" to 80_000L, fewer.lines.single().let { it.description to it.totalCents })
        assertEquals("the next item gets a line of its own", 2, priced.add(Price(ServicePackage(2, "Extra hour", "", 15_000), null, 15_000)).lines.size)
    }

    @Test fun aQuoteForSeveralIsFollowedUpAndCounted() {
        val form = evenings.quote(booking = 22).add(Price(ServicePackage(1, "Two hours", "", 40_000), null, 40_000)).edit { copy(issueDate = today - 8) }
        val sent = evenings.with(form)
        val item = sent.toFollowUp(today).single()
        assertEquals("instead of asking about the enquiry", FollowUpKind.QUOTE to 90L, item.kind to item.recordId)
        assertTrue(item.message, "my quote for 4 bookings. It's valid until 8 January 2027." in item.message)
        assertTrue("Here is my quote for 4 bookings, for $1,600.00." in sent.coverMessage(sent.invoice(90)!!, today))
        val off = sent.copy(bookings = sent.bookings.map { if (it.seriesId == 5L) it.copy(status = BookingStatus.CANCELLED) else it })
        assertTrue(off.toFollowUp(today).isEmpty())

        assertEquals("nothing is sold until they say yes", 0L, sent.gstTurnover(today)!!.bookedCents)
        val accepted = evenings.with(form, status = DocumentStatus.ACCEPTED)
        assertEquals(160_000L, accepted.gstTurnover(today)!!.bookedCents)
        val billed = accepted.copy(invoices = accepted.invoices + form.savedInvoice().copy(id = 91, kind = DocumentKind.INVOICE, number = "INV-0091", status = DocumentStatus.SENT, quoteId = 90), invoiceLines = accepted.invoiceLines + form.savedLines().map { it.copy(id = 9_100, invoiceId = 91) })
        assertEquals("the invoice takes its place", 160_000L, billed.gstTurnover(today)!!.bookedCents)
    }

    @Test fun aDepositForSeveralHoldsThemUntilTheFirst() {
        val quote = evenings.quote(booking = 22).add(Price(ServicePackage(1, "Two hours", "", 40_000), null, 40_000)).copy(asksDeposit = true).edit { copy(depositCents = 50_000) }
        val sent = evenings.with(quote)
        fun HarpyData.dates() = invoiceFromQuote(invoice(90)!!, today).invoice.let { it.depositDueDate to it.dueDate }
        assertEquals("deposit in two weeks, and the rest on the first evening", today + 14 to today + 18, sent.dates())
        val firstOff = sent.copy(bookings = sent.bookings.map { if (it.id == 21L) it.copy(status = BookingStatus.CANCELLED) else it })
        assertEquals(today + 14 to today + 25, firstOff.dates())

        // The same goes for an invoice made without a quote, whichever is chosen first.
        val confirmed = evenings.copy(bookings = evenings.bookings.map { it.copy(status = BookingStatus.CONFIRMED) })
        val chosen = confirmed.bookings.filter { it.seriesId == 5L && it.id != 20L }
        val blank = confirmed.newInvoiceForm(quote = false, bookingId = null, clientId = 2, today = today)
        val after = confirmed.withDeposit(confirmed.withBookings(blank, chosen), true)
        val before = confirmed.withBookings(confirmed.withDeposit(blank, true), chosen)
        assertEquals(listOf(today + 14 to today + 18, today + 14 to today + 18), listOf(after, before).map { it.invoice.depositDueDate to it.invoice.dueDate })
    }

    @Test fun aSavedInvoiceStillKnowsItsLines() {
        val form = start().let { form -> form.copy(lines = form.lines.map { it.copy(cents = 6_000) }).add(LineForm(0, description = "Sheet music", cents = 1_500)) }
        val stored = data.with(form)
        val opened = stored.invoiceFormFor(stored.invoice(90)!!)
        assertEquals(form.covers.sorted(), opened.covers.sorted())
        val changed = stored.withBookings(opened, listOf(stored.booking(7)!!))
        assertEquals("in the order they were", listOf("Harp lesson, Finn, 45 min\n17 December 2026" to 1, "Sheet music" to 1), changed.lines.map { it.description to it.quantity })
        assertEquals("its own lessons can stay on it", 7, stored.billable(1, today, invoiceId = 90).size)
        assertEquals(listOf(5L, 6L), stored.billable(1, today).map { it.id })
    }

    @Test fun anInvoiceMadeFromOneLessonCanTakeMore() {
        val old = Invoice(1, DocumentKind.INVOICE, "INV-0001", DocumentStatus.SENT, IncomeType.LESSONS, 1, 2, day(12, 4), day(12, 18))
        val stored = data.copy(invoices = listOf(old), invoiceLines = listOf(InvoiceLine(1, 1, "Isla's lesson", 1, 5_500)))
        val form = stored.invoiceFormFor(old)
        assertEquals(listOf(2L) to null, form.covers to form.invoice.bookingId)
        val more = stored.withBookings(form, listOf(2L, 3L).map { stored.booking(it)!! })
        assertEquals("one line, not a second one beside it", Triple("Isla's lesson\n3 and 10 December 2026", 2, 5_500L), more.lines.single().let { Triple(it.description, it.quantity, it.cents) })
    }

    @Test fun linesWrittenByHandStayAndOnlyNewLessonsAreAdded() {
        val form = start().let { it.copy(covers = listOf(1L, 2L), lines = listOf(LineForm(1, description = "Term 4 for Isla", cents = 12_000), LineForm(2, description = "Sheet music", cents = 1_500))) }
        val stored = data.with(form)
        val opened = stored.invoiceFormFor(stored.invoice(90)!!)
        val more = stored.withBookings(opened, listOf(1L, 2L, 3L).map { stored.booking(it)!! })
        assertEquals(listOf("Term 4 for Isla" to 1, "Sheet music" to 1, "Harp lesson, Isla, 45 min\n10 December 2026" to 1), more.lines.map { it.description to it.quantity })
    }

    @Test fun lessonsAndOtherWorkStartOnSeparateInvoices() {
        val both = data.copy(bookings = data.bookings + Booking(30, "", BookingType.WEDDING, clientId = 1, date = day(12, 12)))
        assertTrue(30L !in start(both).covers && start(both).covers.size == 5)
        assertTrue("it can still be ticked", both.billable(1, today).any { it.id == 30L })
    }

    @Test fun takingALineOffLetsGoOfItsLessons() {
        val form = start()
        val without = data.withoutLine(form, form.lines.first())
        assertEquals(listOf(7L), without.covers)
        assertEquals(1, without.lines.size)
    }

    @Test fun somebodyElseCanPayForThemEveryMonth() {
        val paying = data.copy(clients = data.clients + Client(9, "Plan manager"))
        val changed = paying.withClient(start(paying), 9)
        assertEquals(start(paying).covers, changed.covers)
        assertEquals(start(paying).lines, changed.lines)
        assertEquals(IncomeType.LESSONS, changed.invoice.incomeType)
        assertTrue("nothing of their own to start with", start(paying, client = 9).covers.isEmpty())

        val first = changed.covers.first()
        val after = paying.copy(
            invoices = paying.invoices + changed.savedInvoice().copy(id = 90, number = "INV-0090", status = DocumentStatus.SENT),
            invoiceBookings = paying.invoiceBookings + InvoiceBooking(90, first),
        )
        assertEquals(listOf(1L), after.paysFor(9))
        assertEquals("the next one starts with the rest", changed.covers - first, start(after, client = 9).covers)
        assertEquals(9L, start(after, client = 9).invoice.clientId)
    }

    @Test fun travelIsAddedUpAndFollowsTheChoice() {
        val driven = data.copy(settings = Settings(travelFeeCentsPerKm = 100), bookings = data.bookings.map { it.copy(returnKmTenths = 100) })
        val form = start(driven)
        assertEquals("two of the five were in a row", "Travel, 40 km" to 4_000L, form.lines.last().let { it.description to it.cents })
        val fewer = driven.withBookings(form, listOf(driven.booking(1)!!))
        assertEquals("Travel, 10 km", fewer.lines.last().description)
        assertEquals(2, fewer.lines.size)
        val own = driven.withBookings(form.editLine(form.lines.last().key) { copy(cents = 2_000) }, listOf(driven.booking(1)!!))
        val off = form.copy(lines = form.lines.filter { it.kind != LineKind.TRAVEL })
        assertEquals("one that was taken off stays off", 0, driven.withBookings(off, listOf(driven.booking(1)!!)).lines.count { it.kind == LineKind.TRAVEL })
        val near = driven.copy(bookings = driven.bookings.map { if (it.id == 1L) it.copy(returnKmTenths = 0) else it })
        assertEquals("the first one that needs a drive brings it", "Travel, 10 km", near.withBookings(near.withBookings(form, listOf(near.booking(1)!!)), listOf(1L, 2L).map { near.booking(it)!! }).lines.last().description)
        assertEquals("a fee the harpist chose stays", 2_000L, own.lines.single { it.kind == LineKind.TRAVEL }.cents)
    }

    @Test fun startingFromALessonFillsItIn() {
        val form = data.newInvoiceForm(false, bookingId = 2, clientId = 1, today = today)
        assertEquals("Harp lesson, Isla, 45 min\n3 December 2026", form.lines.single().description)
        assertEquals(listOf(2L), form.covers)
        assertEquals(null, form.invoice.bookingId)
    }

    @Test fun onlyWhatCouldBeChargedForIsOffered() {
        val changed = data.copy(
            bookings = data.bookings.map {
                when (it.id) {
                    1L -> it.copy(status = BookingStatus.CANCELLED)
                    2L -> it.copy(noCharge = true)
                    3L -> it.copy(status = BookingStatus.ENQUIRY)
                    else -> it
                }
            },
        )
        assertEquals(setOf(4L, 7L), changed.toBillNow(1, today).map { it.id }.toSet())
        val void = data.with(start(), status = DocumentStatus.VOID)
        assertEquals("a void invoice asks for nothing", 5, void.toBillNow(1, today).size)
        val quoted = data.with(start().edit { copy(kind = DocumentKind.QUOTE) })
        assertEquals(5, quoted.toBillNow(1, today).size)
    }

    @Test fun lessonsBeforeAnOlderInvoiceWereProbablyOnIt() {
        val old = Invoice(1, DocumentKind.INVOICE, "INV-0001", DocumentStatus.SENT, IncomeType.LESSONS, 1, null, day(12, 5), day(12, 19))
        val billed = data.copy(invoices = listOf(old))
        assertEquals(setOf(3L, 4L, 7L), billed.toBillNow(1, today).map { it.id }.toSet())
        assertEquals("the rest can still be ticked", 7, billed.billable(1, today).size)
    }

    @Test fun remindsOnceLessonsHaveWaitedOrStopped() {
        // The oldest is under four weeks old and another is booked for this week.
        assertTrue(data.lessonsWaiting(today).isEmpty())
        assertEquals("four weeks later", 1, data.lessonsWaiting(day(12, 24)).size)
        val finished = data.copy(bookings = data.bookings.filter { it.date <= today })
        assertEquals(5, finished.lessonsWaiting(today).single().lessons.size)

        val line = finished.needsAttention(today, 9 * 60).single { "invoice" in it.title }
        assertEquals("5 lessons to invoice for Tom Whitlam", line.title)
        assertEquals("26 November, 3, 10 and 17 December 2026", line.detail)
        assertEquals(Routes.editInvoice(clientId = 1, toBill = true), line.route)

        val two = finished.copy(bookings = finished.bookings + lesson(8, day(12, 18), student = 0, client = 2))
        assertEquals("6 lessons to invoice", two.needsAttention(today, 9 * 60).single { "invoice" in it.title }.title)
    }

    @Test fun repeatedJobsForOneClientGoTogether() {
        fun residency(id: Long, date: Long) = Booking(id, "High tea", BookingType.EVENT, clientId = 2, date = date, startMinute = 14 * 60, endMinute = 16 * 60)
        val form = start(data.copy(bookings = listOf(residency(1, day(12, 6)), residency(2, day(12, 13)), residency(3, day(12, 27)))), client = 2)
        assertEquals("High tea, 2 hr\n6 and 13 December 2026" to 2, form.lines.single().let { it.description to it.quantity })
        assertEquals(IncomeType.EVENTS, form.invoice.incomeType)
    }

    @Test fun datesReadAsASentence() {
        fun on(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day).toEpochDay()
        assertEquals("3 December 2026", listOf(on(2026, 12, 3)).asDates())
        assertEquals("3, 10 and 17 December 2026", listOf(on(2026, 12, 17), on(2026, 12, 3), on(2026, 12, 10), on(2026, 12, 3)).asDates())
        assertEquals("28 November, 5 December 2026, 9 and 16 January 2027", listOf(on(2026, 11, 28), on(2026, 12, 5), on(2027, 1, 9), on(2027, 1, 16)).asDates())
    }

    @Test fun theMessageSaysHowManyLessons() {
        val billed = data.with(start())
        assertTrue(billed.coverMessage(billed.invoice(90)!!, today).contains("Here is invoice INV-0090 for 5 harp lessons."))
        assertTrue(billed.invoicesCovering(3).single().id == 90L)
        assertTrue(billed.matches(billed.summarise(billed.invoice(90)!!, today), "isla"))
    }

    @Test fun messagesUseWhatTheClientIsCalled() {
        assertEquals("Hi Mia Hart,", greeting(Client(name = "Mia Hart ")))
        assertEquals("Hi Mia,", greeting(Client(name = "Mia Hart", greetingName = " Mia ")))
        assertEquals("Hi,", greeting(null))
        val sample = SampleData.create(today).let { d -> d.copy(clients = d.clients.map { it.copy(greetingName = "Pri") }) }
        val invoice = sample.invoice(1)!!
        assertTrue(sample.coverMessage(invoice, today).startsWith("Hi Pri,\n"))
    }
}
