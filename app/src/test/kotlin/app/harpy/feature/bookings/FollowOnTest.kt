package app.harpy.feature.bookings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.feature.contracts.Clause
import app.harpy.feature.contracts.clausesOf
import app.harpy.feature.contracts.missesDate
import app.harpy.feature.contracts.newContract
import app.harpy.feature.contracts.stored
import app.harpy.feature.invoices.InvoiceForm
import app.harpy.feature.invoices.SetTime
import app.harpy.feature.invoices.byHarp
import app.harpy.feature.invoices.newInvoiceForm
import app.harpy.feature.invoices.timesInSentence
import app.harpy.feature.invoices.withBookings
import app.harpy.feature.invoices.withSets
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/** A wedding on 13 February with a deposit paid, whose balance is due on the day, and a contract nobody has signed. */
private fun wedding(today: Long, date: Long): HarpyData {
    val written = HarpyData(
        settings = Settings(businessName = "Willow Harp"), clients = listOf(Client(1, "Mia Hart")),
        bookings = listOf(Booking(7, "", BookingType.WEDDING, clientId = 1, date = date, startMinute = 900, endMinute = 1020, travelMinutes = 30, setupMinutes = 45, venue = "Old Mill")),
        invoices = listOf(Invoice(1, DocumentKind.INVOICE, "INV-0001", DocumentStatus.SENT, IncomeType.EVENTS, 1, 7, today, date, 30_000, today + 7)),
        invoiceLines = listOf(InvoiceLine(1, 1, "Ceremony", 1, 90_000)), payments = listOf(Payment(1, 1, today, 30_000)),
    )
    return written.copy(contracts = listOf(written.newContract(7, null, today).copy(id = 3)))
}

class FollowOnTest {
    private val today = LocalDate.of(2026, 12, 24).toEpochDay()
    private val old = LocalDate.of(2027, 2, 13).toEpochDay()
    private val new = LocalDate.of(2027, 3, 20).toEpochDay()
    private val data = wedding(today, old)
    private fun HarpyData.change(change: Booking.() -> Booking) = booking(7)!!.let { followOn(listOf(it to it.change()), today) }
    private fun HarpyData.withInvoice(change: Invoice.() -> Invoice) = copy(invoices = invoices.map(change))
    private fun FollowOn.due() = invoices.map { it.dueDate }
    private fun FollowOn.text() = contracts.single().let { contract -> clausesOf(contract.clauses).joinToString("\n") { it.text } }

    @Test fun theBalanceMovesWithTheBooking() {
        assertEquals(listOf(new), data.change { copy(date = new) }.due())
        assertEquals("a week before stays a week before", listOf(new - 7), data.withInvoice { copy(dueDate = old - 7) }.change { copy(date = new) }.due())
        assertEquals("due on the day, without a deposit", listOf(new), data.withInvoice { copy(depositCents = 0, depositDueDate = null) }.change { copy(date = new) }.due())
    }

    @Test fun otherPaymentDatesStay() {
        val moved: Booking.() -> Booking = { copy(date = new) }
        assertEquals("counted from the invoice date", emptyList<Long>(), data.withInvoice { copy(depositCents = 0, depositDueDate = null, dueDate = today + 14) }.change(moved).due())
        assertEquals("already paid", emptyList<Long>(), data.copy(payments = listOf(Payment(1, 1, today, 90_000))).change(moved).due())
        assertEquals("void", emptyList<Long>(), data.withInvoice { copy(status = DocumentStatus.VOID) }.change(moved).due())
        assertEquals("a quote", emptyList<Long>(), data.withInvoice { copy(kind = DocumentKind.QUOTE) }.change(moved).due())
        assertTrue("called off", data.change { copy(date = new, status = BookingStatus.CANCELLED) }.isEmpty)
        assertTrue("putting an old record right", data.change { copy(date = today - 3) }.isEmpty)
        assertTrue("nothing that was written down", data.change { copy(notes = "Bring the small stool") }.isEmpty)
    }

    @Test fun aBookingBroughtForwardIsNeverDueInThePastOrBeforeItsDeposit() {
        assertEquals(listOf(today + 10), data.withInvoice { copy(dueDate = old - 30) }.change { copy(date = today + 40) }.due())
        assertEquals(listOf(today + 8), data.withInvoice { copy(depositDueDate = today - 5, issueDate = today - 20, dueDate = old - 30) }.change { copy(date = today + 38) }.due())
        assertEquals("not overdue at once", listOf(today), data.withInvoice { copy(depositDueDate = today - 5, issueDate = today - 20, dueDate = old - 30) }.change { copy(date = today + 3) }.due())
        val soon = data.change { copy(date = today + 7) }
        assertEquals("no wait left for the deposit", listOf(today + 7 to today), soon.invoices.map { it.dueDate to it.depositDueDate })
        assertTrue(data.describe(soon), "The deposit would be due on 24 December 2026." in data.describe(soon))
        assertEquals("no room for a deposit at all", emptyList<Long>(), data.change { copy(date = today) }.due())
    }

