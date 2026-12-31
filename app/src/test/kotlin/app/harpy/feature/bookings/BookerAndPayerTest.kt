package app.harpy.feature.bookings

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.harpy.data.*
import app.harpy.domain.unpaidInvoices
import app.harpy.feature.clients.allBookingsOf
import app.harpy.feature.clients.canDeleteClient
import app.harpy.feature.clients.emailFor
import app.harpy.feature.clients.nextBookingFor
import app.harpy.feature.clients.otherClient
import app.harpy.feature.clients.owedBy
import app.harpy.feature.contracts.bookingsUnder
import app.harpy.feature.contracts.clausesOf
import app.harpy.feature.contracts.newContract
import app.harpy.feature.followups.toFollowUp
import app.harpy.feature.invoices.InvoiceForm
import app.harpy.feature.invoices.acceptQuote
import app.harpy.feature.invoices.billable
import app.harpy.feature.invoices.bookingsToChoose
import app.harpy.feature.invoices.coverMessage
import app.harpy.feature.invoices.goesToAnother
import app.harpy.feature.invoices.lessonsToBill
import app.harpy.feature.invoices.newInvoiceForm
import app.harpy.feature.invoices.paperFor
import app.harpy.feature.invoices.payerFor
import app.harpy.feature.invoices.quotable
import app.harpy.feature.invoices.receiptMessage
import app.harpy.feature.invoices.receiptPaper
import app.harpy.feature.invoices.reminderMessage
import app.harpy.feature.invoices.usualIncome
import app.harpy.feature.invoices.withBooking
import app.harpy.feature.invoices.withBookings
import app.harpy.feature.music.LiveApp
import app.harpy.feature.search.SearchIndex
import app.harpy.insert
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

private const val PLANNER = 1L
private const val MIA = 2L
private const val ADA = 3L

/** Mia's wedding, which a planner booked, and Mia pays for. */
private fun planned(today: Long) = HarpyData(
    settings = Settings(businessName = "Willow Harp", paymentTermDays = 14),
    clients = listOf(
        Client(PLANNER, "Jo Lim", "0400 000 010", "jo@example.com", businessName = "Perth Events Pty Ltd"),
        Client(MIA, "Mia Hart", "0400 000 020", "mia@example.com", "9 Example Lane, Perth WA 6000", invoiceEmail = "bills@example.com"),
        Client(ADA, "Ada Finch", "0400 000 030", "ada@example.com"),
    ),
    bookings = listOf(
        Booking(7, "", BookingType.WEDDING, clientId = PLANNER, invoiceClientId = MIA, date = today + 60, startMinute = 900, endMinute = 1020, travelMinutes = 30, setupMinutes = 45, venue = "Old Mill", feeCents = 90_000),
    ),
)

private fun HarpyData.with(id: Long, change: Booking.() -> Booking) = copy(bookings = bookings.map { if (it.id == id) it.change() else it })

/** The form saved as a document of its own, without a database. */
private fun HarpyData.plus(form: InvoiceForm, id: Long, change: Invoice.() -> Invoice = { this }) = form.savedInvoice().copy(id = id, number = form.invoice.kind.number(id.toInt()), status = DocumentStatus.SENT).change()
    .let { invoice -> copy(invoices = invoices + invoice, invoiceLines = invoiceLines + form.savedLines().mapIndexed { i, line -> line.copy(id = id * 10 + i, invoiceId = id) }) }

class BookerAndPayerTest {
    private val today = LocalDate.of(2026, 12, 24).toEpochDay()
    private val data = planned(today)
    private val wedding = data.booking(7)!!
    private fun HarpyData.invoice() = newInvoiceForm(quote = false, 7, null, today)
    private fun HarpyData.quote() = newInvoiceForm(quote = true, 7, null, today)

