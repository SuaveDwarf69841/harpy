package app.harpy.feature.invoices

import app.harpy.data.*
import app.harpy.domain.AmountDue
import app.harpy.domain.summarise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BillingTest {
    private val today = LocalDate.of(2026, 12, 1).toEpochDay()
    private val wedding = Booking(7, "", BookingType.WEDDING, BookingStatus.ENQUIRY, 1, today + 60, venue = "Old Mill", returnKmTenths = 624)
    private val lesson = Booking(8, "", BookingType.LESSON, clientId = 2, date = today + 3)
    private val data = HarpyData(
        settings = Settings(businessName = "Willow Harp", abn = "51 824 753 556", paymentDetails = "BSB 000-000", travelFeeCentsPerKm = 150, paymentTermDays = 14),
        clients = listOf(Client(1, "Priya", email = "priya@example.com"), Client(2, "Tom")),
        bookings = listOf(wedding, lesson),
        packages = listOf(ServicePackage(1, "Ceremony", "Up to 1 hour", 65_000)),
    )
    private val travel = LineForm(0, LineKind.TRAVEL, "Travel, 62.4 km", 1, 9_360)

    @Test fun travelRoundsToTheNearestCent() {
        assertEquals(9_360L, travelCents(624, 150))
        assertEquals(1L, travelCents(1, 5)) // half a cent
        assertEquals(0L, travelCents(1, 4))
        assertEquals(29_825L, percentOf(119_300, 25))
    }

    @Test fun aNewInvoiceStartsFromItsBooking() {
        val form = data.newInvoiceForm(false, 7, null, today)
        assertEquals(1L, form.invoice.clientId)
        assertEquals(today + 14, form.invoice.dueDate)
        assertEquals(listOf(travel), form.lines.map { it.copy(key = 0) })
        assertEquals(IncomeType.LESSONS, data.newInvoiceForm(false, 8, null, today).invoice.incomeType)
        assertFalse(form.invoice.includesGst)
        assertTrue(data.copy(settings = data.settings.copy(gstRegistered = true)).newInvoiceForm(false, 7, null, today).invoice.includesGst)
        assertEquals("an unknown client is not kept", 0L, data.newInvoiceForm(false, null, 99, today).invoice.clientId)
    }

    @Test fun theFeeOnTheBookingIsTheFirstLine() {
        val agreed = data.copy(bookings = listOf(wedding.copy(feeCents = 80_000, feeProposed = true), lesson.copy(feeCents = 7_500)))
        for (quote in listOf(true, false)) {
            val form = agreed.newInvoiceForm(quote, 7, null, today)
            assertEquals(listOf(LineForm(0, description = "Wedding, 2 hr", cents = 80_000), travel), form.lines.map { it.copy(key = 0) })
            assertEquals(form.lines.size, form.lines.map { it.key }.distinct().size)
        }
        assertEquals("instead of the line to fill in", listOf(80_000L, 9_360L), agreed.copy(packages = emptyList()).newInvoiceForm(false, 7, null, today).lines.map { it.cents })
        assertEquals("a lesson has a fee of its own", listOf(7_500L), agreed.newInvoiceForm(false, 8, null, today).lines.map { it.cents })

        // Choosing another booking takes the fee along, unless something has been written in its place.
        val other = agreed.copy(bookings = agreed.bookings + wedding.copy(id = 9, returnKmTenths = 0, endMinute = 960, feeCents = 50_000))
        val form = other.newInvoiceForm(false, 7, null, today)
        assertEquals(listOf("Wedding, 1 hr" to 50_000L), other.withBooking(form, other.booking(9)).lines.map { it.description to it.cents })
        assertEquals(emptyList<LineForm>(), other.withBooking(form, null).lines)
        val typed = form.editLine(form.lines.first().key) { copy(description = "Ceremony and drinks") }
        assertEquals(listOf("Ceremony and drinks" to 80_000L), other.withBooking(typed, other.booking(9)).lines.map { it.description to it.cents })
    }

    @Test fun bookingsWithDifferentFeesAskForThePrice() {
        fun evening(id: Long, fee: Long?) = Booking(id, "Harp in the lounge", BookingType.EVENT, clientId = 1, date = today + id, feeCents = fee)
        fun price(vararg fees: Long?) = fees.mapIndexed { i, fee -> evening(i + 1L, fee) }.let { all -> data.copy(bookings = all).run { withBookings(newInvoiceForm(false, null, 1, today), all) }.lines.single().cents }
        assertEquals(30_000L, price(30_000, 30_000))
        assertEquals(0L, price(30_000, 35_000))
        assertEquals("one that nobody has put a fee on yet", 0L, price(30_000, null))
    }

    @Test fun lessonsWithoutABookingStillCountAsLessons() {
        fun kind(data: HarpyData, client: Long) = data.newInvoiceForm(false, null, client, today).invoice.incomeType
        assertEquals("only has lessons", IncomeType.LESSONS, kind(data, 2))
        assertEquals(IncomeType.EVENTS, kind(data, 1))
        assertEquals("a lesson and a wedding", IncomeType.EVENTS, kind(data.copy(bookings = listOf(lesson, wedding.copy(clientId = 2))), 2))
        assertEquals("a new student", IncomeType.LESSONS, kind(data.copy(bookings = emptyList(), students = listOf(Student(1, 2, "Tom"))), 2))

        val blank = data.newInvoiceForm(false, null, null, today)
        assertEquals(IncomeType.LESSONS, data.withClient(blank, 2).invoice.incomeType)
        assertEquals(IncomeType.EVENTS, data.withClient(data.withClient(blank, 2), 1).invoice.incomeType)
        assertEquals("chosen by the harpist", IncomeType.LESSONS, data.withClient(data.withClient(blank, 1).edit { copy(incomeType = IncomeType.LESSONS) }, 1).invoice.incomeType)
    }

    @Test fun aPlannerCanPayForSomeoneElsesBooking() {
        val planned = data.copy(clients = data.clients + Client(3, "Willow Events"))
        val form = planned.withClient(planned.newInvoiceForm(false, 7, null, today), 3)
        assertEquals(listOf(3L, 7L), listOf(form.invoice.clientId, form.invoice.bookingId))
        assertEquals("the travel fee is for the booking", listOf(travel), form.lines.map { it.copy(key = 0) })
        assertEquals(IncomeType.EVENTS, form.invoice.incomeType)
        assertEquals("Booked by Priya. The invoice goes to Willow Events.", planned.goesToAnother(listOf(wedding), 3, "invoice"))
        assertEquals("", planned.goesToAnother(listOf(wedding), 1, "invoice"))
        assertEquals("nobody is chosen yet", "", planned.goesToAnother(listOf(wedding), 0, "invoice"))
        assertEquals("one with no bookings may be paying for any of them", listOf(7L, 8L), planned.bookingsToChoose(3, null).map { it.id })
        assertEquals(listOf(7L), planned.bookingsToChoose(1, null).map { it.id })
        assertEquals("the one it's on stays", listOf(7L, 8L), planned.bookingsToChoose(1, 8).map { it.id })

        val sent = planned.copy(
            invoices = listOf(form.savedInvoice().copy(id = 5, number = "INV-0005", status = DocumentStatus.SENT)), invoiceLines = listOf(InvoiceLine(1, 5, "Ceremony", 1, 65_000)),
            bookings = listOf(wedding.copy(status = BookingStatus.CONFIRMED), lesson),
        )
        assertFalse("the couple isn't asked as well", sent.isUnbilled(sent.booking(7)!!))
        assertEquals("Wedding on 30 January 2027 at Old Mill, booked by Priya", sent.paperFor(sent.invoice(5)!!).occasion)
        val message = sent.coverMessage(sent.invoice(5)!!, today)
        assertTrue(message, message.startsWith("Hi Willow Events,\n\nHere is invoice INV-0005 for the wedding on 30 January 2027 at Old Mill."))
    }

    @Test fun aFamilyIsNotToldItsTheirFuneral() {
        val funeral = data.copy(bookings = listOf(wedding.copy(type = BookingType.FUNERAL)))
        val quote = funeral.newInvoiceForm(true, 7, null, today).savedInvoice().copy(id = 5, number = "Q-0005")
        val message = funeral.copy(invoices = listOf(quote)).coverMessage(quote, today)
        assertTrue(message, "Here is my quote for the funeral on 30 January 2027 at Old Mill" in message)
    }

    @Test fun aDepositTappedAsAShareFollowsTheTotal() {
        val travelOnly = data.newInvoiceForm(true, 7, null, today).copy(asksDeposit = true).withDepositShare(25)
        assertEquals(2_340L, travelOnly.invoice.depositCents)
        val whole = travelOnly.add(data.packages.pricesOn(null).single()).withDepositShare()
        assertEquals("a quarter of $743.60", 18_590L, whole.invoice.depositCents)

        val typed = whole.copy(depositPercent = 0).edit { copy(depositCents = 20_000) }
        assertEquals("an amount that was typed stays", 20_000L, typed.editLine(1) { copy(quantity = 2) }.withDepositShare().invoice.depositCents)

        val stored = HarpyData(invoices = listOf(whole.savedInvoice().copy(id = 5)), invoiceLines = whole.savedLines().mapIndexed { i, line -> line.copy(id = i + 1L, invoiceId = 5) })
        assertEquals("known again when it's opened later", 25, stored.invoiceFormFor(stored.invoices.single()).depositPercent)
        val paid = stored.copy(payments = listOf(Payment(1, 5, today, 18_590)))
        assertEquals("unless it's been paid", 0, paid.invoiceFormFor(paid.invoices.single()).depositPercent)
    }

    @Test fun anEmptyPriceListStartsWithALineToFillIn() {
        assertTrue(data.newInvoiceForm(false, null, 1, today).lines.isEmpty())
        assertEquals(1, data.copy(packages = emptyList()).newInvoiceForm(false, null, 1, today).lines.size)
    }

    @Test fun aQuoteEndsAfterThirtyDaysOrOnTheDay() {
        assertEquals(today + 30, data.newInvoiceForm(true, 7, null, today).invoice.dueDate)
        assertEquals(today + 3, data.newInvoiceForm(true, 8, null, today).invoice.dueDate)
    }

    @Test fun travelFollowsTheBookingUnlessItWasChanged() {
        val form = data.newInvoiceForm(false, 7, null, today)
        assertTrue(data.withBooking(form, lesson).lines.isEmpty())
        val changed = form.editLine(form.lines.single().key) { copy(cents = 5_000) }
        assertEquals(5_000L, data.withBooking(changed, lesson).lines.single().cents)
        assertEquals("no second travel fee", 1, data.withBooking(data.withBooking(changed, null), wedding).lines.size)
    }

    @Test fun linesKeepTheirOrderAndUniqueKeys() {
        val form = data.newInvoiceForm(false, 7, null, today).add(LineForm(0, LineKind.DISCOUNT, "Discount", cents = 1_000)).add(packageLine(data.packages.pricesOn(null).single()))
        assertEquals(listOf(LineKind.ITEM, LineKind.TRAVEL, LineKind.DISCOUNT), form.lines.map { it.kind })
        assertEquals(3, form.lines.map { it.key }.toSet().size)
        assertEquals("Ceremony\nUp to 1 hour", form.lines[0].description)
        assertEquals(65_000L + 9_360 - 1_000, form.totalCents)
    }

    @Test fun savingAndOpeningAgainGivesTheSameLines() {
        val form = data.newInvoiceForm(false, 7, null, today)
            .add(LineForm(0, description = " Extra set ", quantity = 2, cents = 5_000)).add(LineForm(0, LineKind.DISCOUNT, "Discount", cents = 1_000)).add(LineForm(0))
        val lines = form.savedLines().map { it.copy(invoiceId = 9) }
        assertEquals("blank lines are dropped", listOf("Extra set", "Travel, 62.4 km", "Discount"), lines.map { it.description })
        assertEquals(-1_000L, lines.last().unitCents)
        val invoice = form.savedInvoice().copy(id = 9)
        val reopened = data.copy(invoices = listOf(invoice), invoiceLines = lines).invoiceFormFor(invoice)
        assertEquals(lines, reopened.savedLines().map { it.copy(invoiceId = 9) })
        assertEquals(form.totalCents, reopened.totalCents)
    }

    @Test fun depositDatesAlwaysComeBeforeTheBalance() {
        assertEquals(DueDates(114, null), dueDates(100, 14, 160, false))
        assertEquals(DueDates(160, 114), dueDates(100, 14, 160, true))
        assertEquals("booking too soon", DueDates(105, 100), dueDates(100, 14, 105, true))
        assertEquals("past booking", DueDates(114, 100), dueDates(100, 14, 90, true))
        assertEquals("no terms", DueDates(114, 100), dueDates(100, 0, null, true))
        assertEquals("on the last day", DueDates(114, 100), dueDates(100, 14, 114, true))
    }

    @Test fun theDatesFollowOneThatWasSentLongAgo() {
        val form = data.newInvoiceForm(false, 7, null, today)
        val terms = form.invoice.dueDate - today
        assertEquals(today - 90 + terms, data.withIssueDate(form, today - 90).invoice.dueDate)
        val deposit = data.withIssueDate(data.withDeposit(form, true), today - 90).invoice
        assertEquals("the balance is still due on the day", listOf(today - 90, today - 90 + terms, today + 60), listOf(deposit.issueDate, deposit.depositDueDate, deposit.dueDate))
        assertEquals("a date the harpist chose stays", today + 5, data.withIssueDate(form.edit { copy(dueDate = today + 5) }, today - 90).invoice.dueDate)
        assertEquals("and so do those of a saved one", form.invoice.dueDate, data.withIssueDate(form.edit { copy(id = 9) }, today - 90).invoice.dueDate)
        val quote = data.newInvoiceForm(true, null, null, today)
        assertEquals(quote.invoice.dueDate - 90, data.withIssueDate(quote, today - 90).invoice.dueDate)
    }

    @Test fun anOldInvoiceKeepsItsOwnNumber() {
        val others = quoted.copy(clients = listOf(Client(1, "Ana")), invoices = listOf(quote, quote.copy(id = 6, kind = DocumentKind.INVOICE, number = "2026/14")))
        val form = others.newInvoiceForm(false, null, 1, today)
        fun typed(number: String) = others.numberProblem(form.edit { copy(number = number) })
        assertEquals("Harpy gives it the next", "", typed(" "))
        assertEquals("", typed("2026/15"))
        assertEquals("2026/14 is already used for Ana", typed(" 2026/14 "))
        assertEquals("Q-0005 is already used for Ana", typed("q-0005"))
        val saved = others.invoiceFormFor(others.invoices[1])
        assertEquals("", others.numberProblem(saved))
        assertEquals("Enter the number", others.numberProblem(saved.edit { copy(number = "") }))
        assertEquals("2026/15", saved.edit { copy(number = " 2026/15 ") }.savedInvoice().number)
    }

    @Test fun problemsAreFoundBeforeSaving() {
        val good = data.withDeposit(data.newInvoiceForm(false, 7, null, today).add(packageLine(data.packages.pricesOn(null).single())), true).edit { copy(depositCents = 20_000) }
        assertNull(good.problems().first)
        assertEquals("Choose a client", good.edit { copy(clientId = 0) }.problems().first)
        assertEquals("Add at least one item", good.copy(lines = listOf(LineForm(1))).problems().first)
        assertEquals("Say what this is for", good.add(LineForm(0, cents = 500)).problems().first)
        assertEquals("The total has to be more than $0", good.add(LineForm(0, LineKind.DISCOUNT, "Discount", cents = 90_000)).problems().first)
        assertEquals("The deposit has to be less than the total", good.edit { copy(depositCents = 80_000) }.problems().first)
        assertEquals("The deposit has to be due before the balance", good.edit { copy(depositDueDate = dueDate) }.problems().first)
        assertEquals("Payment can't be due before the invoice date", good.edit { copy(dueDate = issueDate - 1) }.problems().dueDate)
        val off = good.copy(asksDeposit = false).savedInvoice()
        assertEquals(0L to null, off.depositCents to off.depositDueDate)
    }

    private val quote = Invoice(5, DocumentKind.QUOTE, "Q-0005", DocumentStatus.SENT, clientId = 1, bookingId = 7, issueDate = today - 10, dueDate = today + 20, depositCents = 20_000)
    private val quoted = data.copy(invoices = listOf(quote), invoiceLines = listOf(InvoiceLine(1, 5, "Ceremony", 1, 65_000)))

    @Test fun anAcceptedQuoteBecomesADraftInvoice() {
        val (invoice, lines) = quoted.copy(settings = data.settings.copy(gstRegistered = true)).invoiceFromQuote(quote, today)
        assertEquals(
            Invoice(0, DocumentKind.INVOICE, "", DocumentStatus.DRAFT, IncomeType.EVENTS, 1, 7, today, today + 60, 20_000, today + 14, true, "", 5), invoice,
        )
        assertEquals(listOf("Ceremony"), lines.map { it.description })
        val repeat = quoted.repeatOf(quote, today).invoice
        assertEquals(DocumentKind.QUOTE to null, repeat.kind to repeat.bookingId)
        assertNull(repeat.depositDueDate)
    }

    @Test fun dueDatesReadNaturally() {
        fun say(days: Long) = AmountDue(1, today + days, false).whenText(today)
        assertEquals(listOf("6 days late", "1 day late", "Due today", "Due tomorrow", "Due in 5 days"), listOf(-6L, -1, 0, 1, 5).map(::say))
        assertEquals("Due Sat 30 Jan 2027", say(60))
        val sent = Invoice(1, status = DocumentStatus.SENT, clientId = 1, issueDate = today, dueDate = today + 60, depositCents = 300, depositDueDate = today + 20)
        fun next(invoice: Invoice, paid: Long) = HarpyData(invoiceLines = listOf(InvoiceLine(1, 1, "a", 1, 1_000)), payments = listOf(Payment(1, 1, today, paid)))
            .summarise(invoice, today).nextText(today)
        assertEquals("$3.00 deposit due Mon 21 Dec", next(sent, 0))
        assertEquals("$7.00 balance due Sat 30 Jan 2027", next(sent, 300))
        assertEquals("Due Sat 30 Jan 2027", next(sent.copy(depositCents = 0), 0))
        assertEquals("", next(sent, 1_000))
    }

    @Test fun reminderSaysWhatIsOwedAndHowToPay() {
        val sent = quoted.invoiceFromQuote(quote, today - 20).invoice.copy(id = 6, number = "INV-0001", status = DocumentStatus.SENT)
        val withInvoice = quoted.copy(invoices = listOf(quote, sent), invoiceLines = listOf(InvoiceLine(1, 6, "Ceremony", 1, 65_000)))
        val message = withInvoice.reminderMessage(withInvoice.summarise(sent, today), today)
        assertTrue(message, message.contains("the deposit of $200.00 for invoice INV-0001 was due on 25 November 2026."))
        assertTrue(message, message.contains("BSB 000-000\nReference: INV-0001"))
        val paid = withInvoice.copy(payments = listOf(Payment(1, 6, today, 65_000)))
        assertEquals("", paid.reminderMessage(paid.summarise(sent, today), today))
    }

    @Test fun missingDetailsDependOnTheDocument() {
        val invoice = quote.copy(kind = DocumentKind.INVOICE)
        assertEquals(listOf("business name", "ABN", "bank details"), missingDetails(Settings(), invoice))
        assertEquals(listOf("business name", "ABN"), missingDetails(Settings(), quote))
        assertTrue(missingDetails(data.settings, invoice).isEmpty())
        assertEquals("business name, ABN and bank details", missingDetails(Settings(), invoice).asSentence())
        assertEquals("ABN", listOf("ABN").asSentence())
    }
}
