package app.harpy.feature.bookings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.HarpyData
import app.harpy.data.OwnGenre
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The genres of music that a client asked for, and the ones that the harpist adds to the list, through the real database. */
@RunWith(RobolectricTestRunner::class)
class GenresTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private lateinit var app: LiveApp

    private fun open(vararg genres: String, route: String = Routes.editBooking(date = today + 1, clientId = 1), dark: Boolean = false, more: List<Booking> = emptyList()) {
        val data = SampleData.create().let { it.copy(bookings = it.bookings + more, ownGenres = genres.mapIndexed { i, name -> OwnGenre(i + 1L, name, i) }) }
        app = LiveApp(compose, route, data, dark)
    }
    private fun wedding(id: Long, genres: String) = Booking(id, clientId = 3, date = today + id, genres = genres)

    private fun chip(text: String) = compose.onNode(isSelectable() and hasText(text))
    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    /** The dialog's own button, because one on the screen under it can say the same. */
    private fun answer(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isDialog())).performClick()
    private val name get() = compose.onNode(hasSetTextAction() and hasText("Genre"))
    private fun HarpyData.names() = ownGenres.map { it.name }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun popup(name: String) = captureScreenRoboImage("build/screenshots/$name.png")

    @Test fun oneThatIsAddedStaysInTheList() {
        open()
        compose.onNodeWithText("Genre of music").assertIsDisplayed()
        compose.screenshot("genres-new-booking")
        tap("Add genre")
        name.performTextInput(" bossa  nova ")
        name.assertTextContains(" bossa  nova ")
        popup("genres-add")
        answer("Add")
        chip("Bossa nova").assertIsSelected()
        app.until { it.names() == listOf("Bossa nova") }
        chip("Bossa nova").assertIsSelected()
        chip("Wedding").assertIsSelected()
        compose.screenshot("genres-added")
        compose.onNodeWithText("Add booking").performClick()
        app.untilShown("Genre requested")
        compose.onNodeWithText("Bossa nova").performScrollTo().assertIsDisplayed()
        assertEquals("Bossa nova", app.load().bookings.maxBy { it.id }.genres)
    }

    @Test fun aClientCanAskForMoreThanOne() {
        open("Bossa nova")
        listOf("Pop", "Bossa nova", "Classical", "Jazz").forEach { chip(it).assertIsNotSelected().performScrollTo().performClick().assertIsSelected() }
        chip("Jazz").performClick().assertIsNotSelected()
        compose.screenshot("genres-chosen")
        compose.onNodeWithText("Add booking").performClick()
        app.untilShown("Genres requested")
        compose.onNodeWithText("Classical, Pop, Bossa nova").performScrollTo().assertIsDisplayed()
        compose.screenshot("genres-booking")
        assertEquals("in the order of the list", "Classical\nPop\nBossa nova", app.load().bookings.maxBy { it.id }.genres)
    }

    @Test fun noneIsFineToo() {
        open()
        compose.onNodeWithText("Add booking").performClick()
        app.untilShown("Details, dress code, getting the harp in and notes")
        compose.onNodeWithText("Genre requested").assertDoesNotExist()
        assertEquals("", app.load().bookings.maxBy { it.id }.genres)
    }

    @Test fun anEarlierBookingCanTakeOne() {
        open(route = Routes.editBooking(1))
        tap("Celtic")
        compose.onNodeWithText("Save").performClick()
        val after = app.until { it.booking(1)!!.genres == "Celtic" }
        assertEquals("nothing else on it changes", SampleData.create().bookings.first { it.id == 1L }.copy(genres = "Celtic"), after.booking(1)!!.copy(addedOn = null))
    }

    @Test fun tryingOneLeavesNothingToDiscard() {
        open(route = Routes.editBooking(31), more = listOf(wedding(31, "Classical\nPop")))
        chip("Classical").assertIsSelected()
        listOf("Jazz", "Classical", "Jazz", "Classical").forEach(::tap)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard your changes?").assertDoesNotExist()
    }

    @Test fun oneThatIsThereAlreadyIsOnlyChosen() {
        open("Bossa nova")
        listOf("BOSSA NOVA" to "Bossa nova", "jazz" to "Jazz", "bossa nova" to "Bossa nova").forEach { (typed, shown) ->
            tap("Add genre")
            name.performTextInput(typed)
            answer("Add")
            chip(shown).assertIsSelected()
        }
        app.settle()
        assertEquals(listOf("Bossa nova"), app.load().names())
    }

    @Test fun itNeedsAName() {
        open()
        tap("Add genre")
        name.performTextInput("  ")
        answer("Add")
        compose.onNodeWithText("Give it a name").assertIsDisplayed()
        answer("Cancel")
        name.assertDoesNotExist()
        app.settle()
        assertEquals(emptyList<String>(), app.load().names())
    }

    @Test fun aNewNameIsForBookingsFromNowOn() {
        // Added on the phone and on the website, so it is there twice.
        open("Bosa nova", "bosa nova", "Musicals", route = Routes.editBooking(31), more = listOf(wedding(31, "Classical\nBosa nova"), wedding(32, "Bosa nova")))
        compose.onNodeWithText("Rename or delete “Classical”").assertDoesNotExist()
        tap("Rename or delete “Bosa nova”")
        name.assertTextContains("Bosa nova")
        popup("genres-edit")
        name.performTextReplacement("musicals")
        answer("Save")
        compose.onNodeWithText("“Musicals” is in the list already").assertIsDisplayed()
        name.performTextReplacement("bossa nova")
        answer("Save")
        chip("Bossa nova").assertIsSelected()
        chip("Classical").assertIsSelected()
        assertEquals(listOf("Bossa nova", "Bossa nova", "Musicals"), app.until { "Bosa nova" !in it.names() }.names())
        chip("Bosa nova").assertDoesNotExist()
        compose.onNodeWithText("Save").performClick()
        val after = app.until { it.booking(31)!!.genres == "Classical\nBossa nova" }
        assertEquals("the one that isn't open is left alone", "Bosa nova", after.booking(32)!!.genres)
    }

    @Test fun aNameThatOnlyChangedItsCapitalsIsTheSameOne() {
        open("Bossa Nova", route = Routes.editBooking(31), more = listOf(wedding(31, "Bossa nova")))
        compose.onAllNodes(isSelectable() and hasText("Bossa nova", ignoreCase = true)).assertCountEquals(1)
        chip("Bossa Nova").assertIsSelected()
        tap("Rename or delete “Bossa Nova”")
        name.performTextReplacement("Bossa nova")
        answer("Save")
        app.until { it.names() == listOf("Bossa nova") }
        chip("Bossa nova").assertIsSelected().performClick().assertIsNotSelected()
    }

    @Test fun oneThatWasDeletedCanBePutBack() {
        open("Bossa nova")
        tap("Bossa nova")
        tap("Rename or delete “Bossa nova”")
        answer("Delete")
        app.untilShown("Deleted genre, Bossa nova")
        assertEquals(emptyList<String>(), app.load().names())
        chip("Bossa nova").assertDoesNotExist()
        compose.onNodeWithText("Put back").performClick()
        app.until { it.names() == listOf("Bossa nova") }
        chip("Bossa nova").assertIsNotSelected()
    }

    @Test fun deletingOneLeavesTheBookingsThatHaveIt() {
        open("Bossa nova", route = Routes.editBooking(31), more = listOf(wedding(31, "Bossa nova")))
        tap("Rename or delete “Bossa nova”")
        answer("Delete")
        app.untilShown("Deleted genre, Bossa nova")
        compose.onNodeWithText("Rename or delete “Bossa nova”").assertDoesNotExist()
        // This booking still has it, and can let go of it and take it again.
        chip("Bossa nova").assertIsSelected().performClick().assertIsNotSelected().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard your changes?").assertDoesNotExist()
        assertEquals("Bossa nova", app.load().booking(31)!!.genres)
    }

    @Test fun theSetListSaysWhatWasAskedFor() {
        open(route = Routes.setList(31), more = listOf(wedding(31, "Classical\nBossa nova")))
        compose.onNodeWithText("Genre requested: Classical, Bossa nova", substring = true).assertIsDisplayed()
        compose.screenshot("genres-set-list")
    }

    @Test fun aLessonDoesNotAsk() {
        open()
        tap("Lesson")
        compose.onNodeWithText("Genre of music").assertDoesNotExist()
        tap("Wedding")
        tap("Folk")
        // Unless something was chosen, because it would be kept without showing.
        tap("Lesson")
        chip("Folk").assertIsSelected()
    }

    private val many = arrayOf("Bossa nova", "Musicals", "80s rock", "Christmas carols", "Traditional Irish", "Songs from their favourite film trilogy, in order")

    @Test fun aLongListInTheDark() {
        open(*many, dark = true)
        listOf("Classical", "80s rock", many.last()).forEach(::tap)
        compose.screenshot("genres-many-dark")
    }

    @Test fun aLongListWithLargeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        open(*many)
        tap(many.last())
        compose.onNodeWithText("Genre of music").performScrollTo()
        compose.screenshot("genres-many-large")
        tap("Rename or delete “${many.last()}”")
        name.assertTextContains(many.last())
        popup("genres-edit-large")
        answer("Cancel")
        tap("Add genre")
        name.assertExists()
        popup("genres-add-large")
    }
}