    @Test fun theInvoiceGoesToOneAndTheRestToTheOther() {
        assertEquals(MIA to PLANNER, data.invoice().invoice.clientId to data.quote().invoice.clientId)
        val sent = data.plus(data.quote(), 1).plus(data.invoice(), 2).let { it.copy(payments = listOf(Payment(1, 2, today, 20_000))) }
        val (quote, invoice) = sent.invoices
        assertEquals(listOf("Mia Hart", "9 Example Lane, Perth WA 6000", "bills@example.com"), sent.paperFor(invoice).client)
        assertEquals("Wedding on 22 February 2027 at Old Mill, booked by Jo Lim", sent.paperFor(invoice).occasion)
        assertEquals("Perth Events Pty Ltd", sent.paperFor(quote).client.first())
        assertEquals("bills@example.com" to "jo@example.com", sent.emailFor(invoice) to sent.emailFor(quote))
        assertEquals("the receipt too", "Mia Hart", sent.receiptPaper(sent.payments.single())!!.client.first())
        val messages = listOf(sent.coverMessage(invoice, today), sent.receiptMessage(sent.payments.single()), sent.unpaidInvoices(today).single().let { sent.reminderMessage(it, today) })
        messages.forEach { assertTrue(it, it.startsWith("Hi Mia Hart,") && "your wedding" !in it) }
        assertTrue(sent.coverMessage(quote, today).startsWith("Hi Jo Lim,"))
        assertEquals("who still owes", listOf(70_000L, 0L), listOf(MIA, PLANNER).map { sent.owedBy(it, today) })
    }

    @Test fun theContractIsForWhoeverBookedAndGivesThePriceThatSomebodyElsePays() {
        val contract = data.plus(data.invoice(), 1) { copy(depositCents = 30_000, depositDueDate = this@BookerAndPayerTest.today + 7) }.run { newContract(7, null, today) }
        val text = clausesOf(contract.clauses).joinToString("\n") { it.text }
        assertEquals(PLANNER, contract.clientId)
        assertTrue(text, "will play for Perth Events Pty Ltd" in text && "The fee is $900.00. A deposit of $300.00" in text)
    }

    @Test fun messagesAboutTheDayGoToWhoeverBooked() {
        val soon = data.with(7) { copy(date = this@BookerAndPayerTest.today + 5) }
        assertEquals(listOf(PLANNER), soon.toFollowUp(today).map { it.clientId })
        val message = soon.toFollowUp(today).single().message
        assertTrue(message, message.startsWith("Hi Jo Lim,") && "your wedding" !in message)
        assertTrue("nobody to write to", soon.with(7) { copy(clientId = null) }.toFollowUp(today).isEmpty())
    }

    @Test fun withoutASecondClientNothingChanges() {
        val same = data.with(7) { copy(invoiceClientId = null) }
        val booking = same.booking(7)!!
        assertEquals(Triple(PLANNER, PLANNER, false), Triple(booking.payerId, booking.contactId, booking.isPaidByAnother))
        assertEquals(listOf(PLANNER, PLANNER), listOf(same.invoice(), same.quote()).map { it.invoice.clientId })
        assertEquals("one who was chosen twice is still one", same.invoice(), data.with(7) { copy(invoiceClientId = PLANNER) }.invoice())
        assertFalse(booking.copy(invoiceClientId = PLANNER).isPaidByAnother)
        val nobody = Booking(9, date = today)
        assertEquals(Triple(null, null, false), Triple(nobody.payerId, nobody.contactId, nobody.isPaidByAnother))
    }

    @Test fun knowingOnlyWhoPaysIsEnoughForThePaperwork() {
        val payerOnly = data.with(7) { copy(clientId = null) }
        assertEquals("Wedding, Mia Hart", payerOnly.titleOf(payerOnly.booking(7)!!))
        assertEquals(listOf(MIA, MIA, MIA), listOf(payerOnly.invoice().invoice.clientId, payerOnly.quote().invoice.clientId, payerOnly.newContract(7, null, today).clientId))
    }

