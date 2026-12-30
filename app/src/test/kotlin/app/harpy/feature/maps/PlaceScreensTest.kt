package app.harpy.feature.maps

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.TestHarpyApp
import app.harpy.data.HarpyData
import app.harpy.feature.gigs.withGigs
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.problems
import app.harpy.ui.screenshot
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h2400dp-xhdpi")
class PlaceScreensTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<TestHarpyApp>()
    private val google = app.google
    private val today = LocalDate.now().toEpochDay()
    private val sample = SampleData.create()
    private val home = "1 Example Street, Fremantle WA 6160"
    private val barn = "3210 Example Rd, Caversham WA 6055"
    private val says = "Google Maps says 33 min and 31.2 km each way from $home. That's in the usual traffic, to be there by"

    private fun connected(data: HarpyData = sample) = data.copy(settings = data.settings.copy(mapsKey = google.key))
    /** Harpy stores blank settings when it starts, and those win over the sample's. */
    private fun open(route: String, data: HarpyData, dark: Boolean = false): LiveApp {
        val settings = data.settings.copy(nextQuoteNumber = 1, nextInvoiceNumber = 1)
        runBlocking { app.db.settings().insertIfMissing(settings); app.db.settings().update(settings) }
        return LiveApp(compose, route, data, dark)
    }
    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))
    private fun type(label: String, text: String) = field(label).performScrollTo().performTextReplacement(text)
    private fun press(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun pressBar(text: String) = compose.onNodeWithText(text).performClick()
    private fun isShown(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun aVenueFillsInItsAddressAndTheDrive() {
        val live = open(Routes.editBooking(date = today + 30), connected())
        type("Venue", "bank")
        live.untilShown("Banksia Barn")
        compose.onNodeWithText("Google Maps").assertIsDisplayed()
        compose.onNodeWithText("3210 Example Road, Caversham WA").assertIsDisplayed()
        assertEquals(emptyList<String>(), compose.problems())
        compose.screenshot("maps-suggestions")

        press("Banksia Barn")
        live.untilHas("Travel, one way", "35")
        field("Venue").assertTextContains("Banksia Barn")
        field("Address").assertTextContains(barn)
        field("Return trip").assertTextContains("62.5")
        field("Setup").assertTextContains("45")
        compose.onNodeWithText("$says 2:15 pm.").performScrollTo().assertIsDisplayed()
        assertEquals("the list goes away", 0, compose.onAllNodesWithText("Banksia Community Hall and Performing Arts Centre").fetchSemanticsNodes().size)
        assertEquals("it was asked once for each", listOf(1, 1), listOf(google.asked("geocode/places").size, google.asked("computeRoutes").size))
        assertEquals(emptyList<String>(), compose.problems())
        compose.screenshot("maps-filled-in")

        type("Setup", "75")
        live.untilShown("$says 1:45 pm.")
        assertEquals("the traffic is for when they leave", 2, google.asked("computeRoutes").map { it.text("departureTime") }.distinct().size)

        pressBar("Add booking")
        val saved = live.until { it.bookings.size == sample.bookings.size + 1 }.bookings.maxBy { it.id }
        assertEquals(listOf("Banksia Barn", barn, 35, 75, 625L), listOf(saved.venue, saved.address, saved.travelMinutes, saved.setupMinutes, saved.returnKmTenths))
    }

    @Test fun withoutTheDayThereIsNoTraffic() {
        val live = open(Routes.editBooking(), connected())
        type("Address", "12 sample")
        live.untilShown("12 Sample Street")
        press("12 Sample Street")
        live.untilShown("Google Maps says 33 min and 31.2 km each way from $home. That's without traffic. Choose the date to allow for it.")
        field("Address").assertTextContains("12 Sample St, Fremantle WA 6160")
        assertTrue("a street address isn't a venue", field("Venue").fetchSemanticsNode().config.toString().let { "Sample" !in it })
        compose.screenshot("maps-no-date")
    }

    @Test fun figuresThatWereTypedStay() {
        val live = open(Routes.editBooking(date = today + 30), connected())
        type("Travel, one way", "50")
        type("Venue", "banksia barn")
        live.untilShown("Banksia Barn")
        press("Banksia Barn")
        live.untilHas("Return trip", "62.5")
        field("Travel, one way").assertTextContains("50")
        compose.screenshot("maps-own-figures")
        press("Use Google's figures")
        field("Travel, one way").assertTextContains("35")
        assertEquals("no need for the button now", 0, compose.onAllNodesWithText("Use Google's figures").fetchSemanticsNodes().size)
    }

    @Test fun anAddressCanBeTypedAndTheSaveWaitsForTheDrive() {
        val live = open(Routes.editBooking(date = today + 30), connected())
        type("Venue", "Priya's garden")
        type("Address", "7 Example Road, Midland")
        val slow = CountDownLatch(1)
        google.hold = slow
        pressBar("Add booking")
        live.untilShown(WAITING_LABEL)
        compose.screenshot("maps-waiting")
        slow.countDown()
        val saved = live.until { it.bookings.size == sample.bookings.size + 1 }.bookings.maxBy { it.id }
        assertEquals(listOf("Priya's garden", "7 Example Road, Midland", 35, 625L), listOf(saved.venue, saved.address, saved.travelMinutes, saved.returnKmTenths))
    }

    @Test fun pressingSaveTwiceDoesntWait() {
        val live = open(Routes.editBooking(date = today + 30), connected())
        type("Address", "7 Example Road, Midland")
        val slow = CountDownLatch(1)
        google.hold = slow
        pressBar("Add booking")
        live.untilShown(WAITING_LABEL)
        pressBar(WAITING_LABEL)
        val saved = live.until { it.bookings.size == sample.bookings.size + 1 }.bookings.maxBy { it.id }
        assertEquals("the usual travel", 30 to 0L, saved.travelMinutes to saved.returnKmTenths)
        slow.countDown()
    }

    @Test fun withoutASignalTheFormStillWorks() {
        val live = open(Routes.editBooking(date = today + 30), connected())
        google.lost = IOException("no signal")
        type("Venue", "bank")
        live.untilShown(MapsProblem.OFFLINE.text)
        type("Address", "7 Example Road, Midland")
        pressBar("Add booking")
        live.untilShown("Google Maps didn't fill in the travel. Check it, then press again to save.")
        compose.screenshot("maps-offline")
        google.lost = null
        press("Try again")
        live.untilHas("Travel, one way", "35")
        assertEquals("no longer a problem", 0, compose.onAllNodesWithText("Google Maps didn't fill in the travel. Check it, then press again to save.").fetchSemanticsNodes().size)

        google.lost = IOException("no signal")
        type("Address", "9 Example Road, Midland")
        pressBar("Add booking")
        live.untilShown("Google Maps didn't fill in the travel. Check it, then press again to save.")
        pressBar("Add booking")
        assertEquals("9 Example Road, Midland", live.until { it.bookings.size == sample.bookings.size + 1 }.bookings.maxBy { it.id }.address)
    }

    @Test fun aBookingThatHasAnAddressIsLeftAlone() {
        val live = open(Routes.editBooking(1), connected())
        live.settle()
        field("Travel, one way").assertTextContains("45")
        assertEquals("nothing is asked by itself", 0, google.asked.size)
        press("Work out the drive with Google Maps")
        live.untilHas("Travel, one way", "35")
        type("Venue", "Sandalford Estate, the cellar")
        live.settle()
        field("Address").assertTextContains("3210 West Swan Road, Caversham WA")
        compose.screenshot("maps-edit-booking")
    }

    @Test fun playedHereBefore() {
        val live = open(Routes.editBooking(date = today + 30), connected())
        type("Venue", "sandal")
        press("Sandalford Estate")
        field("Travel, one way").assertTextContains("45")
        live.untilSaid("Last time you allowed 45 min.")
        field("Travel, one way").assertTextContains("35")
        field("Address").assertTextContains("3210 West Swan Road, Caversham WA")
    }

    @Test fun nothingIsAskedWithoutAKey() {
        val live = open(Routes.editBooking(date = today + 30), sample)
        type("Venue", "banksia barn")
        type("Address", "7 Example Road, Midland")
        live.settle()
        assertEquals(0, google.asked.size)
        type("Address", "")
        press("Connect Google Maps to fill in the address and travel")
        live.untilShown("Open Google's page")
    }

    @Test fun whereTheySetOffFromIsAskedOnce() {
        val live = open(Routes.editBooking(date = today + 30), connected().let { it.copy(settings = it.settings.copy(address = "PO Box 12, Fremantle WA 6959")) })
        type("Venue", "barn")
        live.untilShown("Banksia Barn")
        press("Banksia Barn")
        live.untilShown("Harpy can work out the drive once it knows where you set off from.")
        compose.screenshot("maps-no-start")
        press("Add where you set off from")
        val dialog = compose.onNode(hasSetTextAction() and hasText("Start address"))
        dialog.performTextInput("12 sam")
        live.untilShown("12 Sample Street")
        compose.onNode(isDialog()).assertExists()
        compose.onNodeWithText("12 Sample Street").performClick()
        live.untilHas("Start address", "12 Sample St, Fremantle WA 6160")
        compose.onNodeWithText("Save").performClick()
        live.untilHas("Travel, one way", "35")
        assertEquals("12 Sample St, Fremantle WA 6160", live.load().settings.startAddress)
        assertTrue(isShown("each way from 12 Sample St, Fremantle WA 6160."))
    }

    @Test fun aGigGetsItsTravelToo() {
        val live = open(Routes.editGig(), connected(SampleData.create().withGigs(today)))
        val before = live.load().gigs.size
        press("Other")
        type("Venue", "bank")
        live.untilShown("Banksia Barn")
        press("Banksia Barn")
        live.untilSaid("Google Maps says 33 min")
        field("Address").assertTextContains(barn)
        compose.screenshot("maps-gig")
        press("Date")
        compose.onNodeWithText("OK").performClick()
        live.untilSaid("usual traffic")
        pressBar("Make the plan")
        val data = live.until { it.gigs.size == before + 1 }
        val booking = data.booking(data.gigs.maxBy { it.id }.bookingId)!!
        assertEquals(listOf("Banksia Barn", barn, 35, 625L), listOf(booking.venue, booking.address, booking.travelMinutes, booking.returnKmTenths))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun onASmallPhoneWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        val live = open(Routes.editBooking(date = today + 30), connected(), dark = true)
        type("Venue", "bank")
        live.untilShown("Banksia Barn")
        live.settle()
        assertEquals(emptyList<String>(), compose.problems())
        compose.onNodeWithText("Banksia Barn").assertIsDisplayed()
        compose.screenshot("maps-suggestions-small")
        press("Banksia Barn")
        live.untilHas("Travel, one way", "35")
        compose.onNodeWithText(says, substring = true).performScrollTo()
        assertEquals(emptyList<String>(), compose.problems())
        compose.screenshot("maps-filled-in-small")
    }

    private fun LiveApp.untilSaid(part: String) = until { isShown(part) }
    private fun LiveApp.untilHas(label: String, value: String) = until { field(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text == value }
}