    @Test fun anUnsignedContractGetsTheNewDetails() {
        val text = data.change { copy(date = new, startMinute = 960, endMinute = 1080, venue = "Town Hall") }.text()
        assertTrue(text, "Date: 20 March 2027\nPlaying: 4:00 pm to 6:00 pm\nPlace: Town Hall" in text)
        assertTrue(text, "The balance of $600.00 is due by 20 March 2027." in text)
        assertTrue(text, "arrive at about 3:15 pm" in text)
        assertFalse(text, "13 February" in text)
    }

    @Test fun wordsTheHarpistChangedAreKept() {
        val own = listOf(Clause("The day", "Date: 13 February 2027, at sunset\nPlaying: 3:00 pm to 5:00 pm"), Clause("Parking", "The balance is due by 14 February 2027. Ask Jo."))
        val text = data.copy(contracts = data.contracts.map { it.copy(clauses = own.stored()) }).change { copy(date = new, startMinute = 960) }.text()
        assertEquals("Date: 20 March 2027, at sunset\nPlaying: 4:00 pm to 5:00 pm\nThe balance is due by 14 February 2027. Ask Jo.", text)
    }

    @Test fun aSignedContractIsNeverTouchedButSaysItMissesTheDate() {
        val signed = data.copy(contracts = data.contracts.map { it.copy(status = ContractStatus.SIGNED, signedDate = today) })
        assertEquals(emptyList<Contract>(), signed.change { copy(date = new) }.contracts)
        assertFalse(signed.missesDate(signed.contracts.single(), today))
        val moved = signed.copy(bookings = signed.bookings.map { it.copy(date = new) })
        assertTrue(moved.missesDate(moved.contracts.single(), today))
        assertFalse("over and done with", moved.missesDate(moved.contracts.single(), new + 1))
        assertFalse("no dates at all, so it was never about one", moved.missesDate(moved.contracts.single().copy(clauses = listOf(Clause("Hello", "Thanks")).stored()), today))
    }

    @Test fun openPaperworkGoesToTheNewClient() {
        val unpaid = data.copy(clients = data.clients + Client(2, "Ada Finch"), payments = emptyList())
        val toAda: Booking.() -> Booking = { copy(clientId = 2) }
        val change = unpaid.change(toAda)
        assertEquals(setOf(1L), change.madeOut)
        assertEquals(listOf(2L), change.contracts.map { it.clientId })
        assertTrue(change.text(), "will play for Ada Finch" in change.text())
        assertEquals(2, change.size)
        assertEquals(
            "INV-0001 would be made out to Ada Finch instead of Mia Hart. You've already sent it, so send it again afterwards.\n\nThe contract isn't signed yet, so it can still get the new details.",
            unpaid.describe(change),
        )
        assertEquals("one invoice, for two reasons", 2, unpaid.change { copy(clientId = 2, date = new) }.size)
        assertEquals("Mia has paid some of it", emptySet<Long>(), unpaid.copy(payments = data.payments).change(toAda).madeOut)
        assertEquals("void", emptySet<Long>(), unpaid.withInvoice { copy(status = DocumentStatus.VOID) }.change(toAda).madeOut)
        assertEquals("called off", emptySet<Long>(), unpaid.change { copy(clientId = 2, status = BookingStatus.CANCELLED) }.madeOut)
        assertEquals("no client any more", emptySet<Long>(), unpaid.change { copy(clientId = null) }.madeOut)
        assertTrue(change.text(), "The fee is $900.00. A deposit of $300.00" in change.text())
        val new = unpaid.booking(7)!!.let { unpaid.followOn(listOf(it to it.copy(clientId = UNSAVED_CLIENT)), today, Client(name = "Bea Lark")) }
        assertEquals(setOf(1L) to listOf(UNSAVED_CLIENT), new.madeOut to new.contracts.map { it.clientId })
        assertTrue(new.text(), "will play for Bea Lark" in new.text() && "The fee is $900.00." in new.text())
        assertTrue("the fee is kept when the invoice stays", "The fee is $900.00." in unpaid.copy(payments = data.payments).change(toAda).text())
        val ownWords = unpaid.copy(contracts = unpaid.contracts.map { it.copy(clauses = listOf(Clause("", "Mia Hart, please note that Mia Harte isn't coming on 13 February 2027.")).stored()) })
        assertEquals("Ada Finch, please note that Mia Harte isn't coming on 13 February 2027.", ownWords.change(toAda).text())
        val business = unpaid.copy(clients = listOf(Client(1, "Mia Hart", businessName = "Hart Weddings"), Client(2, "Ada Finch", businessName = "Finch and Co")))
        assertTrue("written before Mia's business was added", "will play for Finch and Co" in business.change(toAda).text())
        val planner = unpaid.copy(clients = unpaid.clients + Client(3, "Planner")).withInvoice { copy(clientId = 3) }
        assertEquals("somebody else was paying all along", emptySet<Long>(), planner.change(toAda).madeOut)
    }

