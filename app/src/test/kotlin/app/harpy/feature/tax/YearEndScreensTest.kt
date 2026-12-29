package app.harpy.feature.tax

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.feature.bank.BankFile
import app.harpy.feature.bank.FileLine
import app.harpy.feature.bank.FoundDialog
import app.harpy.feature.bank.bankCheck
import app.harpy.feature.invoices.keptText
import app.harpy.feature.music.LiveApp
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate

/** The year-end checklist, other income, hours at home and the bank statement check. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
class YearEndScreensTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val year = FinancialYear.of(today)

    private fun data(registered: Boolean = false) = TaxSample.create(today, registered).withYearEnd()

    /** The same on top of records that can go into a real database. */
    private fun live() = SampleData.create().withYearEnd()

    private fun HarpyData.withYearEnd() = let { base ->
        base.copy(
            otherIncome = listOf(OtherIncome(1, today - 12, OtherIncomeKind.TIPS, "Harbour View Hotel", 6_500), OtherIncome(2, today - 40, OtherIncomeKind.ROYALTIES, "", 11_000)),
            homeHours = listOf(HomeHours(1, today - 1, 90), HomeHours(2, today - 2, 45, HomeWork.TEACHING, bookingId = 2), HomeHours(3, today - 35, 120, HomeWork.ADMIN, "Invoices and email")),
            bookings = base.bookings + listOf(
                Booking(20, "", BookingType.LESSON, clientId = 2, date = today - 4, startMinute = 960, endMinute = 1005, studentId = 1),
                Booking(21, "", BookingType.LESSON, clientId = 2, date = today - 11, startMinute = 960, endMinute = 1005, studentId = 1),
            ),
            bankLines = listOf(
                BankLine(1, today - 2, "Transfer from Harbour View Events INV-0002", 48_000, loadedAt = 1), BankLine(2, today - 3, "WATTLE GROCER 1234 PERTH", -8_215, loadedAt = 1),
                BankLine(3, today - 10, "WATTLE GROCER 1234 PERTH", -6_140, loadedAt = 1), BankLine(4, today - 6, "CITY PARKING PERTH CARD XX1234", -1_840, loadedAt = 1),
                BankLine(5, today - 25, "MUSICIANS INSURANCE", -42_000, loadedAt = 1), BankLine(6, today - 30, "Gym", -3_000, BankLineAnswer.NOT_BUSINESS, 1),
            ),
        )
    }

    private fun large() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h640dp-xhdpi")
    }

    private fun checklist(name: String, dark: Boolean = false) {
        compose.openHarpy(Routes.yearChecklist(year.endYear), data(registered = true), dark)
        compose.screenshot(name)
        compose.onNodeWithText("Send to accountant").performScrollTo()
        compose.screenshot("$name-2")
        compose.onAllNodesWithText("Lock the year").onFirst().performScrollTo()
        compose.screenshot("$name-3")
    }

    @Test fun aJobPlayedForFreeNeedsNoInvoice() {
        val free = 30L
        val app = LiveApp(compose, Routes.booking(free), live().let { it.copy(bookings = it.bookings + Booking(free, "Aunt Vera's 80th", BookingType.EVENT, date = today - 3, venue = "Her garden")) })
        compose.onNodeWithText("It doesn't need an invoice").performScrollTo().performClick()
        assertTrue(app.until { it.booking(free)!!.noCharge }.booking(free)!!.noCharge)
        app.untilShown("This one doesn't need an invoice.")
        compose.onNodeWithText("Charge for it after all").performScrollTo()
        compose.screenshot("booking-free")
        compose.onNodeWithText("Charge for it after all").performClick()
        app.until { !it.booking(free)!!.noCharge }
        app.untilShown("No quote or invoice yet.")
    }

    @Test fun checklist() = checklist("checklist")
    @Test fun checklistDark() = checklist("checklist-dark", dark = true)
    @Test fun checklistLargest() { large(); checklist("checklist-large") }

    @Test fun checklistOpensWhatNeedsFixing() {
        compose.openHarpy(Routes.TAX, data())
        compose.onNodeWithText("Year-end checklist").performScrollTo().performClick()
        compose.onNodeWithText("receipt photo", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Edit expense").assertIsDisplayed()
        compose.screenshot("fix-receipt")
    }

    private val last = FinancialYear(year.endYear - 1)
    private fun lastYear(day: Long = last.lastDay - 20) = HarpyData(
        otherIncome = listOf(OtherIncome(1, day, OtherIncomeKind.TIPS, "Garden party", 300_000)), expenses = listOf(Expense(1, day, "Harp Strings Direct", amountCents = 5_000, receiptFile = "a.jpg")),
        trips = listOf(Trip(1, day, "Garden party", kmTenths = 300)), homeHours = listOf(HomeHours(1, day, 90)),
    )

    @Test fun whatTheChecklistOpensIsForTheSameYear() {
        compose.openHarpy(Routes.yearChecklist(last.endYear), lastYear())
        for ((row, title) in listOf("Every purchase has its receipt" to "Expenses", "Trips are logged" to "Trip log", "Hours at home are written down" to "Hours at home")) {
            compose.onNodeWithText(row).performScrollTo().performClick()
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText(last.label).assertIsDisplayed()
            compose.onNodeWithContentDescription("Back").performClick()
        }
        compose.onNodeWithText("Checklist for ${last.label}").assertIsDisplayed()
    }

    @Test fun aNoteAboutTheReturnGoesBackToThatYearsFigures() {
        compose.openHarpy(Routes.TAX, lastYear())
        compose.onNodeWithText("Financial year").performClick()
        compose.onAllNodesWithText(last.label).onLast().performClick()
        compose.onNodeWithText("Year-end checklist").performScrollTo().performClick()
        compose.onNodeWithText("Ask about income averaging").performScrollTo().performClick()
        compose.onNodeWithText("Checklist for ${last.label}").assertDoesNotExist()
        compose.onNodeWithText("Year-end checklist").assertIsDisplayed()
        compose.onNodeWithText(last.label).assertIsDisplayed()
        compose.onNodeWithText("Home hours").performScrollTo().performClick()
        compose.onNodeWithText(last.label).assertIsDisplayed()
    }

    /** The app may have put its own settings in already. */
    private fun registerForGst() = runBlocking { ApplicationProvider.getApplicationContext<HarpyApp>().db.settings().run { insertIfMissing(Settings()); update(Settings(gstRegistered = true)) } }

    @Test fun savingAndGoingOnToTheNextGap() {
        val gst = Expense(1, today - 9, "Harp Strings Direct", amountCents = 11_000, gstCents = 1_000, receiptFile = "a.jpg")
        registerForGst()
        val app = LiveApp(compose, Routes.editExpense(1, fix = "ABN"), HarpyData(expenses = listOf(gst, gst.copy(2, date = today - 5, supplier = "Wattle Audio"))))
        compose.screenshot("fix-abn")
        compose.onNodeWithText("Supplier's ABN", substring = true).performScrollTo().performTextInput("51824753556")
        compose.onNodeWithText("Save and next").performClick()
        app.until { data -> data.expenses.single { it.id == 1L }.supplierAbn.isNotEmpty() }
        app.untilShown("Wattle Audio")
        compose.onNodeWithText("Save expense").assertIsDisplayed()
    }

    @Test fun aFinishedYearIsLockedAndUnlocked() {
        val expense = Expense(1, last.lastDay - 20, "Harp Strings Direct", amountCents = 11_000)
        val app = LiveApp(compose, Routes.yearChecklist(last.endYear), HarpyData(expenses = listOf(expense)))
        compose.onNodeWithText("Lock ${last.label}").performScrollTo().performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/lock-year.png")
        compose.onNodeWithText("Lock it").performClick()
        app.until { it.isLocked(last) }
        app.untilShown("Unlock ${last.label}")
        compose.screenshot("checklist-locked")
        compose.onNodeWithText("1 purchase has no receipt photo").performScrollTo().performClick()
        app.settle()
        compose.onNodeWithText("Amount paid").performScrollTo().performTextReplacement("120")
        compose.onNodeWithText("Save", substring = true).performClick()
        app.untilShown("${last.label} is locked")
        captureScreenRoboImage("build/screenshots/year-is-locked.png")
        assertEquals(11_000L, app.load().expenses.single().amountCents)
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithText("Unlock ${last.label}").performScrollTo().performClick()
        app.until { !it.isLocked(last) }
    }

    private fun otherIncome(name: String, dark: Boolean = false) {
        compose.openHarpy(Routes.OTHER_INCOME, data(), dark)
        compose.screenshot(name)
        compose.onNodeWithText("Harbour View Hotel").performClick()
        compose.onNodeWithText("Edit income").assertIsDisplayed()
        compose.screenshot("$name-edit")
    }

    @Test fun otherIncome() = otherIncome("other-income")
    @Test fun otherIncomeDark() = otherIncome("other-income-dark", dark = true)
    @Test fun otherIncomeLargest() { large(); otherIncome("other-income-large") }

    @Test fun aTipIsSaved() {
        val app = LiveApp(compose, Routes.editOtherIncome())
        compose.onNodeWithText("Save income").performClick()
        compose.onNodeWithText("Enter what you received").assertIsDisplayed()
        compose.onNodeWithText("Amount received").performTextInput("45")
        compose.onNodeWithText("Who paid it").performTextInput("Garden party")
        compose.onNodeWithText("Save income").performClick()
        val saved = app.until { it.otherIncome.isNotEmpty() }.otherIncome.single()
        assertEquals(OtherIncome(saved.id, today, OtherIncomeKind.TIPS, "Garden party", 4_500), saved)
    }

    private fun homeHours(name: String, dark: Boolean = false) {
        compose.openHarpy(Routes.HOME_HOURS, data(), dark)
        compose.screenshot(name)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Check and add"))
        // Not a touch: with the largest text, scrolling only this far leaves it under the button that floats.
        compose.onNodeWithText("Check and add").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Which were at home?").assertIsDisplayed()
        captureScreenRoboImage("build/screenshots/$name-lessons.png")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Add hours").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name-add.png")
    }

    @Test fun homeHours() = homeHours("home-hours")
    @Test fun homeHoursDark() = homeHours("home-hours-dark", dark = true)
    @Test fun homeHoursLargest() { large(); homeHours("home-hours-large") }

    @Test fun hoursAndLessonsAreSaved() {
        val app = LiveApp(compose, Routes.HOME_HOURS, live().copy(homeHours = emptyList()))
        compose.onNodeWithText("2 lessons aren't counted yet").assertIsDisplayed()
        compose.onNodeWithText("Check and add").performClick()
        compose.onAllNodesWithText("Lesson, Isla").onFirst().performClick()
        compose.onNodeWithText("Add them").performClick()
        assertEquals(listOf(0, 45), app.until { it.homeHours.size == 2 }.homeHours.map { it.minutes }.sorted())
        compose.onNodeWithContentDescription("Add hours").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Enter how long you worked").assertIsDisplayed()
        compose.onNodeWithText("Hours").performTextReplacement("1")
        compose.onNodeWithText("Minutes").performTextReplacement("30")
        compose.onNodeWithText("Save").performClick()
        val saved = app.until { it.homeHours.size == 3 }.homeHours.single { it.bookingId == null }
        assertEquals(HomeHours(saved.id, today, 90, HomeWork.PRACTICE), saved)
    }

    private fun bank(name: String, dark: Boolean = false) {
        compose.openHarpy(Routes.bankCheck(year.endYear), data(), dark)
        compose.screenshot(name)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Remove these statement lines"))
        compose.screenshot("$name-2")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Harbour View Events"))
        compose.onNodeWithText("Harbour View Events").performClick()
        compose.onNodeWithText("Harbour View Events paid INV-0002").assertIsDisplayed()
        captureScreenRoboImage("build/screenshots/$name-line.png")
    }

    @Test fun bank() = bank("bank")
    @Test fun bankDark() = bank("bank-dark", dark = true)
    @Test fun bankLargest() { large(); bank("bank-large") }

    @Test fun bankEmpty() {
        compose.openHarpy(Routes.bankCheck(year.endYear), HarpyData())
        compose.screenshot("bank-empty")
        compose.onNodeWithText("Choose the CSV file").assertIsDisplayed()
    }

    @Test fun bankLinesAreAnswered() {
        val app = LiveApp(compose, Routes.bankCheck(year.endYear), live())
        fun open(text: String) {
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
            compose.onNodeWithText(text).performClick()
        }
        open("Harbour View Events")
        app.untilShown("Harbour View Events paid INV-0002")
        compose.onNodeWithText("Harbour View Events paid INV-0002").performClick()
        assertTrue(app.until { it.payments.any { p -> p.invoiceId == 2L } }.payments.any { it.amountCents == 48_000L && it.date == today - 2 })
        open("Wattle Grocer Perth")
        compose.onNodeWithText("None are for the business").performClick()
        app.until { it.bankLines.count { line -> line.answer == BankLineAnswer.NOT_BUSINESS } == 3 }
        open("City Parking Perth")
        compose.onNodeWithText("Add an expense").performClick()
        app.untilShown("New expense")
        compose.screenshot("bank-to-expense")
        compose.onNodeWithText("Save expense").performClick()
        val saved = app.until { it.expenses.any { e -> e.amountCents == 1_840L } }.expenses.single { it.amountCents == 1_840L }
        assertEquals(listOf(today - 6, "City Parking Perth", ExpenseCategory.PARKING), listOf(saved.date, saved.supplier, saved.category))
        assertTrue(app.load().bankCheck(year).toCheck.isEmpty())
    }

    @Test fun aLineWithTheCommissionTakenOutPaysTheInvoice() {
        val less = live().let { it.copy(bankLines = it.bankLines.map { line -> if (line.amountCents == 48_000L) line.copy(amountCents = 40_800) else line }) }
        val app = LiveApp(compose, Routes.bankCheck(year.endYear), less)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Harbour View Events"))
        compose.onNodeWithText("Harbour View Events").performClick()
        app.untilShown("Harbour View Events paid some of INV-0002")
        compose.onNodeWithText("Harbour View Events paid some of INV-0002").performClick()
        compose.onNodeWithText("Someone kept the other $72.00").performClick()
        captureScreenRoboImage("build/screenshots/bank-part-paid.png")
        compose.onNodeWithText("Save").performClick()
        val saved = app.until { it.payments.any { p -> p.invoiceId == 2L } }
        val payment = saved.payments.single { it.invoiceId == 2L }
        assertEquals(listOf(48_000L, today - 2), listOf(payment.amountCents, payment.date))
        assertEquals("$72.00 kept by Harbour View Events", saved.keptText(payment))
        assertTrue("the line is explained", saved.bankCheck(year).toCheck.none { it.amountCents == 40_800L })
        compose.onAllNodesWithText("Record a payment").assertCountEquals(0)
    }

    private fun repeated(name: String, dark: Boolean = false) {
        val monthly = (0..4).map { BankLine(50L + it, year.firstDay + 5 + it, "WEBFOLIO SITES SYDNEY", -2_900, loadedAt = 1) }
        registerForGst()
        val app = LiveApp(compose, Routes.bankCheck(year.endYear), live().let { it.copy(bankLines = it.bankLines + monthly) }, dark)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Webfolio Sites Sydney"))
        compose.onNodeWithText("Webfolio Sites Sydney").performClick()
        compose.onNodeWithText("Add several at once").assertIsDisplayed()
        captureScreenRoboImage("build/screenshots/$name.png")
        compose.onNodeWithText("Add several at once").performClick()
        compose.onNodeWithText("Save 5 expenses").assertIsDisplayed()
        compose.screenshot("$name-form")
        compose.onNodeWithText("Bought from").performScrollTo().performTextReplacement("Webfolio")
        compose.onNodeWithText("Business share").performScrollTo().performTextReplacement("50")
        compose.onAllNodesWithText("$29.00").onLast().performScrollTo().performClick()
        compose.screenshot("$name-form-2")
        compose.onNodeWithText("Save 4 expenses").performClick()
        val added = app.until { it.expenses.count { e -> e.supplier == "Webfolio" } == 4 }.expenses.filter { it.supplier == "Webfolio" }
        assertEquals(setOf(Triple(2_900L, 50, 132L)), added.map { Triple(it.amountCents, it.businessPercent, it.gstCents) }.toSet())
        assertEquals("the one left out is still there to answer", 1, app.load().bankCheck(year).toCheck.count { "WEBFOLIO" in it.description })
        app.untilShown("Bank statement check")
    }

    @Test fun repeatedCostsAreAddedTogether() = repeated("bank-group")
    @Test fun repeatedCostsAreAddedTogetherInTheDark() = repeated("bank-group-dark", dark = true)
    @Test fun repeatedCostsAreAddedTogetherInLargeText() { large(); repeated("bank-group-large") }

    @Test fun aFileIsCheckedBeforeItIsAdded() {
        var added = listOf<FileLine>()
        val file = BankFile.Read(listOf(FileLine(today, "Strings", 4_550), FileLine(today - 1, "P Nair", -65_000)), skipped = 1)
        compose.setContent { HarpyTheme { FoundDialog(file, onClose = {}) { added = it } } }
        captureScreenRoboImage("build/screenshots/bank-found.png")
        compose.onNodeWithText("Swap money in and out").performClick()
        compose.onNodeWithText("Add them").performClick()
        assertEquals(listOf(-4_550L, 65_000L), added.map { it.amountCents })
    }

    @Test fun returnLinesAreShownWhenAsked() {
        compose.openHarpy(Routes.TAX, data(registered = true))
        compose.onNodeWithText("Show").performScrollTo().performClick()
        compose.onNodeWithText("P  All other expenses").performScrollTo().assertIsDisplayed()
        compose.screenshot("tax-return-lines")
        compose.onNodeWithText("Claim the hourly rate").performScrollTo()
        compose.screenshot("tax-home-hours")
    }
}
