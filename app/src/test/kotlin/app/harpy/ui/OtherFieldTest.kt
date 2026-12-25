package app.harpy.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.feature.harps.harpProfile
import app.harpy.feature.music.LiveApp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/** Every form with a menu that offers "Other", through the real database: choose it, say what it is, save, and find the words again. */
@RunWith(RobolectricTestRunner::class)
class OtherFieldTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private lateinit var app: LiveApp

    private fun open(route: String, data: HarpyData = SampleData.create(), dark: Boolean = false) { app = LiveApp(compose, route, data, dark) }
    private fun saved(done: (HarpyData) -> Boolean): HarpyData = app.until(done)

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun type(label: String, text: String) = compose.onNode(hasSetTextAction() and hasText(label)).performScrollTo().performTextInput(text)

    @OptIn(ExperimentalRoborazziApi::class)
    private fun popup(name: String) = captureScreenRoboImage("build/screenshots/$name.png")

    @Test fun booking() {
        open(Routes.editBooking(3))
        compose.onNodeWithText("What kind of booking").assertDoesNotExist()
        tap("Other")
        type("What kind of booking", "recording session")
        compose.screenshot("other-booking")
        compose.onNodeWithText("Save").performClick()
        val booking = saved { it.booking(3)!!.type == BookingType.OTHER }.booking(3)!!
        assertEquals("recording session", booking.otherType)
    }

    @Test fun aNewBookingIsNamedAfterThem() {
        val again = Booking(30, type = BookingType.OTHER, clientId = 3, date = today - 3, otherType = "vow renewal")
        open(Routes.editBooking(date = today + 1, clientId = 1), SampleData.create().let { it.copy(bookings = it.bookings + again) }, dark = true)
        tap("Other")
        compose.onNodeWithText("Leave empty to call it “Other, Priya Nair”").assertExists()
        compose.screenshot("other-booking-dark")
        tap("vow renewal")
        compose.onNodeWithText("Leave empty to call it “Vow renewal, Priya Nair”").assertExists()
        compose.onNodeWithText("Add booking").performClick()
        app.untilShown("Vow renewal, Priya Nair")
    }

    @Test fun aBookingWithANameShowsBoth() {
        openHarpyWith(Booking(30, "Album launch", BookingType.OTHER, clientId = 3, date = today + 1, otherType = "recording session"), Routes.booking(30))
        compose.onNodeWithText("Album launch").assertIsDisplayed()
        compose.onNodeWithText("Recording session").assertIsDisplayed()
        compose.screenshot("other-booking-shown")
    }

    private fun openHarpyWith(booking: Booking, route: String) = compose.openHarpy(route, SampleData.create().let { it.copy(bookings = it.bookings + booking) })

    @Test fun expense() {
        open(Routes.editExpense(category = ExpenseCategory.OTHER))
        type("Amount paid", "85")
        type("Bought from", "Ute Hire Co")
        type("What kind of expense", "Harp transport")
        compose.screenshot("other-expense")
        compose.onNodeWithText("Save expense").performClick()
        val expense = saved { data -> data.expenses.any { it.supplier == "Ute Hire Co" } }.expenses.single { it.supplier == "Ute Hire Co" }
        assertEquals(ExpenseCategory.OTHER to "Harp transport", expense.category to expense.otherCategory)
    }

    @Test fun choosingSomethingElseLetsGoOfThem() {
        open(Routes.editExpense(category = ExpenseCategory.OTHER))
        type("Amount paid", "85")
        type("What kind of expense", "Harp transport")
        compose.onNodeWithText("Category").performScrollTo().performClick()
        compose.onNodeWithText("Insurance").performClick()
        compose.onNodeWithText("What kind of expense").assertDoesNotExist()
        compose.onNodeWithText("Save expense").performClick()
        val expense = saved { data -> data.expenses.any { it.amountCents == 8_500L } }.expenses.single { it.amountCents == 8_500L }
        assertEquals(ExpenseCategory.INSURANCE to "", expense.category to expense.otherCategory)
    }

    @Test fun expensesCanBeFilteredByThem() {
        val expenses = listOf(
            Expense(1, today, "Ute Hire Co", ExpenseCategory.OTHER, 20_000, otherCategory = "Harp transport", receiptFile = "a.jpg"),
            Expense(2, today, "Corner store", ExpenseCategory.OTHER, 500, receiptFile = "b.jpg"),
            Expense(3, today, "Strings Direct", ExpenseCategory.STRINGS, 9_000, receiptFile = "c.jpg"),
        )
        compose.openHarpy(Routes.EXPENSES, SampleData.create().copy(expenses = expenses, equipment = emptyList()))
        compose.screenshot("other-expenses")
        compose.onNodeWithText("Harp transport").performClick()
        compose.onNodeWithText("Ute Hire Co").assertIsDisplayed()
        compose.onNodeWithText("Corner store").assertDoesNotExist()
        compose.onNodeWithText("Harp transport").performClick()
        compose.onNodeWithText("Corner store").assertExists()
    }

    @Test fun equipmentBoughtAsAnExpense() {
        open(Routes.editExpense(category = ExpenseCategory.EQUIPMENT))
        type("Amount paid", "60")
        type("What you bought", "Clip-on")
        type("What kind of equipment", "Tuner")
        compose.onNodeWithText("Save to equipment").performClick()
        val gear = saved { data -> data.equipment.any { it.name == "Clip-on" } }.equipment.single { it.name == "Clip-on" }
        assertEquals(EquipmentKind.OTHER to "Tuner", gear.kind to gear.otherKind)
    }

    @Test fun equipment() {
        open(Routes.editEquipment(3))
        tap("Other")
        type("What kind of equipment", "Page turner")
        compose.screenshot("other-equipment")
        compose.onNodeWithText("Save equipment").performClick()
        assertEquals("Page turner", saved { it.equipment(3)!!.kind == EquipmentKind.OTHER }.equipment(3)!!.kindName)
    }

    @Test fun equipmentIsListedWithThem() {
        compose.openHarpy(Routes.EQUIPMENT, SampleData.create().let { data -> data.copy(equipment = data.equipment.map { if (it.id == 3L) it.copy(kind = EquipmentKind.OTHER, otherKind = "page turner") else it }) })
        compose.onNodeWithText("Page turner").performScrollTo().assertIsDisplayed()
    }

    @Test fun otherIncome() {
        open(Routes.editOtherIncome())
        type("Amount received", "250")
        compose.onNodeWithText("What it was").performScrollTo().performClick()
        compose.onNodeWithText("Other income").performClick()
        compose.onNodeWithText("Leave empty to call it “Other income”.", substring = true).assertExists()
        type("What kind of income", "Arranging music")
        compose.screenshot("other-income")
        compose.onNodeWithText("Save income").performClick()
        assertEquals("Arranging music", saved { it.otherIncome.isNotEmpty() }.otherIncome.single().kindName)
    }

    @Test fun otherIncomeIsListedWithThem() {
        val income = OtherIncome(1, today, OtherIncomeKind.OTHER, "", 25_000, otherKind = "Arranging music")
        compose.openHarpy(Routes.OTHER_INCOME, SampleData.create().copy(otherIncome = listOf(income, income.copy(id = 2, payer = "Studio 9"))))
        compose.onNodeWithText("Arranging music").assertIsDisplayed()
        compose.screenshot("other-income-list")
    }

    @Test fun hoursAtHome() {
        open(Routes.HOME_HOURS)
        compose.onNodeWithContentDescription("Add hours").performClick()
        compose.onNodeWithText("Other work").performClick()
        type("What kind of work", "Arranging music")
        type("Hours", "2")
        popup("other-hours")
        compose.onNodeWithText("Save").performClick()
        val hours = saved { it.homeHours.isNotEmpty() }.homeHours.single()
        assertEquals(HomeWork.OTHER to "Arranging music", hours.work to hours.otherWork)
        app.untilShown("Arranging music")
    }

    @Test fun harp() {
        open(Routes.harpSetup(2))
        tap("Other harp")
        type("What kind of harp", "Wire-strung harp")
        compose.screenshot("other-harp")
        compose.onNodeWithText("Save").performClick()
        assertEquals("Wire-strung harp", saved { it.harpProfile(2)!!.type == HarpType.OTHER }.harpProfile(2)!!.typeName)
    }

    @Test fun theHarpsPageSaysWhatItIs() {
        val data = SampleData.create()
        compose.openHarpy(Routes.harp(2), data.copy(harpProfiles = listOf(HarpProfile(2, HarpType.OTHER, otherType = "wire-strung harp"))))
        compose.onNodeWithText("Wire-strung harp").assertIsDisplayed()
        compose.screenshot("other-harp-shown")
    }

    @Test fun aHarpReminderAsksWhatNeedsDoingAfterItsKind() {
        open(Routes.editCareJob(harpId = 1))
        tap("Other")
        type("What needs doing", "New cover")
        compose.screenshot("other-reminder")
        compose.onNodeWithText("Save").performClick()
        assertEquals(CareKind.OTHER, saved { data -> data.careJobs.any { it.title == "New cover" } }.careJobs.single { it.title == "New cover" }.kind)
    }

    @Test fun payment() {
        open(Routes.invoice(2))
        compose.onNodeWithText("Record a payment").performClick()
        compose.onNodeWithText("Other").performClick()
        type("How they paid", "PayPal")
        popup("other-payment")
        compose.onNodeWithText("Save").performClick()
        assertEquals("PayPal", saved { it.paymentsOf(2).isNotEmpty() }.paymentsOf(2).single().method)
        // Its receipt opens, with their words on it.
        app.untilShown("PayPal")
        // Opened again to change, it still says so.
        compose.onNodeWithContentDescription("Edit payment").performClick()
        compose.onNodeWithText("Other").assertIsSelected()
        compose.onNode(hasSetTextAction() and hasText("How they paid")).assertTextContains("PayPal")
    }

    @Test fun bankLinesAddedTogether() {
        val lines = listOf(BankLine(1, today - 3, "SELF STORAGE 1234 PERTH", -8_000), BankLine(2, today - 33, "SELF STORAGE 1234 PERTH", -8_000))
        open(Routes.addBankLines(1), SampleData.create().copy(bankLines = lines))
        type("What kind of expense", "Harp storage")
        compose.screenshot("other-bank-lines")
        compose.onNodeWithText("Save", substring = true).performClick()
        val added = saved { data -> data.expenses.any { it.otherCategory.isNotEmpty() } }.expenses.filter { it.category == ExpenseCategory.OTHER }
        assertEquals(setOf("Harp storage"), added.map { it.otherCategory }.toSet())
    }
}