    @Test fun choosingTheBookingOnAnInvoiceChoosesItsClient() {
        fun start(quote: Boolean, client: Long?) = data.newInvoiceForm(quote, null, client, today)
        fun chosen(form: InvoiceForm) = listOf(data.withBooking(form, wedding), data.withBookings(form, listOf(wedding))).map { it.invoice.clientId }.distinct().single()
        assertEquals(MIA to PLANNER, chosen(start(false, null)) to chosen(start(true, null)))
        assertEquals("started from the planner's page", MIA to PLANNER, chosen(start(false, PLANNER)) to chosen(start(true, PLANNER)))
        assertEquals("anyone else was chosen on purpose", ADA to ADA, chosen(start(false, ADA)) to chosen(start(true, ADA)))
        assertEquals("one that was sent stays with who has it", PLANNER, start(false, PLANNER).let { chosen(it.copy(invoice = it.invoice.copy(id = 4))) })
        assertEquals("On this booking, you chose Mia Hart to get the invoice.", data.goesToAnother(listOf(wedding), PLANNER, "invoice"))
        assertEquals("Booked by Jo Lim. The invoice goes to Mia Hart.", data.goesToAnother(listOf(wedding), MIA, "invoice"))
        assertEquals("quotes are for whoever booked", "", data.goesToAnother(listOf(wedding), PLANNER, "quote"))
    }

    @Test fun bothFindTheBooking() {
        assertEquals(listOf(listOf(7L), listOf(7L), emptyList()), listOf(PLANNER, MIA, ADA).map { id -> data.allBookingsOf(id).map { it.id } })
        assertEquals("Invoice goes to Mia Hart" to "Booked by Jo Lim", data.otherClient(wedding, PLANNER) to data.otherClient(wedding, MIA))
        assertEquals("", data.otherClient(wedding.copy(invoiceClientId = null), PLANNER))
        assertEquals(listOf(7L, 7L, null), listOf(PLANNER, MIA, ADA).map { data.nextBookingFor(it, today, 0)?.id })
        assertEquals(listOf(true, true, false), listOf("jo lim", "mia hart", "ada finch").map { SearchIndex(data, today).find(it).bookings.any { found -> found.id == 7L } })
        assertEquals("only the one who pays", listOf(0, 1), listOf(PLANNER, MIA).map { data.billable(it, today).size })
        assertEquals("either can ask what it costs", listOf(1, 1), listOf(PLANNER, MIA).map { data.quotable(it, today).size })
        assertEquals(listOf(listOf(7L), listOf(7L)), listOf(PLANNER, MIA).map { id -> data.bookingsToChoose(id, null).map { it.id } })
        assertEquals("both are still needed", listOf(false, false, true), listOf(PLANNER, MIA, ADA).map { data.canDeleteClient(it) })
    }

    @Test fun lessonsAreForWhoeverPaysForThem() {
        val lessons = List(3) { Booking(20L + it, "", BookingType.LESSON, clientId = ADA, invoiceClientId = MIA, date = today - 21 + 7 * it, startMinute = 960, endMinute = 1005, studentId = 1) }
        val taught = data.copy(students = listOf(Student(1, ADA, "Isla", lessonCents = 5_500)), bookings = lessons)
        assertEquals(listOf("Mia Hart" to 3), taught.lessonsToBill(today).map { it.client.name to it.lessons.size })
        assertEquals("Mia pays for lessons, and Ada for nothing yet", IncomeType.LESSONS to 0, taught.usualIncome(MIA) to taught.billable(ADA, today).size)
        val invoice = taught.newInvoiceForm(quote = false, null, MIA, today, toBill = true)
        assertEquals(listOf(20L, 21L, 22L) to 16_500L, invoice.covers to invoice.savedLines().sumOf { it.quantity * it.unitCents })
    }

