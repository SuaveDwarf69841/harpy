package app.harpy.feature.invoices

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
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
import app.harpy.data.Client
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.InvoiceLine
import app.harpy.data.ServicePackage
import app.harpy.data.Student
import app.harpy.domain.asShortDate
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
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
class LessonBillingScreensTest {
    @get:Rule val compose = createComposeRule()
    @Before fun impatient() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val today = LocalDate.now().toEpochDay()
    private fun lesson(id: Long, date: Long, student: Long, client: Long) =
        Booking(id, type = BookingType.LESSON, clientId = client, date = date, startMinute = 960, endMinute = 1005, studentId = student)

    /** Mia has had four lessons this month and has two to come. Tom's daughter was last invoiced eight days ago and has had one since. */
    private val data = SampleData.create().let {
        it.copy(
            clients = it.clients + Client(4, "Mia Hart", "0400 000 004", "mia@example.com", greetingName = "Mia"),
            students = it.students + Student(2, 4, "Mia Hart", "Grade 4"),
            bookings = it.bookings + (0..5).map { i -> lesson(10L + i, today - 23 + 7 * i, 2, 4) } + lesson(20, today - 4, 1, 2) + lesson(21, today - 11, 1, 2),
        )
    }

    private fun popup(name: String) = compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/$name.png")

