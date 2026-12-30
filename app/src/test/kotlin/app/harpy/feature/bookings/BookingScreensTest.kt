package app.harpy.feature.bookings

import android.app.Application
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyViewModel
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.ui.HarpyRoot
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class BookingScreensTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.now().toEpochDay()

    /** The sample business with a full day today: a clash, an enquiry and a cancellation. */
    private fun busy() = SampleData.create().let { data ->
        data.copy(
            bookings = data.bookings + listOf(
                Booking(10, "", BookingType.WEDDING, BookingStatus.CONFIRMED, 1, today, 14 * 60, 16 * 60, 40, 45, "Rose Garden"),
                Booking(11, "Cocktail hour", BookingType.EVENT, BookingStatus.ENQUIRY, 3, today, 17 * 60, 18 * 60, 30, 30, "Harbour View Hotel"),
                Booking(12, "Isla's lesson", BookingType.LESSON, BookingStatus.CONFIRMED, 2, today, 9 * 60, 9 * 60 + 45),
                Booking(13, "Morning tea", BookingType.OTHER, BookingStatus.CANCELLED, 3, today, 10 * 60, 11 * 60),
            ),
        )
    }

    @Test fun aBusyDay() {
        compose.openHarpy(Routes.CALENDAR, busy())
        compose.onNodeWithContentDescription("${today.asFullDate(today)}, 3 bookings, overlap").performClick()
        compose.onNodeWithText("Wedding, Priya Nair overlaps with Cocktail hour").assertIsDisplayed()
        compose.screenshot("calendar-busy-day")
        compose.onNodeWithContentDescription("Isla's lesson", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Booking").assertIsDisplayed()
    }

    @Test fun smallPhoneWithLargeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(1.5f)
        compose.openHarpy(Routes.booking(10), busy())
        compose.screenshot("booking-large-text")
    }

    private fun full() = SampleData.create().let { data ->
        data.copy(bookings = data.bookings.map {
            if (it.id != 1L) it else it.copy(
                runningOrder = "3:00 pm prelude as guests arrive\n3:30 pm processional\n4:15 pm drinks on the lawn", dressCode = "Black formal",
                accessNotes = "Gravel path from the car park, no stairs", notes = "Ask for Jo at the gate", feeCents = 65_000,
            )
        })
    }

    @Test fun everyDetailOfABooking() {
        compose.openHarpy(Routes.booking(1), full())
        compose.screenshot("event")
        compose.onNodeWithText("$650.00").performScrollTo().assertIsDisplayed()
        listOf("Details", "Dress code", "Getting the harp in", "Notes").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("Ask for Jo at the gate").performScrollTo().assertIsDisplayed()
        compose.screenshot("event-lower")
        compose.onNodeWithText("Running order").assertDoesNotExist()
    }

    @Test fun anEnquirySaysWhoseFeeItIs() {
        val enquiry = full().let { data -> data.copy(bookings = data.bookings.map { if (it.id != 1L) it else it.copy(status = BookingStatus.ENQUIRY, feeProposed = true) }) }
        compose.openHarpy(Routes.booking(1), enquiry)
        compose.screenshot("event-enquiry")
        compose.onNodeWithText("Proposed by the client").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Edit booking").performClick()
        compose.onNodeWithText("Quoted by me").performScrollTo().performClick()
        compose.onNodeWithText("Fee I quoted").assertTextContains("650.00")
        compose.screenshot("booking-fee-enquiry")
        compose.onNodeWithText("Enquiry").performClick()
        compose.onNodeWithText("Confirmed").performClick()
        compose.onNodeWithText("Quoted by me").assertDoesNotExist()
        compose.onNode(hasText("Fee") and hasText("650.00")).performScrollTo().performTextReplacement("700")
        compose.screenshot("booking-fee-confirmed")
    }

    @Test fun everyDetailInTheLargestText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.booking(1), full())
        compose.screenshot("event-largest")
        compose.onNodeWithText("Ask for Jo at the gate").performScrollTo()
        compose.screenshot("event-largest-lower")
    }

    @Test fun booking() {
        compose.openHarpy(Routes.booking(1))
        compose.onNodeWithText("Leave").assertIsDisplayed()
        compose.screenshot("booking")
        compose.onNodeWithText("Add invoice").performScrollTo()
        compose.screenshot("booking-lower")
    }

    @Test fun bookingDark() {
        compose.openHarpy(Routes.booking(10), busy(), dark = true)
        compose.screenshot("booking-dark")
    }

    @Test fun newBooking() {
        compose.openHarpy(Routes.editBooking())
        compose.screenshot("booking-new")
        compose.onNodeWithText("Venue").performScrollTo().performTextInput("harb")
        compose.onNodeWithText("Harbour View Hotel").performScrollTo().performClick()
        compose.onNodeWithText("38.4").performScrollTo().assertIsDisplayed()
        compose.screenshot("booking-new-lower")
    }

    @Test fun newLessonWithANewClientThatRepeats() {
        compose.openHarpy(Routes.editBooking())
        compose.onNodeWithText("Lesson").performClick()
        compose.onNodeWithText("Choose a client").performClick()
        compose.onNodeWithText("Add a new client").performClick()
        compose.onNodeWithText("Name").performTextInput("Mei Lin")
        compose.onNodeWithText("Leave empty to call it “Lesson, Mei Lin”").assertExists()
        compose.onNodeWithText("Doesn't repeat").performScrollTo().performClick()
        compose.onNodeWithText("Every week").performClick()
        compose.onNodeWithText("How many bookings").performScrollTo().performTextReplacement("10")
        compose.onNodeWithText("Add 10 bookings").assertIsDisplayed()
        compose.screenshot("booking-new-lesson")
    }

    @Test fun choosingAClientNamesTheBooking() {
        compose.openHarpy(Routes.editBooking())
        compose.onNodeWithText("Choose a client").performClick()
        compose.onNodeWithText("Tom Whitlam (Isla)").performClick()
        compose.onNodeWithText("Leave empty to call it “Wedding, Tom Whitlam”").assertIsDisplayed()
    }

    @Test fun missingClientNameStopsTheSave() {
        compose.openHarpy(Routes.editBooking())
        compose.onNodeWithText("Choose a client").performClick()
        compose.onNodeWithText("Add a new client").performClick()
        compose.onNodeWithText("Add booking").performClick()
        compose.onNodeWithText("Add the new client's name, or choose no client.").assertIsDisplayed()
        compose.screenshot("booking-new-problem")
    }

    @Test fun editBookingDark() {
        compose.openHarpy(Routes.editBooking(1), dark = true)
        compose.onNode(hasText("Return trip")).performScrollTo()
        compose.screenshot("booking-edit-dark")
        compose.onNodeWithText("Delete booking").performScrollTo().performClick()
        compose.onNodeWithText("Delete this booking?").assertIsDisplayed()
    }

    /** The whole path through the real database: form, save, booking screen, change of status, delete. */
    @Test fun addingABookingThenDeletingIt() {
        val viewModel = HarpyViewModel(ApplicationProvider.getApplicationContext<Application>())
        compose.setContent {
            val data by viewModel.data.collectAsState()
            HarpyTheme { data?.let { HarpyRoot(it, viewModel, Routes.editBooking()) } }
        }
        fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        waitFor("New booking")
        compose.onNodeWithText("Choose a client").performClick()
        compose.onNodeWithText("Add a new client").performClick()
        compose.onNodeWithText("Name").performTextInput("Mei Lin")
        compose.onNodeWithText("Only an enquiry").performScrollTo().performClick()
        compose.onNodeWithText("Add booking").performClick()
        compose.onNodeWithText("Choose the date.").assertIsDisplayed()
        compose.screenshot("booking-new-no-date")
        compose.onNodeWithText("Not chosen yet").performScrollTo().performClick()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("Not chosen yet").assertDoesNotExist()
        compose.onNodeWithText("Add booking").performClick()
        waitFor("Wedding, Mei Lin")
        assertEquals(BookingStatus.ENQUIRY, viewModel.data.value!!.bookings.single().status)
        compose.onNodeWithText("Enquiry").performClick()
        compose.onNodeWithText("Confirmed").performClick()
        waitFor("Confirmed")
        assertEquals(BookingStatus.CONFIRMED, viewModel.data.value!!.bookings.single().status)
        compose.onNodeWithContentDescription("Edit booking").performClick()
        compose.onNodeWithText("Delete booking").performScrollTo().performClick()
        compose.onNodeWithText("Delete").performClick()
        waitFor("No bookings coming up")
        assertTrue(viewModel.data.value!!.bookings.isEmpty())
        assertEquals("the client stays", listOf("Mei Lin"), viewModel.data.value!!.clients.map { it.name })
    }

    @Test fun savingAFormAddsTheClientAndEveryRepeat() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), HarpyDb::class.java).build()
        try {
            val lesson = Booking(type = BookingType.LESSON, date = 100, venue = " Studio ")
            val first = db.save(BookingForm(lesson, newClient = Client(name = " Mei Lin "), everyWeeks = 1, times = 3))
            val data = db.load()
            assertEquals(listOf(100L, 107L, 114L), data.bookings.map { it.date })
            assertEquals(100L, data.booking(first)!!.date)
            assertEquals("Studio", data.booking(first)!!.venue)
            assertEquals(listOf("Mei Lin"), data.clients.map { it.name })
            assertTrue(data.bookings.all { it.clientId == data.clients.single().id })
            assertTrue("a lesson at home has nothing to pack", data.packing.isEmpty())
            val away = db.save(BookingForm(lesson.copy(travelMinutes = 20)))
            assertTrue(db.load().packingFor(away).isNotEmpty())
        } finally {
            db.close()
        }
    }
}