    @Test fun oneFormNeverHasTheSameClientTwice() {
        val form = BookingForm(wedding)
        assertEquals(listOf(ADA, null, null), listOf(ADA, PLANNER, null).map { form.withPayer(it).booking.invoiceClientId })
        val typed = form.copy(newPayer = Client(name = " "))
        assertEquals("Add a name for who the invoice goes to, or choose the same client.", typed.problem())
        assertEquals("choosing one lets go of who was typed", "" to null, typed.withPayer(ADA).let { it.problem() to it.newPayer })
        assertEquals("another booker doesn't change who pays", MIA, form.withClient(ADA, emptyList()).booking.invoiceClientId)
        assertEquals(UNSAVED_CLIENT to UNSAVED_PAYER, form.copy(newClient = Client(name = "Bea"), newPayer = Client(name = "Cy")).withUnsaved().let { it.clientId to it.invoiceClientId })
        assertEquals(wedding, form.withUnsaved())
    }

    @Test fun theRestOfARunFollows() {
        val next = wedding.copy(id = 8, seriesId = 5, date = wedding.date + 7)
        fun after(change: Booking.() -> Booking) = next.withSameChange(wedding, wedding.change()).let { it.clientId to it.invoiceClientId }
        assertEquals(PLANNER to ADA, after { copy(invoiceClientId = ADA) })
        assertEquals(PLANNER to null, after { copy(invoiceClientId = null) })
        assertEquals("nothing about clients", PLANNER to MIA, after { copy(venue = "Town Hall") })
        assertEquals("one that differed already keeps its own", PLANNER to ADA, next.copy(invoiceClientId = ADA).withSameChange(wedding, wedding.copy(invoiceClientId = null)).let { it.clientId to it.invoiceClientId })
        assertEquals("whoever paid turns out to have booked it", MIA to null, after { copy(clientId = MIA, invoiceClientId = null) })
        assertEquals("never the same one twice", ADA to null, next.copy(invoiceClientId = ADA).withSameChange(wedding, wedding.copy(clientId = ADA)).let { it.clientId to it.invoiceClientId })
        val again = data.bookings.again(wedding.copy(status = BookingStatus.COMPLETED), today).booking
        assertEquals("booked again by the same planner", PLANNER to MIA, again.clientId to again.invoiceClientId)
    }

    private val sent = data.plus(data.quote(), 1).plus(data.invoice(), 2).let { it.copy(contracts = listOf(it.newContract(7, null, today).copy(id = 3))) }
    private fun HarpyData.change(newClient: Client? = null, newPayer: Client? = null, change: Booking.() -> Booking) = booking(7)!!.let { followOn(listOf(it to it.change()), today, newClient, newPayer) }
    private fun FollowOn.names() = madeOut.toSortedMap().mapValues { it.value.name }

    @Test fun openPaperworkFollowsWhicheverClientChanged() {
        val payer = sent.change { copy(invoiceClientId = ADA) }
        assertEquals(mapOf(2L to "Ada Finch") to emptyList<Contract>(), payer.names() to payer.contracts)
        assertEquals("INV-0002 would be made out to Ada Finch instead of Mia Hart. You've already sent it, so send it again afterwards.", sent.describe(payer))
        val booker = sent.change { copy(clientId = ADA) }
        assertEquals(mapOf(1L to "Ada Finch") to listOf(ADA), booker.names() to booker.contracts.map { it.clientId })
        assertEquals("both, and each to its own", mapOf(1L to "Mia Hart", 2L to "Jo Lim"), sent.change { copy(clientId = MIA, invoiceClientId = PLANNER) }.names())
        assertEquals("back to one client", mapOf(2L to "Jo Lim"), sent.change { copy(invoiceClientId = null) }.names())
        assertEquals("some of it is paid", emptyMap<Long, String>(), sent.copy(payments = listOf(Payment(1, 2, today, 100))).change { copy(invoiceClientId = ADA) }.names())
        assertEquals("the harpist sent it to somebody else", emptyMap<Long, String>(), sent.copy(invoices = sent.invoices.map { it.copy(clientId = ADA) }).change { copy(invoiceClientId = null) }.names())
        val typed = sent.change(Client(name = "Bea Lark"), Client(name = "Cy Dunn")) { copy(clientId = UNSAVED_CLIENT, invoiceClientId = UNSAVED_PAYER) }
        assertEquals(mapOf(1L to "Bea Lark", 2L to "Cy Dunn") to listOf(UNSAVED_CLIENT), typed.names() to typed.contracts.map { it.clientId })
    }