    private fun large() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h640dp-xhdpi")
    }

    @Test fun aMonthOfLessonsGoesOnOneInvoice() {
        val app = LiveApp(compose, Routes.LESSONS_TO_BILL, data)
        compose.screenshot("lessons-to-bill")
        compose.onAllNodesWithText("Make invoice").onFirst().performClick()
        compose.onNodeWithText("For 4 lessons").assertIsDisplayed()
        compose.screenshot("lesson-invoice")

        // The last one ran free, and next week's is paid for early.
        compose.onNodeWithText("Change").performClick()
        popup("lesson-choice")
        compose.onNodeWithText((today - 2).asShortDate(today), substring = true).performScrollTo().performClick()
        compose.onNodeWithText((today + 5).asShortDate(today), substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Use 4").performClick()
        compose.onNode(hasSetTextAction() and hasText("Price each")).performScrollTo().performTextInput("60")
        compose.onAllNodesWithText("$240.00").onFirst().performScrollTo().assertIsDisplayed()
        compose.screenshot("lesson-invoice-priced")
        compose.onNodeWithText("Save draft").performClick()

        val saved = app.until { it.invoices.size == 6 }
        val invoice = saved.invoices.maxBy { it.id }
        assertEquals(listOf(10L, 11L, 12L, 14L), saved.bookingsOn(invoice.id).map { it.id })
        app.untilShown(invoice.number)
        compose.screenshot("lesson-invoice-saved")
        compose.onAllNodesWithText("Lesson, Mia Hart").assertCountEquals(4)

        // Only the free one is left to ask about.
        assertEquals(listOf(13L), saved.lessonsToBill(today).single { it.client.id == 4L }.lessons.map { it.id })
        compose.onNodeWithContentDescription("Edit invoice").performClick()
        compose.onNodeWithText("For 4 lessons").assertIsDisplayed()
    }

    @Test fun aTermIsQuotedTogetherAndAccepted() {
        val term = data.copy(
            bookings = data.bookings + (0..3).map { i -> lesson(30L + i, today + 20 + 7 * i, 2, 4).copy(status = BookingStatus.ENQUIRY, seriesId = 7) },
            students = data.students.map { if (it.id == 2L) it.copy(lessonCents = 6_000) else it },
        )
        val app = LiveApp(compose, Routes.booking(30), term)
        compose.onNodeWithText("Add quote").performScrollTo().performClick()
        compose.onNodeWithText("For 4 lessons").assertIsDisplayed()
        compose.screenshot("term-quote")
        compose.onNodeWithText("Change").performClick()
        popup("term-quote-choice")
        compose.onNodeWithText((today + 41).asShortDate(today), substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Use 3").performClick()
        compose.onNodeWithText("Save draft").performClick()
        val quote = app.until { it.invoices.size == 6 }.invoices.maxBy { it.id }
        assertEquals(DocumentKind.QUOTE to listOf(30L, 31L, 32L), quote.kind to app.load().bookingsOn(quote.id).map { it.id })
        app.untilShown(quote.number)
        compose.onNodeWithText("Mark as sent").performClick()
        app.untilShown("Accepted: make the invoice")
        compose.screenshot("term-quote-sent")
        compose.onNodeWithText("Accepted: make the invoice").performClick()
        compose.onNodeWithText("and its 3 bookings as confirmed", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Make invoice").performClick()
        val after = app.until { it.invoices.size == 7 }
        val invoice = after.invoices.maxBy { it.id }
        assertEquals(listOf(30L, 31L, 32L), after.bookingsOn(invoice.id).map { it.id })
        assertEquals(listOf(BookingStatus.CONFIRMED, BookingStatus.CONFIRMED, BookingStatus.CONFIRMED, BookingStatus.ENQUIRY), (30L..33).map { after.booking(it)!!.status })
        assertEquals(18_000L, after.linesOf(invoice.id).sumOf { it.quantity * it.unitCents })
    }

    @Test fun aClientsQuoteOffersWhatIsComingUp() {
        compose.openHarpy(Routes.editInvoice(quote = true, clientId = 4), data)
        compose.onNodeWithText("2 lessons coming up").assertIsDisplayed()
        compose.screenshot("quote-for-client")
        compose.onNodeWithText("Choose lessons").performClick()
        compose.onNodeWithText("Use 2").performClick()
        compose.onNodeWithText("For 2 lessons").assertIsDisplayed()
    }

    @Test fun lessonsWithNobodyToPayAreListedApart() {
        val loose = data.copy(bookings = data.bookings + (0..1).map { i -> Booking(40L + i, "Trial lesson", BookingType.LESSON, date = today - 3 - i, startMinute = 600, endMinute = 630) })
        assertEquals(listOf(41L, 40L), loose.lessonsWithoutClient(today).map { it.id })
        val app = LiveApp(compose, Routes.MONEY, loose)
        compose.onNodeWithText("2 with no client", substring = true).performClick()
        compose.onNodeWithText("No client chosen").performScrollTo().assertIsDisplayed()
        compose.screenshot("lessons-no-client")
        compose.onAllNodesWithText("Trial lesson").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Choose a client").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onAllNodesWithText("No invoice needed").onLast().performScrollTo().performClick()
        compose.onNodeWithText("No invoice for these 2 lessons?").assertIsDisplayed()
        compose.onAllNodesWithText("No invoice needed").onLast().performClick()
        assertTrue(app.until { it.booking(40)!!.noCharge && it.booking(41)!!.noCharge }.lessonsWithoutClient(today).isEmpty())
    }

    @Test fun theFieldsShowWhatWasChosen() {
        val priced = data.copy(packages = listOf(ServicePackage(1, "45 minute lesson", "", 6_000)))
        compose.openHarpy(Routes.editInvoice(clientId = 4, toBill = true), priced)
        fun quantity(n: String) = compose.onNode(hasSetTextAction() and hasText("Quantity")).performScrollTo().assert(hasText(n))
        quantity("4")
        compose.onNodeWithText("Change").performScrollTo().performClick()
        compose.onNodeWithText((today - 2).asShortDate(today), substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Use 3").performClick()
        quantity("3")
        compose.onAllNodesWithText("$180.00").onFirst().performScrollTo().assertIsDisplayed()
    }

    @Test fun anUntouchedLineMakesWayForTheLessons() {
        val priced = data.copy(packages = emptyList(), invoices = data.invoices.filter { it.clientId != 2L }, invoiceLines = data.invoiceLines + InvoiceLine(90, 90, "Harp lesson, 45 min", 1, 6_000)).let {
            it.copy(invoices = it.invoices + Invoice(90, DocumentKind.INVOICE, "INV-0090", DocumentStatus.SENT, IncomeType.LESSONS, 4, 10, today - 23, today - 9))
        }
        compose.openHarpy(Routes.editInvoice(clientId = 4), priced)
        compose.onNodeWithText("Choose lessons").performScrollTo().performClick()
        compose.onNodeWithText("Use 3").performClick()
        compose.onNode(hasSetTextAction() and hasText("Quantity")).performScrollTo().assert(hasText("3"))
        compose.onNode(hasSetTextAction() and hasText("Price each")).performScrollTo().assert(hasText("60.00"))
    }

    @Test fun lessonsPaidAnotherWayStopAsking() {
        val app = LiveApp(compose, Routes.LESSONS_TO_BILL, data)
        compose.onAllNodesWithText("No invoice needed").onFirst().performClick()
        popup("lessons-no-invoice")
        compose.onAllNodesWithText("No invoice needed").onLast().performClick()
        val after = app.until { records -> records.lessonsToBill(today).none { it.client.id == 4L } }
        assertTrue((10L..13).all { after.booking(it)!!.noCharge })
        assertTrue("the ones still to come aren't touched", (14L..15).none { after.booking(it)!!.noCharge })
        app.untilShown("Tom Whitlam")
        compose.onAllNodesWithText("Mia Hart").assertCountEquals(0)
    }

    @Test fun theMoneyTabTheClientAndTheStudentPointThemOut() {
        compose.openHarpy(Routes.MONEY, data)
        compose.onNodeWithText("5 lessons to invoice").assertIsDisplayed()
        compose.screenshot("money-lessons")
        compose.onNodeWithText("5 lessons to invoice").performClick()
        compose.onNodeWithText("Lessons to invoice").assertIsDisplayed()
    }

    @Test fun theClientPointsThemOut() {
        compose.openHarpy(Routes.client(4), data)
        compose.onNodeWithText("4 lessons to invoice").performScrollTo()
        compose.screenshot("client-lessons")
        compose.onNodeWithText("4 lessons to invoice").performClick()
        compose.onNodeWithText("For 4 lessons").assertIsDisplayed()
    }

    @Test fun theStudentPointsThemOut() {
        compose.openHarpy(Routes.student(2), data, dark = true)
        compose.onNodeWithText("4 lessons to invoice").assertIsDisplayed()
        compose.screenshot("student-lessons-dark")
    }

    @Test fun choosingInTheDark() {
        compose.openHarpy(Routes.editInvoice(clientId = 2), data, dark = true)
        compose.onNodeWithText("1 lesson isn't on an invoice yet").assertIsDisplayed()
        compose.screenshot("lesson-offer-dark")
        compose.onNodeWithText("Choose lessons").performClick()
        popup("lesson-choice-dark")
        compose.onNodeWithText("Before your last invoice for lessons").performScrollTo()
        compose.onNodeWithText("Use 1").assertIsDisplayed()
    }

    @Test fun largestText() {
        large()
        compose.openHarpy(Routes.LESSONS_TO_BILL, data)
        compose.screenshot("lessons-to-bill-large")
        compose.onAllNodesWithText("Make invoice").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Change").performScrollTo()
        compose.screenshot("lesson-invoice-large")
        compose.onNodeWithText("Change").performClick()
        popup("lesson-choice-large")
    }
}
