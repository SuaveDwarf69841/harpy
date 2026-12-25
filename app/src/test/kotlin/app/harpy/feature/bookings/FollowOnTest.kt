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

    @Test fun aCancelledBookingPointsOutWhatIsStillOwed() {
        val booking = data.booking(7)!!
        assertTrue(data.toSettle(booking, today).isEmpty())
        val cancelled = booking.copy(status = BookingStatus.CANCELLED)
        assertEquals(listOf("INV-0001 still asks for $600.00"), data.toSettle(cancelled, today).filter { it.what == LooseEnd.OWED }.map { it.document!!.stillOwed() })
        assertTrue(data.withInvoice { copy(status = DocumentStatus.VOID) }.toSettle(cancelled, today).none { it.what == LooseEnd.OWED })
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
