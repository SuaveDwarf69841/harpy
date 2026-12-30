package app.harpy.feature.bookings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.data.OwnBookingType
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate

/** The kinds of booking that the harpist adds to the list, through the real database. */
@RunWith(RobolectricTestRunner::class)
class BookingTypesTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private lateinit var app: LiveApp

    private fun open(vararg types: String, route: String = Routes.editBooking(date = today + 1, clientId = 1), dark: Boolean = false, more: List<Booking> = emptyList()) {
        val data = SampleData.create().let { it.copy(bookings = it.bookings + more, ownBookingTypes = types.mapIndexed { i, name -> OwnBookingType(i + 1L, name, i) }) }
        app = LiveApp(compose, route, data, dark)
    }

    private fun chip(text: String) = compose.onNode(isSelectable() and hasText(text))
    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    /** The dialog's own button, because one on the screen under it can say the same. */
    private fun answer(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isDialog())).performClick()
    private val name get() = compose.onNode(hasSetTextAction() and hasText("What kind of gig"))
    private val other get() = compose.onNode(hasSetTextAction() and hasText("What kind of booking"))
    private fun HarpyData.names() = ownBookingTypes.map { it.name }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun popup(name: String) = captureScreenRoboImage("build/screenshots/$name.png")

    @Test fun oneThatIsAddedStaysInTheList() {
        open()
        compose.screenshot("gig-types-new-booking")
        tap("Add gig")
        name.performTextInput(" corporate event ")
        name.assertTextContains(" corporate event ")
        popup("gig-types-add")
        answer("Add")
        chip("Corporate event").assertIsSelected()
        other.assertDoesNotExist()
        app.until { it.names() == listOf("corporate event") }
        chip("Corporate event").assertIsSelected()
        compose.onNodeWithText("Leave empty to call it “Corporate event, Priya Nair”").assertExists()
        compose.screenshot("gig-types-added")
        compose.onNodeWithText("Add booking").performClick()
        app.untilShown("Corporate event, Priya Nair")
        val saved = app.load().bookings.maxBy { it.id }
        assertEquals(BookingType.OTHER to "corporate event", saved.type to saved.otherType)
    }

    @Test fun itIsThereForTheNextBooking() {
        open("corporate event", "hospital visit")
        chip("Wedding").assertIsSelected()
        chip("Hospital visit").assertIsNotSelected().performClick()
        chip("Hospital visit").assertIsSelected()
        chip("Wedding").assertIsNotSelected()
        other.assertDoesNotExist()
        compose.onNodeWithText("Add booking").performClick()
        app.untilShown("Hospital visit, Priya Nair")
        assertEquals("hospital visit", app.load().bookings.maxBy { it.id }.otherType)
    }

    @Test fun anEarlierBookingCanTakeIt() {
        open("corporate event", route = Routes.editBooking(3))
        chip("Event").assertIsSelected()
        tap("Corporate event")
        compose.onNodeWithText("Save").performClick()
        assertEquals("corporate event", app.until { it.booking(3)!!.type == BookingType.OTHER }.booking(3)!!.otherType)
    }

    @Test fun oneThatIsThereAlreadyIsOnlyChosen() {
        open("corporate event")
        tap("Add gig")
        name.performTextInput("Corporate Event")
        answer("Add")
        chip("Corporate event").assertIsSelected()
        tap("Add gig")
        name.performTextInput("funeral")
        answer("Add")
        chip("Funeral").assertIsSelected()
        app.settle()
        assertEquals(listOf("corporate event"), app.load().names())
    }

    @Test fun itNeedsAName() {
        open()
        tap("Add gig")
        name.performTextInput("  ")
        answer("Add")
        compose.onNodeWithText("Give it a name").assertIsDisplayed()
        answer("Cancel")
        name.assertDoesNotExist()
        chip("Wedding").assertIsSelected()
        app.settle()
        assertEquals(emptyList<String>(), app.load().names())
    }

    @Test fun wordsTypedUnderOtherCanBeKept() {
        open(more = listOf(Booking(30, type = BookingType.OTHER, clientId = 3, date = today - 3, otherType = "vow renewal")))
        tap("Add gig")
        answer("vow renewal")
        name.assertTextContains("vow renewal")
        answer("Cancel")
        tap("Other")
        other.performTextInput("garden party")
        // Whatever is under "Other" at the time is probably what they want to keep.
        tap("Add gig")
        name.assertTextContains("garden party")
        answer("Add")
        chip("Garden party").assertIsSelected()
        app.until { it.names() == listOf("garden party") }
    }

    @Test fun typingTheNameOfOneKeepsTheField() {
        open("party")
        tap("Other")
        other.performTextInput("party")
        chip("Other").assertIsSelected()
        chip("Party").assertIsNotSelected()
        other.performTextInput(" on a boat")
        other.assertTextContains("party on a boat")
        // Words are still there after a look at something else.
        tap("Lesson")
        other.assertDoesNotExist()
        tap("Other")
        other.assertTextContains("party on a boat")
        // A name from the list isn't left behind as if it had been typed.
        tap("Party")
        tap("Other")
        other.assertTextContains("")
        compose.onNodeWithText("Such as a recording session. Leave empty to call it “Other”.").assertExists()
    }

    @Test fun tryingOneLeavesNothingToDiscard() {
        open("corporate event", route = Routes.editBooking(1))
        tap("Corporate event")
        tap("Wedding")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard your changes?").assertDoesNotExist()
    }

    @Test fun aNewNameIsForBookingsFromNowOn() {
        // Added on the phone and on the website, so it is there twice.
        open("coporate event", "Coporate event", route = Routes.editBooking(30), more = listOf(30L, 31L).map { Booking(it, type = BookingType.OTHER, clientId = 3, date = today - it, otherType = "coporate event") })
        chip("Coporate event").assertIsSelected()
        tap("Rename or delete this gig type")
        name.assertTextContains("coporate event")
        popup("gig-types-edit")
        name.performTextReplacement("corporate event")
        answer("Save")
        chip("Corporate event").assertIsSelected()
        assertEquals(listOf("corporate event", "corporate event"), app.until { "coporate event" !in it.names() }.names())
        chip("Coporate event").assertDoesNotExist()
        compose.onNodeWithText("Save").performClick()
        val after = app.until { it.booking(30)!!.otherType == "corporate event" }
        assertEquals("the one that isn't open is left alone", "coporate event", after.booking(31)!!.otherType)
    }

    @Test fun twoCannotHaveTheSameName() {
        open("corporate event", "party")
        tap("Party")
        tap("Rename or delete this gig type")
        name.performTextReplacement("Corporate event")
        answer("Save")
        compose.onNodeWithText("“Corporate event” is in the list already").assertIsDisplayed()
        name.performTextReplacement("wedding")
        compose.onNodeWithText("“Wedding” is in the list already").assertIsDisplayed()
        // Only its capitals.
        name.performTextReplacement("Party")
        answer("Save")
        assertEquals(listOf("corporate event", "Party"), app.until { "Party" in it.names() }.names())
    }

    @Test fun oneThatWasDeletedCanBePutBack() {
        open("corporate event", route = Routes.editBooking(30), more = listOf(Booking(30, type = BookingType.OTHER, clientId = 3, date = today, otherType = "corporate event")))
        tap("Rename or delete this gig type")
        answer("Delete")
        app.untilShown("Deleted gig type, Corporate event")
        assertEquals(emptyList<String>(), app.load().names())
        // The booking still is what it was.
        chip("Corporate event").assertDoesNotExist()
        chip("Other").assertIsSelected()
        other.assertTextContains("corporate event")
        compose.screenshot("gig-types-deleted")
        compose.onNodeWithText("Put back").performClick()
        app.until { it.names() == listOf("corporate event") }
        chip("Corporate event").assertIsSelected()
        other.assertDoesNotExist()
    }

    private val many = arrayOf("corporate event", "hospital visit", "vow renewal", "recording session", "aged care concert", "Christmas party at the Harbour View Hotel ballroom")

    @Test fun aLongListInTheDark() {
        open(*many, dark = true)
        chip("Christmas party at the Harbour View Hotel ballroom").performClick()
        compose.screenshot("gig-types-many-dark")
    }

    @Test fun aLongListWithLargeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        open(*many)
        chip("Christmas party at the Harbour View Hotel ballroom").performScrollTo().performClick()
        compose.screenshot("gig-types-many-large")
        tap("Rename or delete this gig type")
        name.assertTextContains("Christmas party at the Harbour View Hotel ballroom")
        popup("gig-types-edit-large")
        answer("Cancel")
        tap("Add gig")
        name.assertExists()
        popup("gig-types-add-large")
    }
}
