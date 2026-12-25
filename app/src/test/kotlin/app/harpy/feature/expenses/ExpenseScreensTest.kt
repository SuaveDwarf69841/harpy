package app.harpy.feature.expenses

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.Equipment
import app.harpy.data.EquipmentKind
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.data.Trip
import app.harpy.platform.Receipts
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ExpenseScreensTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()
    private val today = LocalDate.now().toEpochDay()
    private val sample = SampleData.create()

    // Everything is dated today or yesterday where the test reads it, so the tests also pass in July.
    private val data = sample.copy(
        settings = sample.settings.copy(gstRegistered = true),
        expenses = listOf(
            Expense(1, today, "Harp Strings Direct", ExpenseCategory.STRINGS, 18_450, 1_677, receiptFile = "sample.jpg"),
            Expense(2, today, "Musicians' Insurance", ExpenseCategory.INSURANCE, 42_000, receiptFile = "sample.jpg"),
            Expense(3, today, "Phone plan", ExpenseCategory.PHONE, 5_500, 200, businessPercent = 40),
        ),
        equipment = listOf(Equipment(4, EquipmentKind.HARP, "Celtic harp", supplier = "Lever Harp Workshop", boughtDate = today, amountCents = 389_000, gstCents = 35_364, receiptFile = "sample.jpg")),
        bookings = sample.bookings + listOf(
            Booking(6, "Gallery opening", BookingType.EVENT, clientId = 3, date = today, venue = "Gallery on the Quay", returnKmTenths = 184),
            Booking(7, "", BookingType.WEDDING, clientId = 1, date = today, venue = "Sandalford Estate", returnKmTenths = 620),
            Booking(8, "Aged care concert", BookingType.OTHER, date = today, venue = "Riverside Lodge"),
        ),
        trips = listOf(Trip(1, today, "Rehearsal", "Home", "Fremantle", 215, "Subaru Outback"), Trip(2, today, "Harp to the workshop", "Home", "Midland", 51_000, "Old Volvo")),
    )

    @Before fun receipt() = drawReceipt(Receipts.file(app, "sample.jpg"), 900, 1200)

    @Test fun expenses() {
        compose.openHarpy(Routes.EXPENSES, data)
        compose.onNodeWithText("$3,536.36").assertIsDisplayed()
        compose.onNodeWithText("$607.73").assertIsDisplayed()
        compose.screenshot("expenses")
        compose.onNodeWithText("No receipt (1)").performClick()
        compose.onAllNodesWithText("Harp Strings Direct").assertCountEquals(0)
        compose.onNodeWithText("Phone plan").assertIsDisplayed()
        compose.onNodeWithText("Trip log").performClick()
        compose.onNodeWithText("Bookings without a trip").assertIsDisplayed()
    }

    @Test fun expensesDark() {
        compose.openHarpy(Routes.EXPENSES, data, dark = true)
        compose.screenshot("expenses-dark")
    }

    @Test fun expensesEmpty() {
        compose.openHarpy(Routes.EXPENSES, HarpyData())
        compose.screenshot("expenses-empty")
        compose.onNodeWithContentDescription("Add expense").assertIsDisplayed()
    }

    @Test fun savesAnExpenseWithItsBusinessShareAndGst() {
        compose.openHarpy(Routes.editExpense(), data)
        compose.onNodeWithText("Save expense").performClick()
        compose.onNodeWithText("Enter what you paid").assertIsDisplayed()
        compose.onNodeWithText("Phone plan").performScrollTo().performClick()
        compose.onNodeWithText("Amount paid").performScrollTo().performTextInput("55")
        compose.onNodeWithText("$22.00 of this is for the business").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("You can claim back $2.00.").performScrollTo().assertIsDisplayed()
        compose.screenshot("expense-new")
        compose.onNodeWithText("Save expense").performClick()
        val saved = compose.waitForRecords { it.expenses.isNotEmpty() }.expenses.single()
        assertEquals(Expense(saved.id, today, "Phone plan", ExpenseCategory.PHONE, 5_500, 200, 40), saved)
    }

    @Test fun expenseWithReceipt() {
        compose.openHarpy(Routes.editExpense(1), data)
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Receipt photo")).fetchSemanticsNodes().isNotEmpty() }
        compose.screenshot("expense")
        compose.onNodeWithText("On some items").performScrollTo().performClick()
        compose.onNodeWithText("GST on the receipt").performScrollTo().performTextReplacement("99")
        compose.onNodeWithText("GST can't be more than $16.77 on this price").performScrollTo().assertIsDisplayed()
        compose.screenshot("expense-lower")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard your changes?").assertIsDisplayed()
    }

    @Test fun expenseWithReceiptDark() {
        compose.openHarpy(Routes.editExpense(1), data, dark = true)
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Receipt photo")).fetchSemanticsNodes().isNotEmpty() }
        compose.screenshot("expense-dark")
    }

    @Test fun gstStaysHiddenWhenNotRegistered() {
        compose.openHarpy(Routes.editExpense(), sample)
        compose.onAllNodesWithText("GST", substring = true).assertCountEquals(0)
    }

    @Test fun trips() {
        compose.openHarpy(Routes.TRIPS, data)
        compose.onNodeWithText("Bookings without a trip").assertIsDisplayed()
        compose.screenshot("trips")
    }

    @Test fun tripsDark() {
        compose.openHarpy(Routes.TRIPS, data, dark = true)
        compose.screenshot("trips-dark")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun addsTripsFromBookingsInOneGo() {
        val bookings = data.bookings.filter { it.date == today }
        runBlocking { data.clients.forEach { app.db.clients().save(it) }; bookings.forEach { app.db.bookings().save(it) } }
        compose.openHarpy(Routes.TRIPS, data.copy(bookings = bookings))
        compose.onNodeWithText("Add 2 trips").performClick()
        captureScreenRoboImage("build/screenshots/trips-add-all.png")
        compose.onNodeWithText("Add trips").performClick()
        val trips = compose.waitForRecords { it.trips.size == 2 }.trips
        assertEquals(setOf(6L to 184L, 7L to 620L), trips.map { it.bookingId to it.kmTenths }.toSet())
    }

    @Test fun savesATripFilledInFromABooking() {
        val booking = data.bookings.first { it.id == 8L }
        runBlocking { app.db.bookings().save(booking) }
        compose.openHarpy(Routes.editTrip(bookingId = 8), data)
        compose.onNodeWithText("Riverside Lodge").assertIsDisplayed()
        compose.onNodeWithText("Save trip").performClick()
        compose.onNodeWithText("Enter how far you drove").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Distance each way").performTextInput("15.5")
        compose.onNodeWithText("31 km").performScrollTo().assertIsDisplayed()
        compose.screenshot("trip-from-booking")
        compose.onNodeWithText("Save trip").performClick()
        val saved = compose.waitForRecords { it.trips.isNotEmpty() }.trips.single()
        assertEquals(Trip(saved.id, today, "Aged care concert", "Home", "Riverside Lodge", 310, "Subaru Outback", 8, returnTrip = true), saved)
    }

    @Test fun repeatsAnEarlierTripAndWarnsAboutASecondOne() {
        val logged = data.copy(trips = data.trips + Trip(3, today, "Gallery opening", toPlace = "Gallery on the Quay", kmTenths = 184, bookingId = 6))
        compose.openHarpy(Routes.editTrip(bookingId = 6), logged, dark = true)
        compose.onNodeWithText("This booking already has a trip").assertIsDisplayed()
        compose.screenshot("trip-second-dark")
        compose.onNodeWithText("This booking already has a trip").performClick()
        compose.onNodeWithText("Edit trip").assertIsDisplayed()
    }

    @Test fun newTripOffersEarlierOnes() {
        compose.openHarpy(Routes.editTrip(), data)
        compose.screenshot("trip-new")
        compose.onNodeWithText("Rehearsal, Fremantle").performClick()
        compose.onNodeWithText("21.5 km").performScrollTo().assertIsDisplayed()
    }

    @Test fun aRegularBillIsCopiedFromTheLastOne() {
        val month = LocalDate.now().let { now -> (1L..3L).map { now.minusMonths(it).toEpochDay() } }
        val bills = month.mapIndexed { i, day -> Expense(i + 1L, day, "Wattle Mobile", ExpenseCategory.PHONE, 6_500, 236, businessPercent = 40, receiptFile = "sample.jpg", notes = "Old note") }
        compose.openHarpy(Routes.EXPENSES, HarpyData(settings = Settings(gstRegistered = true), expenses = bills))
        compose.onNodeWithText("Due again").assertIsDisplayed()
        compose.screenshot("expenses-due")
        compose.onNode(hasText("Usually monthly", substring = true)).performClick()
        compose.onNodeWithText("New expense").assertIsDisplayed()
        compose.onNodeWithText("Save expense").performClick()
        val saved = compose.waitForRecords { it.expenses.isNotEmpty() }.expenses.single()
        assertEquals(bills.first().copy(id = saved.id, date = LocalDate.ofEpochDay(month.first()).plusMonths(1).toEpochDay(), receiptFile = null, notes = ""), saved)
    }

    @Test fun aBookingNotDrivenToIsLeftAlone() {
        runBlocking { app.db.bookings().save(Booking(9, "Aged care concert", BookingType.OTHER, date = today, venue = "Riverside Lodge")) }
        compose.openHarpy(Routes.editTrip(bookingId = 8), data)
        runBlocking { app.db.bookings().save(data.bookings.first { it.id == 8L }) }
        compose.onNodeWithText("I didn't drive to this one").performClick()
        val records = compose.waitForRecords { records -> records.bookings.any { it.tripSkipped } }
        assertEquals(mapOf(8L to true, 9L to false), records.bookings.associate { it.id to it.tripSkipped })
        assertEquals(emptyList<Trip>(), records.trips)
    }

    @Test fun aOneWayTripBetweenTwoAddresses() {
        val from = "12 Sample Street, Fremantle WA 6160"
        compose.openHarpy(Routes.editTrip(), data.copy(settings = data.settings.copy(address = "12 Sample Street,\nFremantle WA 6160")))
        compose.onNodeWithText("Purpose").performTextInput("Harp to the workshop")
        compose.onNodeWithText(from).performScrollTo().performClick()
        compose.onNodeWithText("End address or place").performScrollTo().performTextInput("7 Example Road\nMidland WA 6056")
        compose.onNodeWithText("See how far it is in Maps").performScrollTo().performClick()
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&origin=12%20Sample%20Street%2C%20Fremantle%20WA%206160&destination=7%20Example%20Road%2C%20Midland%20WA%206056&travelmode=driving",
            shadowOf(app).nextStartedActivity.dataString,
        )
        compose.onNodeWithText("Distance each way").performScrollTo().performTextInput("34.2")
        compose.onNodeWithText("68.4 km").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("One way").performScrollTo().performClick()
        compose.onNodeWithText("Distance driven").performScrollTo()
        compose.onNode(hasText("34.2")).assertIsDisplayed()
        compose.onAllNodesWithText("Total, there and back").assertCountEquals(0)
        compose.screenshot("trip-one-way")
        compose.onNodeWithText("Save trip").performClick()
        val saved = compose.waitForRecords { it.trips.isNotEmpty() }.trips.single()
        assertEquals(Trip(saved.id, today, "Harp to the workshop", from, "7 Example Road, Midland WA 6056", 342, "Subaru Outback", returnTrip = false), saved)
    }

    /** The form used to ask for the whole drive, so saying now that it was a return trip must not change the claim. */
    @Test fun anEarlierTripKeepsItsTotal() {
        val old = data.trips.first()
        runBlocking { app.db.expenses().save(old) }
        compose.openHarpy(Routes.editTrip(old.id), data, dark = true)
        compose.onNodeWithText("The whole trip, there and back").performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("21.5")).assertIsDisplayed()
        listOf("Return trip", "One way", "Return trip").forEach { compose.onNodeWithText(it).performScrollTo().performClick() }
        compose.onNodeWithText("Distance each way").performScrollTo()
        compose.onNode(hasText("10.8")).assertIsDisplayed()
        compose.onNodeWithText("21.5 km").performScrollTo().assertIsDisplayed()
        compose.screenshot("trip-earlier-return")
        compose.onNodeWithText("Save trip").performClick()
        assertEquals(old.copy(returnTrip = true), compose.waitForRecords { it.trips.single().returnTrip != null }.trips.single())
    }

    @Test fun theLogSaysWhereEachTripWent() {
        val home = "12 Sample Street, Fremantle WA 6160"
        val trips = listOf(
            Trip(1, today, "Wedding, Priya Nair", home, "Sandalford Estate, 3210 Example Road, Caversham WA 6055", 620, "Subaru Outback", 7, returnTrip = true),
            Trip(2, today, "Harp to the workshop", home, "7 Example Road, Midland WA 6056", 342, "Subaru Outback", returnTrip = false),
            Trip(3, today, "Rehearsal", "Home", "Fremantle", 215, "Subaru Outback"),
        )
        compose.openHarpy(Routes.TRIPS, data.copy(trips = trips), dark = true)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Rehearsal"))
        compose.onNodeWithText("Return").assertIsDisplayed()
        compose.onNodeWithText("One way").assertIsDisplayed()
        compose.onNodeWithText("Home to Fremantle", substring = true).assertIsDisplayed()
        compose.screenshot("trips-routes-log")
    }

    @Test fun theDistanceComesFromTheLastTripThere() {
        val before = data.copy(trips = listOf(Trip(1, today - 30, "Aged care concert", toPlace = "Riverside Lodge", kmTenths = 315)))
        compose.openHarpy(Routes.editTrip(bookingId = 8), before)
        compose.onNodeWithText("The same as your trip there on", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("31.5 km").performScrollTo().assertIsDisplayed()
    }

    /** Waits for the app's own database, which the screens write to. */
    private fun ComposeContentTestRule.waitForRecords(done: (HarpyData) -> Boolean): HarpyData {
        lateinit var records: HarpyData
        waitUntil(10_000) { runBlocking { records = app.db.load() }; done(records) }
        return records
    }
}