    /** One client can turn into two after everything was sent. */
    @Test fun choosingWhoPaysAfterwardsMovesOnlyTheInvoice() {
        val one = data.with(7) { copy(invoiceClientId = null) }
        val before = one.plus(one.quote(), 1).plus(one.invoice(), 2).let { it.copy(contracts = listOf(it.newContract(7, null, today).copy(id = 3))) }
        val change = before.change { copy(invoiceClientId = MIA) }
        assertEquals(mapOf(2L to "Mia Hart") to emptyList<Contract>(), change.names() to change.contracts)
        val after = before.with(7) { copy(invoiceClientId = MIA) }
        assertEquals("the contract is still about it", listOf(7L), after.bookingsUnder(after.contracts.single()).map { it.id })
    }
}

/** The same through the real database. */
@RunWith(RobolectricTestRunner::class)
class BookerAndPayerSavedTest {
    private val today = 20_000L
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), HarpyDb::class.java).build()

    @After fun close() = db.close()

    private suspend fun open(): HarpyData = planned(today).let { db.insert(it); db.load() }

    @Test fun bothCanBeNew() = runBlocking {
        val id = db.save(BookingForm(Booking(date = today), newClient = Client(name = " Jo Lim "), everyWeeks = 1, times = 3, newPayer = Client(name = " Mia Hart", businessName = "Hart Trust ")))
        val saved = db.load()
        val (jo, mia) = listOf("Jo Lim", "Mia Hart").map { name -> saved.clients.single { it.name == name } }
        assertEquals(3, saved.bookings.size)
        assertTrue(saved.bookings.all { it.clientId == jo.id && it.invoiceClientId == mia.id })
        assertEquals("Hart Trust", mia.businessName)
        db.save(BookingForm(saved.booking(id)!!).withPayer(jo.id), wholeRun = true)
        assertTrue("one client again, all the way", db.load().bookings.all { it.invoiceClientId == null })
    }

    @Test fun whoPaysCanTurnOutToHaveBooked() = runBlocking {
        val wedding = open().booking(7)!!
        db.save(BookingForm(wedding).withClient(MIA, emptyList()))
        assertEquals("kept once, so another booker later on gets the invoice as well", MIA to null, db.load().booking(7)!!.let { it.clientId to it.invoiceClientId })
    }

    @Test fun anAcceptedQuoteIsInvoicedToWhoeverPays() = runBlocking {
        val data = open()
        val quote = data.newInvoiceForm(quote = true, 7, null, today).let { db.invoices().save(it.savedInvoice(), it.savedLines(), it.covers) }
        assertEquals("Mia Hart", db.load().let { it.payerFor(it.invoice(quote)!!) }!!.name)
        val invoice = db.acceptQuote(quote, today)
        assertEquals(PLANNER to MIA, db.load().let { it.invoice(quote)!!.clientId to it.invoice(invoice)!!.clientId })
        // A quote that went to somebody else altogether is theirs to pay.
        val other = db.invoices().save(Invoice(kind = DocumentKind.QUOTE, clientId = ADA, bookingId = 7, issueDate = today, dueDate = today + 14), emptyList())
        assertEquals(ADA, db.acceptQuote(other, today).let { db.load().invoice(it)!!.clientId })
    }

    @Test fun openPaperworkIsMadeOutToTheNewClients() = runBlocking {
        val data = open()
        listOf(true, false).forEach { quote -> data.newInvoiceForm(quote, 7, null, today).let { db.invoices().save(it.savedInvoice(), it.savedLines(), it.covers) } }
        db.contracts().save(db.load().newContract(7, null, today))
        val before = db.load()
        val form = BookingForm(before.booking(7)!!, newClient = Client(name = "Bea Lark"), newPayer = Client(name = "Cy Dunn"))
        val follow = before.followOn(listOf(form.booking to form.withUnsaved()), today, form.newClient, form.newPayer)
        db.save(form, followOn = follow)
        val after = db.load()
        fun name(id: Long?) = after.client(id)!!.name
        assertEquals("Bea Lark" to "Cy Dunn", after.booking(7)!!.let { name(it.clientId) to name(it.invoiceClientId) })
        assertEquals(mapOf(DocumentKind.QUOTE to "Bea Lark", DocumentKind.INVOICE to "Cy Dunn"), after.invoices.associate { it.kind to name(it.clientId) })
        assertEquals("Bea Lark", name(after.contracts.single().clientId))
    }

    @Test fun whoeverGetsAnInvoiceCantBeDeleted() = runBlocking {
        val data = open()
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { db.clients().delete(data.client(MIA)!!) } }
        assertEquals(3, db.load().clients.size)
        db.save(BookingForm(data.booking(7)!!).withPayer(null))
        db.clients().delete(data.client(MIA)!!)
        assertNull(db.load().client(MIA))
    }
}