    @Test fun anInvoiceForSeveralBookingsStaysUntilTheyAllMove() {
        val unpaid = data.copy(clients = data.clients + Client(2, "Ada Finch"), payments = emptyList())
        val both = unpaid.copy(bookings = unpaid.bookings + unpaid.booking(7)!!.copy(id = 8, date = old + 7), invoiceBookings = listOf(InvoiceBooking(1, 7), InvoiceBooking(1, 8)))
            .withInvoice { copy(bookingId = null) }
        fun Booking.moved() = this to copy(clientId = 2)
        assertEquals(emptySet<Long>(), both.followOn(listOf(both.booking(7)!!.moved()), today).madeOut)
        assertEquals(setOf(1L), both.followOn(both.bookings.map { it.moved() }, today).madeOut)
    }

    @Test fun theTravelFeeFollowsTheVenue() {
        val travel = InvoiceLine(2, 1, "Travel, 40 km", 1, 4_800)
        // $1.20 a kilometre on this invoice, whatever Settings says now.
        val away = data.copy(settings = data.settings.copy(travelFeeCentsPerKm = 100), invoiceLines = data.invoiceLines + travel, bookings = data.bookings.map { it.copy(returnKmTenths = 400) })
            .let { it.copy(contracts = listOf(it.copy(contracts = emptyList()).newContract(7, null, today).copy(id = 3))) }
        fun FollowOn.lines() = this.travel.map { form -> form.savedLines().map { it.description to it.unitCents } }
        val further: Booking.() -> Booking = { copy(venue = "Yallingup Hall", returnKmTenths = 1500) }
        val change = away.change(further)
        assertEquals(listOf(listOf("Ceremony" to 90_000L, "Travel, 150 km" to 18_000L)), change.lines())
        assertEquals("the deposit stays as it was asked for", 30_000L, change.travel.single().savedInvoice().depositCents)
        assertTrue(change.text(), "The fee is $1,080.00." in change.text() && "The balance of $780.00" in change.text())
        assertEquals(
            "Travel on INV-0001 would be $180.00 instead of $48.00, which makes it $1,080.00 altogether. You've already sent it, so send it again afterwards.\n\nThe contract isn't signed yet, so it can still get the new details.",
            away.describe(change),
        )
        assertEquals("not at home any more", listOf(listOf("Ceremony" to 90_000L)), away.change { copy(returnKmTenths = 0) }.lines())
        assertTrue("The $48.00 for travel would come off INV-0001, which makes it $900.00 altogether." in away.describe(away.change { copy(returnKmTenths = 0) }))
        val both = away.change { further().copy(date = new) }
        assertEquals("one invoice with both changes", listOf(new) to 2, both.travel.map { it.savedInvoice().dueDate } to both.size)
        assertEquals("said once", 2, away.describe(both).split("send it again").size)
        assertEquals("the drive was put right afterwards", 1, away.booking(7)!!.let { away.followOn(listOf(it to it.copy(date = today - 3, returnKmTenths = 420)), today) }.travel.size)
        val none = emptyList<InvoiceForm>()
        assertEquals("nothing charged for travel", none, away.copy(invoiceLines = data.invoiceLines).change(further).travel)
        assertEquals("their own words", none, away.copy(invoiceLines = data.invoiceLines + travel.copy(description = "Travel to Yallingup")).change(further).travel)
        assertEquals("another distance", none, away.copy(invoiceLines = data.invoiceLines + travel.copy(description = "Travel, 60 km")).change(further).travel)
        assertEquals("all paid", none, away.copy(payments = listOf(Payment(1, 1, today, 94_800))).change(further).travel)
        assertEquals("void", none, away.withInvoice { copy(status = DocumentStatus.VOID) }.change(further).travel)
        assertEquals("called off", none, away.change { further().copy(status = BookingStatus.CANCELLED) }.travel)
        assertEquals("a quote they haven't answered", 1, away.copy(payments = emptyList()).withInvoice { copy(kind = DocumentKind.QUOTE) }.change(further).travel.size)
    }

    private val priceList = listOf(ServicePackage(1, "Ceremony", "Up to 1 hour").byHarp(65_000, 50_000), ServicePackage(2, "Drinks", "", 40_000), ServicePackage(3, "PA system", "", 15_000, isPa = true))

    /** The wedding on a pedal harp, with a quote sent and a contract to go with it. */
    private fun quoted(change: Booking.() -> Booking = { this }): HarpyData {
        val booked = data.copy(
            packages = priceList, invoices = emptyList(), invoiceLines = emptyList(), payments = emptyList(), contracts = emptyList(),
            bookings = data.bookings.map { it.copy(harp = HarpType.PEDAL, packageId = 1, feeCents = 65_000).change() },
        )
        return booked.sent(booked.newInvoiceForm(true, 7, null, today)).withContract()
    }

