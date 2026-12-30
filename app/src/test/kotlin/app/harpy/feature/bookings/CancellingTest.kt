package app.harpy.feature.bookings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.IdlingPolicies
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Contract
import app.harpy.data.ContractStatus
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.InvoiceBooking
import app.harpy.data.InvoiceLine
import app.harpy.data.Payment
import app.harpy.data.Student
import app.harpy.domain.summarise
import app.harpy.feature.invoices.InvoiceForm
import app.harpy.feature.invoices.LineForm
import app.harpy.feature.invoices.LineKind
import app.harpy.feature.invoices.asDates
import app.harpy.feature.invoices.newInvoiceForm
import app.harpy.feature.invoices.travelLine
import app.harpy.feature.invoices.withBookings
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class CancellingTest {
    @get:Rule val compose = createComposeRule()
    @Before fun impatient() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val today = LocalDate.now().toEpochDay()

    /** Priya's wedding, with a deposit paid, a signed contract, and a second quote for an extra hour that she never answered. */
    private val wedding = SampleData.create().let {
        it.copy(
            bookings = it.bookings.map { b -> if (b.id == 1L) b.copy(status = BookingStatus.CANCELLED) else b },
            invoices = it.invoices + Invoice(6, DocumentKind.QUOTE, "Q-0002", DocumentStatus.SENT, IncomeType.EVENTS, 1, 1, today - 3, today + 1),
            invoiceLines = it.invoiceLines + InvoiceLine(7, 6, "An extra hour", 1, 20_000),
            contracts = listOf(Contract(1, 1, 1, status = ContractStatus.SIGNED, date = today - 30, signerName = "Priya Nair", signedDate = today - 29)),
        )
    }

    /** Three lessons on one invoice, the last of them still to come. */
    private val days = listOf(today - 8, today - 1, today + 6)
    private fun lessons(status: DocumentStatus, last: BookingStatus = BookingStatus.CANCELLED) = SampleData.create().let {
        it.copy(
            bookings = it.bookings + days.mapIndexed { i, day ->
                Booking(10L + i, type = BookingType.LESSON, clientId = 2, date = day, startMinute = 960, endMinute = 1005, studentId = 1, status = if (i == 2) last else BookingStatus.CONFIRMED)
            },
            invoices = it.invoices + Invoice(6, DocumentKind.INVOICE, "INV-0005", status, IncomeType.LESSONS, 2, null, today - 1, today + 13),
            invoiceLines = it.invoiceLines + InvoiceLine(7, 6, "Harp lesson, Isla, 45 min\n${days.asDates()}", 3, 6_000),
            invoiceBookings = listOf(InvoiceBooking(6, 10), InvoiceBooking(6, 11), InvoiceBooking(6, 12)),
        )
    }

    private fun HarpyData.steps(id: Long) = toSettle(booking(id)!!, today).map { it.what }

    @Test fun everyLooseEndIsListedAndNothingElse() {
        assertEquals(listOf(LooseEnd.OWED, LooseEnd.QUOTE, LooseEnd.CONTRACT, LooseEnd.PAID), wedding.steps(1))
        val booked = wedding.copy(bookings = SampleData.create().bookings)
        assertTrue("only once it's cancelled", booked.steps(1).isEmpty())
        val settled = wedding.copy(
            invoices = wedding.invoices.map { if (it.id == 1L) it.copy(status = DocumentStatus.VOID) else if (it.id == 6L) it.copy(status = DocumentStatus.DECLINED) else it },
            contracts = wedding.contracts.map { it.copy(status = ContractStatus.CANCELLED) },
        )
        assertEquals("a deposit that's kept stays in view", listOf(LooseEnd.PAID), settled.steps(1))
        val draft = SampleData.create().let { d -> d.copy(bookings = d.bookings.map { it.copy(status = BookingStatus.CANCELLED) }) }
        assertEquals(listOf(LooseEnd.DRAFT), draft.steps(3))
        assertEquals(listOf(LooseEnd.SHARED), lessons(DocumentStatus.SENT).steps(12))
        assertTrue(lessons(DocumentStatus.VOID).steps(12).isEmpty())
    }

    @Test fun aWeddingIsSettledOneChoiceAtATime() {
        val app = LiveApp(compose, Routes.booking(1), wedding)
        compose.onNodeWithText("INV-0001 still asks for $893.00").performScrollTo().assertIsDisplayed()
        compose.screenshot("cancelled")
        compose.onNodeWithText("Record a refund").performScrollTo()
        compose.screenshot("cancelled-2")
        compose.onNodeWithText("Void it").performScrollTo().performClick()
        val voided = app.until { it.invoice(1)!!.status == DocumentStatus.VOID }
        assertEquals("one tap settles one thing", DocumentStatus.SENT, voided.invoices.single { it.number == "Q-0002" }.status)
        assertEquals(1, voided.paymentsOf(1).size)

        compose.onNodeWithText("Close it").performScrollTo().performClick()
        app.until { data -> data.invoices.single { it.number == "Q-0002" }.status == DocumentStatus.DECLINED }
        compose.onNodeWithText("Mark as cancelled").performScrollTo().performClick()
        app.until { it.contracts.single().status == ContractStatus.CANCELLED }

        compose.onNodeWithText("They've paid you $300.00").performScrollTo()
        compose.screenshot("cancelled-kept")
        compose.onNodeWithText("Record a refund").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Amount")).performTextInput("200")
        compose.onNodeWithText("Save").performClick()
        val refunded = app.until { it.paymentsOf(1).size == 2 }
        assertEquals(10_000L, refunded.summarise(refunded.invoice(1)!!, today).paidCents)
        app.untilShown("They've paid you $100.00")
    }

    @Test fun oneLessonComesOffAnInvoiceForSeveral() {
        val app = LiveApp(compose, Routes.booking(12), lessons(DocumentStatus.SENT))
        compose.onNodeWithText("INV-0005 charges for this one too").performScrollTo().assertIsDisplayed()
        compose.screenshot("cancelled-lesson")
        compose.onNodeWithText("Take it off").performScrollTo().performClick()
        val after = app.until { it.bookingsOn(6).size == 2 }
        val line = after.linesOf(6).single()
        assertEquals("Harp lesson, Isla, 45 min\n${days.take(2).asDates()}", line.description)
        assertEquals(2 to 6_000L, line.quantity to line.unitCents)
        assertEquals("still sent, with the same number", DocumentStatus.SENT to "INV-0005", after.invoice(6)!!.let { it.status to it.number })
        // On to the invoice, ready to send again.
        app.untilShown("$120.00")
        compose.onNodeWithText("Your client has the old one").assertIsDisplayed()
        compose.screenshot("changed-since-sent")
        compose.onAllNodesWithText("Take it off").assertCountEquals(0)
    }

    @Test fun aLessonMadeUpAnotherDayStaysOnItsInvoice() {
        val app = LiveApp(compose, Routes.booking(12), lessons(DocumentStatus.SENT))
        compose.onNodeWithText("Making it up another day?").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Choose a day").performScrollTo().performClick()
        app.untilShown("Choose another day")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Choose the date.").assertIsDisplayed()
        assertEquals("nothing changes before then", BookingStatus.CANCELLED, app.load().booking(12)!!.status)
        compose.screenshot("another-day")
    }

    @Test fun aLessonComesOffAQuoteForSeveralInsteadOfClosingIt() {
        val quoted = lessons(DocumentStatus.SENT).let { d -> d.copy(invoices = d.invoices.map { if (it.id == 6L) it.copy(kind = DocumentKind.QUOTE, number = "Q-0002") else it }) }
        assertEquals(listOf(LooseEnd.SHARED), quoted.steps(12))
        val allOff = quoted.copy(bookings = quoted.bookings.map { if (it.id in 10L..12L) it.copy(status = BookingStatus.CANCELLED) else it })
        assertEquals("nothing left to say yes to", listOf(LooseEnd.QUOTE), allOff.steps(12))
    }

    @Test fun aHolidayTakesSeveralOffAtOnce() {
        val two = lessons(DocumentStatus.SENT).let { d -> d.copy(bookings = d.bookings.map { if (it.id == 11L) it.copy(status = BookingStatus.CANCELLED) else it }) }
        val app = LiveApp(compose, Routes.booking(12), two)
        compose.onNodeWithText("It covers 3 bookings, and 2 are cancelled.", substring = true).performScrollTo().assertIsDisplayed()
        compose.screenshot("cancelled-lessons")
        compose.onNodeWithText("Take the 2 off").performScrollTo().performClick()
        val after = app.until { it.bookingsOn(6).size == 1 }
        assertEquals("Harp lesson, Isla, 45 min\n${days.take(1).asDates()}" to 1, after.linesOf(6).single().let { it.description to it.quantity })
        app.untilShown("$60.00")
    }

    @Test fun anInvoiceWithNothingLeftOnItIsSettledWhole() {
        fun allOff(status: DocumentStatus) = lessons(status).let { d -> d.copy(bookings = d.bookings.map { if (it.id in 10L..12L) it.copy(status = BookingStatus.CANCELLED) else it }) }
        assertEquals(listOf(LooseEnd.OWED), allOff(DocumentStatus.SENT).steps(12))
        assertEquals(listOf(LooseEnd.DRAFT), allOff(DocumentStatus.DRAFT).steps(12))
        val paid = allOff(DocumentStatus.SENT).let { it.copy(payments = it.payments + Payment(20, 6, today, 18_000)) }
        assertEquals(listOf(LooseEnd.PAID), paid.steps(12))
    }

    @Test fun changingASentInvoiceOffersToSendItAgain() {
        val app = LiveApp(compose, Routes.invoice(1))
        app.write { invoices().save(Payment(invoiceId = 1, date = today, amountCents = 5_000)) }
        app.untilShown("Payments")
        compose.onAllNodesWithText("Your client has the old one").assertCountEquals(0)

        compose.onNodeWithContentDescription("Edit invoice").performClick()
        app.untilShown("Edit INV-0001")
        compose.onNodeWithText("Note to client").performScrollTo().performTextInput("See you there")
        compose.onNodeWithText("Save").performClick()
        app.untilShown("Your client has the old one")
        // Putting it back as it was means they have the right one after all.
        app.write { invoices().update(app.load().invoice(1)!!.copy(notes = "")) }
        app.settle()
        compose.onAllNodesWithText("Your client has the old one").assertCountEquals(0)
    }

    @Test fun sendingItAgainFromThePreviewIsEnough() {
        val app = LiveApp(compose, Routes.invoice(1))
        app.write { invoices().update(app.load().invoice(1)!!.copy(notes = "See you there")) }
        app.untilShown("Your client has the old one")
        compose.onNodeWithText("Preview").performClick()
        app.untilShown("Send as PDF")
        compose.onNodeWithText("Send as PDF").performClick()
        app.settle()
        compose.onNodeWithContentDescription("Back").performClick()
        app.untilShown("Preview")
        compose.onAllNodesWithText("Your client has the old one").assertCountEquals(0)
    }

    @Test fun aLineWrittenByHandIsLeftForTheHarpistToChange() {
        val data = lessons(DocumentStatus.SENT).let { d -> d.copy(invoiceLines = d.invoiceLines.map { if (it.invoiceId == 6L) it.copy(description = "Isla's lessons", quantity = 1, unitCents = 12_000) else it } + InvoiceLine(8, 6, "Sheet music", 1, 1_500)) }
        val app = LiveApp(compose, Routes.booking(12), data)
        compose.onNodeWithText("Take it off").performScrollTo().performClick()
        val after = app.until { it.bookingsOn(6).size == 2 }
        assertEquals(listOf("Isla's lessons" to 12_000L, "Sheet music" to 1_500L), after.linesOf(6).map { it.description to it.unitCents })
        app.untilShown("Edit INV-0005")
        compose.onNodeWithContentDescription("Back").performClick()
        app.untilShown("INV-0005")
        compose.onAllNodesWithText("Your client has the old one").assertCountEquals(0)
    }

    @Test fun anUnsentInvoiceCanBeDeletedAndPutBack() {
        val data = SampleData.create().let { d -> d.copy(bookings = d.bookings.map { if (it.id == 3L) it.copy(status = BookingStatus.CANCELLED) else it }) }
        val app = LiveApp(compose, Routes.booking(3), data)
        compose.onNodeWithText("Delete it").performScrollTo().performClick()
        app.until { it.invoice(4) == null }
        app.untilShown("Put back")
        compose.onNodeWithText("Put back").performClick()
        app.until { it.invoice(4) != null }
    }

    @Test fun aMakeUpGetsItsDayOnTheInvoiceAndTravelStaysAsItWas() {
        // Isla and Finn share a drive of 10 km each week, and Isla makes one up on a Saturday.
        val plain = lessons(DocumentStatus.SENT)
        val both = plain.copy(
            settings = plain.settings.copy(travelFeeCentsPerKm = 100), students = plain.students.filter { it.id == 1L } + Student(2, 2, "Finn"),
            bookings = plain.bookings.filter { it.id < 10 } + days.flatMapIndexed { i, day -> listOf(10L + i, 20L + i).map { Booking(it, type = BookingType.LESSON, clientId = 2, date = day, startMinute = if (it < 20) 960 else 1005, endMinute = if (it < 20) 1005 else 1050, studentId = if (it < 20) 1 else 2, returnKmTenths = 100) } },
            invoices = plain.invoices.filter { it.id != 6L }, invoiceLines = plain.invoiceLines.filter { it.invoiceId != 6L }, invoiceBookings = emptyList(),
        )
        fun written(change: InvoiceForm.() -> InvoiceForm): HarpyData = both.withBookings(both.newInvoiceForm(false, null, 2, today), both.bookings.filter { it.id >= 10 }).change().let { form ->
            both.copy(
                invoices = both.invoices + form.savedInvoice().copy(id = 6, number = "INV-0005", status = DocumentStatus.SENT),
                invoiceLines = both.invoiceLines + form.savedLines().mapIndexed { i, line -> line.copy(id = 70L + i, invoiceId = 6, position = i) }, invoiceBookings = form.covers.map { InvoiceBooking(6, it) },
            )
        }
        fun travelOn(lines: List<InvoiceLine>) = lines.filter { it.description.startsWith("Travel") }.map { it.description to it.unitCents }
        fun InvoiceForm.travel(change: LineForm.() -> LineForm) = editLine(lines.single { it.kind == LineKind.TRAVEL }.key, change)
        val before = "one drive a week" to written { this }
        val each = "each on its own, as Harpy used to" to written { travel { travelLine(600, 100).copy(key = key) } }
        val none = "taken off by the harpist" to written { copy(lines = lines.filter { it.kind != LineKind.TRAVEL }) }
        for ((what, data) in listOf(before, each, none)) {
            val lesson = data.booking(12)!!
            val form = data.followOn(listOf(lesson.copy(status = BookingStatus.CANCELLED) to lesson.copy(date = today + 8)), today).dates.single()
            assertEquals(what, "Harp lesson, Isla, 45 min\n${(days.take(2) + (today + 8)).asDates()}", form.savedLines().first().description)
            assertEquals(what, travelOn(data.linesOf(6)), travelOn(form.savedLines()))
        }
        fun without(data: HarpyData, id: Long) = data.copy(bookings = data.bookings.map { if (it.id == id) it.copy(status = BookingStatus.CANCELLED) else it }).let { travelOn(it.takeCancelledOff(it.invoice(6)!!).form.savedLines()) }
        assertEquals("Finn's still needs the drive", listOf("Travel, 30 km" to 3_000L), without(before.second, 12))
        assertEquals(listOf("Travel, 50 km" to 5_000L), without(each.second, 12))
        assertEquals("and it doesn't come back", emptyList<Any>(), without(none.second, 12))
    }

    @Test fun movingALessonChangesTheDayOnItsInvoice() {
        val data = lessons(DocumentStatus.DRAFT, last = BookingStatus.CONFIRMED)
        val lesson = data.booking(12)!!
        val moved = listOf(lesson to lesson.copy(date = today + 8))
        val follow = data.followOn(moved, today)
        val form = follow.dates.single()
        assertEquals("Harp lesson, Isla, 45 min\n${(days.take(2) + (today + 8)).asDates()}", form.savedLines().single().description)
        assertEquals("INV-0005 lists the days it's for, so it would get the new date.", data.describe(follow))
        assertTrue(lessons(DocumentStatus.SENT, BookingStatus.CONFIRMED).let { it.describe(it.followOn(moved, today)) }.endsWith("You've already sent it, so send it again afterwards."))

        assertTrue("a longer lesson may cost more, which is not for Harpy to say", data.followOn(listOf(lesson to lesson.copy(date = today + 8, endMinute = 1020)), today).isEmpty)
        assertTrue("only the time changed", data.followOn(listOf(lesson to lesson.copy(startMinute = 900, endMinute = 945)), today).isEmpty)
        val reworded = data.copy(invoiceLines = data.invoiceLines.map { if (it.invoiceId == 6L) it.copy(description = "Isla's December lessons") else it })
        assertTrue("the harpist's own words are left alone", reworded.followOn(moved, today).isEmpty)
    }

    @Test fun inTheDark() {
        compose.openHarpy(Routes.booking(1), wedding, dark = true)
        compose.screenshot("cancelled-dark")
    }

    @Test fun largestText() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h640dp-xhdpi")
        compose.openHarpy(Routes.booking(1), wedding)
        compose.onNodeWithText("Void it").performScrollTo()
        compose.screenshot("cancelled-large")
    }
}