@RunWith(RobolectricTestRunner::class)
class BookerAndPayerScreensTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val data = planned(today)

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun type(label: String, text: String) = compose.onAllNodes(hasSetTextAction() and hasText(label)).onLast().performScrollTo().performTextInput(text)

    @Test fun choosingWhoGetsTheInvoice() {
        val app = LiveApp(compose, Routes.editBooking(date = today + 9), data.copy(bookings = emptyList()))
        compose.onNodeWithText("Booked by").assertExists()
        compose.onNodeWithText("Invoice goes to").assertExists()
        compose.onNodeWithText("The same client").performScrollTo().assertIsDisplayed()
        compose.screenshot("booked-by-new")
        tap("Choose a client")
        compose.onNodeWithText("Jo Lim (Perth Events Pty Ltd)").performClick()
        tap("The same client")
        compose.onNodeWithText("Who gets the invoice?").assertIsDisplayed()
        compose.onNodeWithText("No client").assertDoesNotExist()
        compose.onNodeWithText("Mia Hart").performClick()
        compose.onNodeWithText("Leave empty to call it “Wedding, Jo Lim”").assertExists()
        compose.screenshot("booked-by-chosen")
        compose.onNodeWithText("Add booking").performClick()
        val saved = app.until { it.bookings.isNotEmpty() }.bookings.single()
        assertEquals(PLANNER to MIA, saved.clientId to saved.invoiceClientId)
        app.untilShown("Get ready")
        compose.onNodeWithText("Gets the invoice", substring = true).performScrollTo()
        compose.screenshot("booked-by-saved")
    }

    @Test fun someoneNewCanGetTheInvoice() {
        val app = LiveApp(compose, Routes.editBooking(7), data.with(7) { copy(invoiceClientId = null) })
        tap("The same client")
        compose.onNodeWithText("Add a new client").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Add a name for who the invoice goes to, or choose the same client.").assertExists()
        type("Name", "ada finch")
        compose.onNodeWithText("Add a name for who the invoice goes to, or choose the same client.").assertDoesNotExist()
        compose.onNodeWithText("You already have a client called Ada Finch.").assertExists()
        type("Name", " and family")
        type("Business name", "Finch Family Trust")
        type("Email", "trust@example.com")
        compose.onNodeWithText("Invoice goes to").performScrollTo()
        compose.screenshot("booked-by-someone-new")
        compose.onNodeWithText("Save").performClick()
        val after = app.until { it.clients.size == 4 }
        val payer = after.client(after.booking(7)!!.invoiceClientId)!!
        assertEquals(listOf("ada finch and family", "Finch Family Trust", "trust@example.com"), listOf(payer.name, payer.businessName, payer.email))
        assertEquals(PLANNER, after.booking(7)!!.clientId)
    }

    @Test fun goingBackToOneClient() {
        val app = LiveApp(compose, Routes.editBooking(7), data)
        tap("Mia Hart")
        compose.onNodeWithText("The same client").performClick()
        compose.onNodeWithText("The same client").assertExists()
        compose.onNodeWithText("Save").performClick()
        assertNull(app.until { it.booking(7)!!.invoiceClientId == null }.booking(7)!!.invoiceClientId)
    }

    @Test fun theBookingShowsBoth() {
        compose.openHarpy(Routes.booking(7), data)
        compose.onNodeWithText("Booked you", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Gets the invoice", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("bills@example.com", substring = true).assertExists()
        compose.screenshot("booked-by-page")
        tap("Add invoice")
        compose.onNodeWithText("Booked by Jo Lim. The invoice goes to Mia Hart.").assertExists()
        compose.screenshot("booked-by-invoice")
    }

    @Test fun theBookingShowsBothDark() {
        compose.openHarpy(Routes.booking(7), data, dark = true)
        compose.onNodeWithText("Mia Hart").performScrollTo()
        compose.screenshot("booked-by-page-dark")
    }

    @Test fun whenNobodyHasSaidWhoBooked() {
        compose.openHarpy(Routes.booking(7), data.with(7) { copy(clientId = null) })
        compose.onNodeWithText("Who booked you?").performScrollTo().assertIsDisplayed()
        compose.screenshot("booked-by-nobody")
        tap("Who booked you?")
        compose.onNodeWithText("Choose a client").assertExists()
        compose.onNodeWithText("Mia Hart").assertExists()
    }

    @Test fun largeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.editBooking(7), data)
        compose.onNodeWithText("Invoice goes to").performScrollTo()
        compose.screenshot("large-booked-by-form")
        tap("Mia Hart")
        compose.onNodeWithText("The same client").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed().performClick()
    }

    @Test fun largeTextOnThePage() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.booking(7), data)
        compose.onNodeWithText("Mia Hart").performScrollTo()
        compose.screenshot("large-booked-by-page")
    }

    @Test fun theirOwnPageSaysWhoTheOtherOneIs() {
        compose.openHarpy(Routes.client(MIA), data)
        compose.onNodeWithText("Booked by Jo Lim", substring = true).performScrollTo().assertIsDisplayed()
        compose.screenshot("booked-by-client")
        compose.onNodeWithContentDescription("Edit client").performClick()
        compose.onNodeWithText("Delete client").assertDoesNotExist()
    }

    @Test fun acceptingAQuoteSaysWhereTheInvoiceGoes() {
        val quoted = data.with(7) { copy(status = BookingStatus.ENQUIRY) }.let { it.plus(it.newInvoiceForm(quote = true, 7, null, today), 1) }
        compose.openHarpy(Routes.invoice(1), quoted)
        compose.onNodeWithText("Accepted: make the invoice").performClick()
        compose.onNodeWithText("The invoice goes to Mia Hart.", substring = true).assertIsDisplayed()
        compose.screenshot("booked-by-accept")
    }

    @Test fun anotherPayerAsksAboutTheOpenInvoice() {
        val sent = data.plus(data.newInvoiceForm(quote = false, 7, null, today), 1)
        val app = LiveApp(compose, Routes.editBooking(7), sent)
        tap("Mia Hart")
        compose.onNodeWithText("Ada Finch").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("INV-0001 would be made out to Ada Finch instead of Mia Hart.", substring = true).assertIsDisplayed()
        compose.screenshot("booked-by-follow-on")
        compose.onNodeWithText("Change it").performClick()
        val after = app.until { it.invoices.single().clientId == ADA }
        assertEquals(PLANNER to ADA, after.booking(7)!!.let { it.clientId to it.invoiceClientId })
    }
}