    private fun HarpyData.withContract() = copy(contracts = emptyList()).let { it.copy(contracts = listOf(it.newContract(7, null, today).copy(id = 3))) }

    private fun HarpyData.sent(form: InvoiceForm) = copy(
        invoices = listOf(form.savedInvoice().copy(id = 1, number = "Q-0003", status = DocumentStatus.SENT)), invoiceBookings = form.covers.map { InvoiceBooking(1, it) },
        invoiceLines = form.savedLines().mapIndexed { i, line -> line.copy(id = i + 1L, invoiceId = 1, position = i) },
    )

    private fun List<InvoiceForm>.charged() = map { form -> form.savedLines().map { it.description to it.unitCents } }
    private val onLever: Booking.() -> Booking = { copy(harp = HarpType.LEVER, feeCents = 50_000) }

    @Test fun aQuoteFollowsTheHarp() {
        val quoted = quoted()
        val change = quoted.change(onLever)
        assertEquals(listOf(listOf("Ceremony, lever harp\nUp to 1 hour" to 50_000L)), change.prices.charged())
        assertEquals("the quote and the contract", 2, change.size)
        assertTrue(change.text(), "The fee is $500.00, due" in change.text())
        assertEquals(
            "Q-0003 would have Ceremony, lever harp ($500.00) instead of Ceremony, pedal harp ($650.00), which makes it $500.00 altogether. You've already sent it, so send it again afterwards.\n\n" +
                "The contract isn't signed yet, so it can still get the new details.",
            quoted.describe(change),
        )
        val drinks = quoted.change { copy(packageId = 2, feeCents = 40_000) }
        assertEquals("another package", listOf(listOf("Drinks" to 40_000L)), drinks.prices.charged())
        assertEquals("their own fee, without a package", listOf(listOf("Wedding, 2 hr" to 55_000L)), quoted.change { copy(packageId = null, feeCents = 55_000) }.prices.charged())
    }

    @Test fun aQuoteFollowsThePa() {
        val quoted = quoted()
        val withPa = quoted.change { copy(paCents = 15_000) }
        assertEquals(listOf(listOf("Ceremony, pedal harp\nUp to 1 hour" to 65_000L, "PA system" to 15_000L)), withPa.prices.charged())
        assertTrue(quoted.describe(withPa), quoted.describe(withPa).startsWith("Q-0003 would have PA system ($150.00) as well, which makes it $800.00 altogether. You've already sent it"))
        assertTrue(withPa.text(), "The fee is $800.00, due" in withPa.text())
        val amplified = quoted { copy(paCents = 15_000) }
        val without = amplified.change { copy(paCents = null) }
        assertEquals(listOf(listOf("Ceremony, pedal harp\nUp to 1 hour" to 65_000L)), without.prices.charged())
        assertTrue(amplified.describe(without), "Q-0003 would no longer have PA system ($150.00), which makes it $650.00 altogether." in amplified.describe(without))
        val included = amplified.change { copy(paCents = 0) }
        assertTrue(amplified.describe(included), "Q-0003 would have PA system, included instead of PA system ($150.00), which makes it $650.00 altogether." in amplified.describe(included))
        val both = amplified.change { onLever().copy(paCents = 12_000) }
        assertEquals(listOf(listOf("Ceremony, lever harp\nUp to 1 hour" to 50_000L, "PA system" to 12_000L)), both.prices.charged())
        assertTrue(amplified.describe(both), "Q-0003 would have Ceremony, lever harp ($500.00) and PA system ($120.00) instead of Ceremony, pedal harp ($650.00) and PA system ($150.00)" in amplified.describe(both))
    }

    @Test fun pricesTheHarpistSettledStay() {
        val quoted = quoted()
        val none = emptyList<InvoiceForm>()
        assertEquals("only a fee that was typed", none, quoted.change { copy(feeCents = 60_000) }.prices)
        assertEquals("the harp makes no difference to it", none, quoted { copy(packageId = 2, feeCents = 40_000) }.let { it.change { copy(harp = HarpType.LEVER) } }.prices)
        fun lines(change: InvoiceLine.() -> InvoiceLine) = quoted.copy(invoiceLines = quoted.invoiceLines.map(change)).change(onLever).prices
        assertEquals("their own words", none, lines { copy(description = "Ceremony by the lake") })
        assertEquals("their own price", none, lines { copy(unitCents = 60_000) })
        val ownPa = quoted.copy(invoiceLines = quoted.invoiceLines + InvoiceLine(2, 1, "Hire of a PA", 1, 9_000))
        assertEquals("there's a PA on it already", none, ownPa.change { copy(paCents = 15_000) }.prices)
        fun status(status: DocumentStatus) = quoted.withInvoice { copy(status = status) }.change(onLever).prices
        assertEquals("accepted, declined or void", listOf(none, none, none), listOf(DocumentStatus.ACCEPTED, DocumentStatus.DECLINED, DocumentStatus.VOID).map(::status))
        assertEquals("called off", none, quoted.change { onLever().copy(status = BookingStatus.CANCELLED) }.prices)
        val invoice = quoted.withInvoice { copy(kind = DocumentKind.INVOICE) }
        assertEquals("an invoice that's still owed", 1, invoice.change(onLever).prices.size)
        assertEquals("all paid", none, invoice.copy(payments = listOf(Payment(1, 1, today, 65_000))).change(onLever).prices)
        assertEquals("only the PA was on it", none, quoted { copy(packageId = null, feeCents = null, paCents = 15_000) }.change { copy(paCents = null) }.prices)
    }

