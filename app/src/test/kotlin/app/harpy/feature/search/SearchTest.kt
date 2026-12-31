package app.harpy.feature.search

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.HarpType
import app.harpy.data.HarpyData
import app.harpy.data.ServicePackage
import app.harpy.data.Song
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import app.harpy.yearsOfWork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import kotlin.system.measureTimeMillis

@RunWith(RobolectricTestRunner::class)
class SearchTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.of(2026, 12, 21).toEpochDay()
    private fun night(id: Long, year: Int, month: Int, venue: String = "Harbour View Hotel") =
        Booking(id, "", BookingType.EVENT, clientId = 1, date = LocalDate.of(year, month, 14).toEpochDay(), startMinute = 1080, endMinute = 1200, venue = venue)

    @Test fun everyWordHasToMatchInAnyOrder() {
        val data = HarpyData(
            clients = listOf(Client(1, "Zoë D'Arcy", "0400 000 001", "zoe@example.com"), Client(2, "Tom Whitlam")),
            bookings = listOf(night(1, 2024, 11), night(2, 2025, 11), night(3, 2027, 11), night(4, 2027, 3).copy(harp = HarpType.LEVER, packageId = 1, genres = "Classical\nBossa nova"), night(5, 2025, 11, "Rose Hall")),
            packages = listOf(ServicePackage(1, "Cocktail hour")),
            songs = listOf(Song(1, "Après un rêve", "Gabriel Fauré")),
        )
        val index = SearchIndex(data, today)
        assertEquals("what is ahead, then the latest first", listOf(3L, 2L, 1L), index.find("november HARBOUR").bookings.map { it.id })
        assertEquals(listOf(2L), index.find("harbour nov 2025").bookings.map { it.id })
        assertEquals("the harp and the package", listOf(4L), index.find("lever cocktail").bookings.map { it.id })
        assertEquals("accents and apostrophes don't matter", listOf(1L), index.find("zoe darcy").clients.map { it.id })
        assertEquals(listOf(1L), index.find("0400000001").clients.map { it.id })
        assertEquals(listOf(1L), index.find("faure").songs.map { it.id })
        assertEquals("the genre that was asked for", listOf(4L), index.find("bossa").bookings.map { it.id })
        assertTrue(index.find("zither").isEmpty)
        assertTrue("one letter is in nearly everything", index.find(" o ").isEmpty)
    }

    @Test fun fiveYearsAreSearchedWhileTyping() {
        val index = SearchIndex(yearsOfWork(today), today)
        val slowest = listOf("lesson", "wedding priya", "2024", "strings").maxOf { text -> (1..3).minOf { measureTimeMillis { index.find(text) } } }
        assertTrue("$slowest ms", slowest < 100)
    }

    @Test fun itOpensFromHomeAndGoesToWhatWasFound() {
        val app = LiveApp(compose, Routes.HOME)
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused()
        compose.screenshot("search")
        compose.onNode(hasSetTextAction()).performTextInput("priya")
        app.untilShown("Clients")
        compose.onNodeWithText("Wedding, Priya Nair").assertIsDisplayed()
        compose.screenshot("search-found")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("INV-0001", substring = true))
        compose.onNodeWithText("INV-0001", substring = true).performClick()
        app.untilShown("Record a payment")
        compose.onNodeWithContentDescription("Back").performClick()
        // What was found is still there.
        app.untilShown("Quotes and invoices")
        compose.onNode(hasSetTextAction()).performTextReplacement("zither")
        app.untilShown("Nothing found")
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onAllNodesWithText("Nothing found").assertCountEquals(0)
    }

    @Test fun longListsStartShort() {
        val app = LiveApp(compose, Routes.SEARCH, SampleData.create().let { d -> d.copy(bookings = d.bookings + (0..11).map { night(50L + it, 2020 + it % 4, 1 + it % 12, "Lakeside") }) })
        compose.onNode(hasSetTextAction()).performTextInput("lakeside")
        app.untilShown("Show all 12")
        compose.onNodeWithText("Show all 12").performClick()
        compose.onAllNodesWithText("Show all 12").assertCountEquals(0)
    }
}