    @Test fun thePriceChangesAlongWithEverythingElse() {
        val away = data.copy(settings = data.settings.copy(travelFeeCentsPerKm = 100)).let { with -> quoted { copy(returnKmTenths = 400) }.copy(settings = with.settings) }
        val form = away.newInvoiceForm(true, 7, null, today).copy(asksDeposit = true).withDepositShare(25)
        assertEquals("a quarter of $690.00", 17_250L, form.invoice.depositCents)
        val sent = away.sent(form).withContract()
        val change = sent.change { onLever().copy(returnKmTenths = 1_000) }
        assertEquals(listOf(listOf("Ceremony, lever harp\nUp to 1 hour" to 50_000L, "Travel, 100 km" to 10_000L)), change.prices.charged())
        assertEquals("a quarter of $600.00", 15_000L, change.prices.single().savedInvoice().depositCents)
        assertEquals("one quote and one contract", 2, change.size)
        assertTrue(change.text(), "The fee is $600.00. A deposit of $150.00" in change.text())
        assertEquals(
            "Travel on Q-0003 would be $100.00 instead of $40.00, which makes it $750.00 altogether.\n\n" +
                "Q-0003 would have Ceremony, lever harp ($500.00) instead of Ceremony, pedal harp ($650.00), which makes it $600.00 altogether. The deposit would be $150.00. You've already sent it, so send it again afterwards.\n\n" +
                "The contract isn't signed yet, so it can still get the new details.",
            sent.describe(change),
        )
    }

    @Test fun severalBookingsOnOneQuoteFollowTogether() {
        val gigs = (1L..3L).map { Booking(it, "Harp in the lounge", BookingType.EVENT, clientId = 1, date = old + it * 7, startMinute = 1080, endMinute = 1200, harp = HarpType.PEDAL, packageId = 1, feeCents = 65_000, paCents = 15_000) }
        val blank = data.copy(packages = priceList, invoices = emptyList(), payments = emptyList(), contracts = emptyList(), bookings = gigs)
        val lounge = blank.sent(blank.withBookings(blank.newInvoiceForm(true, null, 1, today), gigs))
        fun change(of: List<Booking>, change: Booking.() -> Booking) = lounge.followOn(of.map { it to it.change() }, today)
        fun FollowOn.counted() = prices.single().savedLines().map { Triple(it.description.lines().first(), it.quantity, it.unitCents) }
        val all = change(gigs, onLever)
        assertEquals(listOf(Triple("Harp in the lounge, 2 hr", 3, 50_000L), Triple("PA system", 3, 15_000L)), all.counted())
        assertTrue(lounge.describe(all), "Q-0003 would have Harp in the lounge, 2 hr (3 × $500.00) instead of Harp in the lounge, 2 hr (3 × $650.00), which makes it $1,950.00 altogether." in lounge.describe(all))
        assertEquals("they'd cost different amounts, and share a line", emptyList<InvoiceForm>(), change(gigs.take(1), onLever).prices)
        val one = change(gigs.take(1)) { copy(paCents = null) }
        assertEquals(listOf(Triple("Harp in the lounge, 2 hr", 3, 65_000L), Triple("PA system", 2, 15_000L)), one.counted())
    }

    @Test fun whatWasLoggedFollowsABookingThatIsPutRight() {
        val played = today - 5
        val data = HarpyData(
            clients = listOf(Client(1, "Mia Hart")),
            bookings = listOf(
                Booking(7, "", BookingType.WEDDING, clientId = 1, date = played, startMinute = 900, endMinute = 1020, venue = "Old Mill", address = "2 Mill Rd", returnKmTenths = 400),
                Booking(8, "", BookingType.LESSON, clientId = 1, date = played, startMinute = 600, endMinute = 645),
            ),
            trips = listOf(Trip(1, played, "Wedding", "Home", "Old Mill, 2 Mill Rd", 400, bookingId = 7), Trip(2, played, "Strings", "Home", "Old Mill, 2 Mill Rd", 400)),
            homeHours = listOf(HomeHours(1, played, 45, HomeWork.TEACHING, bookingId = 8), HomeHours(2, played, 45, HomeWork.PRACTICE)),
        )
        fun put(id: Long, change: Booking.() -> Booking) = data.booking(id)!!.let { data.followOn(listOf(it to it.change()), today) }
        val day = put(7) { copy(date = played - 1) }
        assertEquals(listOf(data.trips[0].copy(date = played - 1)), day.trips)
        assertEquals("The drive in your trip log would change to 18 December 2026.", data.describe(day))
        assertEquals("The drive in your trip log would change to Town Hall, 55 km.", data.describe(put(7) { copy(venue = "Town Hall", address = "", returnKmTenths = 550) }))
        assertEquals("The time in your hours at home would change to 20 December 2026, 1 hr.", data.describe(put(8) { copy(date = played + 1, endMinute = 660) }))
        assertTrue("it hasn't happened after all", put(7) { copy(date = today + 7) }.isEmpty)
        assertTrue("called off", put(7) { copy(date = played - 1, status = BookingStatus.CANCELLED) }.isEmpty)
        assertTrue("nothing the trip says", put(7) { copy(startMinute = 930, notes = "Rained") }.isEmpty)
        val own = data.copy(trips = listOf(data.trips[0].copy(date = played - 1, toPlace = "Mill car park", kmTenths = 452)))
        assertTrue("the harpist's own details", own.booking(7)!!.let { own.followOn(listOf(it to it.copy(date = played - 2, venue = "Town Hall", returnKmTenths = 500)), today) }.isEmpty)
        val lodged = data.copy(taxYearDetails = listOf(TaxYearDetails(2027, locked = true)))
        assertTrue("a year that's locked", lodged.booking(7)!!.let { lodged.followOn(listOf(it to it.copy(date = played - 1)), today) }.isEmpty)
        val run = data.copy(bookings = data.bookings + data.booking(7)!!.copy(id = 9), trips = data.trips + data.trips[0].copy(id = 3, bookingId = 9))
        val both = run.followOn(listOf(7L, 9L).map { id -> run.booking(id)!!.let { it to it.copy(returnKmTenths = 420) } }, today)
        assertEquals("2 drives in your trip log would change to match." to 2, run.describe(both) to both.size)
    }

    @Test fun aSharedTravelFeeCountsEveryDrive() {
        val several = data.copy(
            payments = emptyList(), bookings = listOf(7L, 8L).map { data.booking(7)!!.copy(id = it, date = old + (it - 7) * 7, returnKmTenths = 400) },
            invoices = data.invoices.map { it.copy(bookingId = null) }, invoiceBookings = listOf(InvoiceBooking(1, 7), InvoiceBooking(1, 8)),
            invoiceLines = listOf(InvoiceLine(1, 1, "Wedding\n13 and 20 February 2027", 2, 90_000), InvoiceLine(2, 1, "Travel, 80 km", 1, 8_000)),
        )
        val change = several.change { copy(date = old + 1, returnKmTenths = 1000) }
        assertEquals(listOf("Wedding\n14 and 20 February 2027" to 90_000L, "Travel, 140 km" to 14_000L), change.travel.single().savedLines().map { it.description to it.unitCents })
        assertEquals(listOf(7L, 8L), change.travel.single().covers)
        assertEquals("one invoice and the contract", 2, change.size)
    }

    @Test fun aCancelledBookingPointsOutWhatIsStillOwed() {
        val booking = data.booking(7)!!
        assertTrue(data.toSettle(booking, today).isEmpty())
        val cancelled = booking.copy(status = BookingStatus.CANCELLED)
        assertEquals(listOf("INV-0001 still asks for $600.00"), data.toSettle(cancelled, today).filter { it.what == LooseEnd.OWED }.map { it.document!!.stillOwed() })
        assertTrue(data.withInvoice { copy(status = DocumentStatus.VOID) }.toSettle(cancelled, today).none { it.what == LooseEnd.OWED })
    }

    @Test fun theTimesOnTheDayMoveWithTheBooking() {
        val timed = data.withInvoice { copy(callMinute = 840, soundCheckMinute = 870).withSets(listOf(SetTime(900, 945), SetTime(960, 1020))) }.copy(contracts = emptyList())
        fun FollowOn.times() = invoices.map { it.timesInSentence() }
        val later = timed.change { copy(startMinute = 960, endMinute = 1080) }
        assertEquals(listOf("call time 3:00 pm, sound check 3:30 pm, set times 4:00 pm to 4:45 pm and 5:00 pm to 6:00 pm"), later.times())
        assertEquals("The times on INV-0001 would move with it: ${later.times().single()}. You've already sent it, so send it again afterwards.", timed.describe(later))
        val both = timed.change { copy(date = new, startMinute = 960, endMinute = 1080) }
        assertEquals("one invoice, however much of it changes", Triple(1, listOf(new), later.times()), Triple(both.size, both.due(), both.times()))
        assertEquals("said once, at the end", 1, timed.describe(both).split("already sent").size - 1)
        val farther = timed.copy(bookings = timed.bookings.map { it.copy(returnKmTenths = 400) }, invoiceLines = timed.invoiceLines + InvoiceLine(2, 1, "Travel, 40 km", 1, 4_000)).change { copy(startMinute = 960, endMinute = 1080, returnKmTenths = 500) }
        assertEquals("with its travel fee", later.times(), farther.travel.map { it.invoice.timesInSentence() })
        assertTrue("a quote", timed.withInvoice { copy(kind = DocumentKind.QUOTE) }.change { copy(startMinute = 960) }.times().isNotEmpty())
        assertTrue("only the day", timed.change { copy(date = new) }.let { timed.describe(it) }.none { it == ':' })
        assertTrue("paid", timed.copy(payments = listOf(Payment(1, 1, today, 90_000))).change { copy(startMinute = 960) }.isEmpty)
        assertTrue("called off", timed.change { copy(startMinute = 960, status = BookingStatus.CANCELLED) }.isEmpty)
        assertTrue("their own times", timed.withInvoice { withSets(listOf(SetTime(930, 990))) }.change { copy(startMinute = 960) }.isEmpty)
    }

    @Test fun askingSaysWhatWouldChange() {
        assertEquals(
            "The balance of INV-0001 would be due on 20 March 2027 instead of 13 February 2027. You've already sent it, so send it again afterwards.\n\n" +
                "The contract isn't signed yet, so it can still get the new details.",
            data.describe(data.change { copy(date = new) }),
        )
    }
}

/** The same on the screens, with the real database. */
@RunWith(RobolectricTestRunner::class)
class FollowOnScreensTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val data = wedding(today, today + 50).let { it.copy(invoices = it.invoices.map { invoice -> invoice.copy(dueDate = today + 50) }) }

    private fun newVenue(answer: String): HarpyData {
        val app = LiveApp(compose, Routes.editBooking(7), data)
        compose.onNodeWithText("Venue").performScrollTo().performTextReplacement("Town Hall")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Change this too?").assertIsDisplayed()
        compose.screenshot("booking-change-this-too")
        compose.onNodeWithText(answer).performClick()
        return app.until { it.booking(7)!!.venue == "Town Hall" }
    }

    @Test fun changingThemToMatch() {
        assertTrue("Place: Town Hall" in newVenue("Change it").contracts.single().clauses)
    }

    @Test fun leavingThem() {
        assertEquals(data.contracts, newVenue("Leave it").contracts)
    }

    @Test fun aDifferentVenueChangesTheTravelFeeAndTheContract() {
        val away = data.copy(bookings = data.bookings.map { it.copy(returnKmTenths = 400) }, invoiceLines = data.invoiceLines + InvoiceLine(2, 1, "Travel, 40 km", 1, 4_000), contracts = emptyList())
        val app = LiveApp(compose, Routes.editBooking(7), away.copy(contracts = listOf(away.newContract(7, null, today).copy(id = 3))))
        compose.onNodeWithText("Venue").performScrollTo().performTextReplacement("Yallingup Hall")
        compose.onNodeWithText("Return trip").performScrollTo().performTextReplacement("150")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Travel on INV-0001 would be \$150.00 instead of \$40.00", substring = true).assertIsDisplayed()
        compose.screenshot("booking-another-venue")
        compose.onNodeWithText("Change them").performClick()
        val saved = app.until { it.booking(7)!!.venue == "Yallingup Hall" }
        assertEquals(listOf("Ceremony" to 90_000L, "Travel, 150 km" to 15_000L), saved.linesOf(1).map { it.description to it.unitCents })
        assertTrue(saved.contracts.single().clauses, "The fee is \$1,050.00." in saved.contracts.single().clauses)
        assertEquals("the deposit they paid", 30_000L, saved.paymentsOf(1).single().amountCents)
    }

    @Test fun aLoggedDriveFollowsAndIsStillThereOnceItIsCalledOff() {
        val played = LocalDate.now().toEpochDay() - 5
        val app = LiveApp(
            compose, Routes.booking(7),
            data.copy(
                invoices = emptyList(), contracts = emptyList(), payments = emptyList(),
                bookings = data.bookings.map { it.copy(date = played, returnKmTenths = 400) } + Booking(8, "", BookingType.LESSON, BookingStatus.CANCELLED, 1, played, 600, 645),
                trips = listOf(Trip(1, played, "Wedding", "Home", "Old Mill", 400, bookingId = 7)), homeHours = listOf(HomeHours(1, played, 45, HomeWork.TEACHING, bookingId = 8)),
            ),
        )
        val before = app.until { it.booking(7) != null }.booking(7)!!
        val after = before.copy(date = played - 1)
        app.write { save(BookingForm(after), followOn = app.until { true }.followOn(listOf(before to after), played + 5)) }
        assertEquals(played - 1, app.until { it.booking(7)!!.date == played - 1 }.trips.single().date)
        app.write { cancelBookings(listOf(7)) }
        app.untilShown("Still in your trip log. Delete it if you didn't go.")
        compose.screenshot("booking-cancelled-drive")
        compose.onNodeWithText("Still in your trip log. Delete it if you didn't go.").performScrollTo().performClick()
        app.untilShown("Edit trip")
    }

    @Test fun hoursForALessonThatWasCalledOffPointThemselvesOut() {
        compose.openHarpy(Routes.booking(8), HarpyData(
            clients = listOf(Client(1, "Mia Hart")), bookings = listOf(Booking(8, "", BookingType.LESSON, BookingStatus.CANCELLED, 1, today - 5, 600, 645)),
            homeHours = listOf(HomeHours(1, today - 5, 45, HomeWork.TEACHING, bookingId = 8)),
        ))
        compose.onNodeWithText("Still in your hours at home. Delete it if you didn't teach.").performScrollTo().assertIsDisplayed()
    }

    @Test fun aNewClientGetsTheInvoiceAndTheContract() {
        val app = LiveApp(compose, Routes.editBooking(7), data.copy(payments = emptyList()))
        compose.onNodeWithText("Mia Hart").performScrollTo().performClick()
        compose.onNodeWithText("Add a new client").performClick()
        compose.onNodeWithText("Name").performScrollTo().performTextReplacement("Ada Finch")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Change these too?").assertIsDisplayed()
        compose.onNodeWithText("INV-0001 would be made out to Ada Finch instead of Mia Hart.", substring = true).assertIsDisplayed()
        compose.screenshot("booking-new-client")
        compose.onNodeWithText("Change them").performClick()
        val saved = app.until { it.clients.size == 2 && it.booking(7)!!.clientId != 1L }
        val ada = saved.clients.first { it.name == "Ada Finch" }.id
        assertEquals(listOf(ada, ada, ada), listOf(saved.booking(7)!!.clientId, saved.invoice(1)!!.clientId, saved.contracts.single().clientId))
        assertTrue(saved.contracts.single().clauses, "will play for Ada Finch" in saved.contracts.single().clauses)
    }

    @Test fun anInvoiceForSomebodyElseSaysSo() {
        compose.openHarpy(Routes.booking(7), data.copy(clients = data.clients + Client(2, "Ada Finch"), bookings = data.bookings.map { it.copy(clientId = 2) }))
        compose.onNodeWithText("Invoice, made out to Mia Hart").performScrollTo().assertIsDisplayed()
    }

    @Test fun everythingIsSavedTogether() {
        val app = LiveApp(compose, Routes.booking(7), data)
        val before = data.booking(7)!!
        val after = before.copy(date = today + 80)
        val change = data.followOn(listOf(before to after), today)
        app.write { save(BookingForm(after), followOn = change) }
        val saved = app.until { it.booking(7)!!.date == today + 80 }
        assertEquals(today + 80, saved.invoice(1)!!.dueDate)
        assertEquals("the lines are kept", data.invoiceLines.map { it.description }, saved.linesOf(1).map { it.description })
        assertFalse(saved.missesDate(saved.contracts.single(), today))
    }

    @Test fun aCancelledBookingLeadsToVoidingItsInvoice() {
        val app = LiveApp(compose, Routes.booking(7), data)
        compose.onNodeWithText("Confirmed").performClick()
        compose.onNodeWithText("Cancelled").performClick()
        app.untilShown("INV-0001 still asks for $600.00")
        compose.screenshot("booking-cancelled-owed")
        compose.onNodeWithText("INV-0001 still asks for $600.00").performClick()
        compose.onNodeWithText("This still counts as owed to you").performClick()
        compose.onNodeWithText("Void INV-0001?").assertIsDisplayed()
        compose.onNodeWithText("Void").performClick()
        app.until { it.invoice(1)!!.status == DocumentStatus.VOID }
        compose.onNodeWithText("This still counts as owed to you").assertDoesNotExist()
    }

    @Test fun aContractForAnotherDaySaysSo() {
        val moved = data.copy(bookings = data.bookings.map { it.copy(date = today + 80) })
        compose.openHarpy(Routes.contract(3), moved)
        compose.onNodeWithText("Check the date").assertIsDisplayed()
        compose.screenshot("contract-other-day")
        compose.onNodeWithText("Check the date").performClick()
        compose.onNodeWithText("Edit contract").assertIsDisplayed()
    }

    @Test fun theSampleHasNothingToPointOut() {
        val sample = SampleData.create()
        assertTrue(sample.bookings.all { sample.toSettle(it, today).isEmpty() })
    }
}
