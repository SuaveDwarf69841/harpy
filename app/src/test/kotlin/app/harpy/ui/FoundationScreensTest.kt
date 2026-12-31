package app.harpy.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyViewModel
import app.harpy.SampleData
import app.harpy.data.HarpyData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FoundationScreensTest {
    @get:Rule val compose = createComposeRule()

    @Test fun home() {
        compose.openHarpy()
        compose.onNodeWithText("Leave tomorrow at 1:30 pm").assertIsDisplayed()
        compose.screenshot("home")
    }

    @Test fun homeDark() {
        compose.openHarpy(dark = true)
        compose.screenshot("home-dark")
    }

    @Test fun theWeekAheadOpensBookingsAndTheCalendar() {
        compose.openHarpy()
        compose.onNodeWithContentDescription("Wedding, Priya Nair, 3:00 pm", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Get ready").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Isla's lesson, 4:00 pm", substring = true).assertIsDisplayed()
        compose.onNode(hasContentDescription("Today", substring = true) and hasContentDescription("Nothing booked", substring = true)).performClick()
        compose.onNodeWithContentDescription("Change view from Week").assertIsDisplayed()
    }

    @Test fun aHarpKeepsItsProportions() {
        listOf(Size(400f, 100f), Size(100f, 400f), Size(100f, 188f)).forEach { space ->
            val harp = HarpShape(space).bounds
            assertEquals(HARP_ASPECT, harp.width / harp.height, 0.001f)
            assertTrue(harp.left >= 0 && harp.top >= 0 && harp.right <= space.width && harp.bottom <= space.height)
        }
        val lengths = List(47) { i -> HarpShape(Size(100f, 188f)).string(i, 47).let { (top, end) -> end.y - top.y } }
        assertEquals("the longest string", 150f, lengths.first(), 5f)
        assertTrue("the shortest string", lengths.last() < 20f)
        assertEquals(lengths.sortedDescending(), lengths)
    }

    @Test fun homeEmpty() {
        compose.openHarpy(data = HarpyData())
        compose.onNodeWithText("No bookings coming up").assertIsDisplayed()
        compose.screenshot("home-empty")
    }

    @Test fun homeLeadsToTheHarps() {
        val sample = SampleData.create()
        var data by mutableStateOf(sample.copy(equipment = sample.equipment.filter { it.id == 2L }))
        val viewModel = HarpyViewModel(ApplicationProvider.getApplicationContext())
        compose.setContent { HarpyTheme { HarpyRoot(data, viewModel, null, {}) } }
        compose.onNodeWithText("Your harp").performScrollTo().performClick()
        compose.onNodeWithText("Celtic harp").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        data = sample
        compose.onNodeWithText("Your harps").performScrollTo()
        compose.screenshot("home-lower")
        compose.onNodeWithText("Your harps").performClick()
        compose.onNodeWithText("Concert grand harp").assertIsDisplayed()
        compose.onNodeWithText("Celtic harp").assertIsDisplayed()
    }

    @Test fun settingsWarnsBeforeLosingEdits() {
        compose.openHarpy(Routes.SETTINGS)
        compose.screenshot("settings")
        compose.onNodeWithText("Business or trading name").performTextInput("New ")
        compose.onNodeWithText("Registered for GST").performScrollTo()
        compose.screenshot("settings-lower")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard your changes?").assertIsDisplayed()
    }

    @Test fun homeTabReturnsHomeAfterFollowingALinkToAnotherTab() {
        compose.openHarpy()
        compose.onAllNodesWithText("Calendar").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Leave tomorrow at 1:30 pm").assertDoesNotExist()
        compose.onNodeWithText("Home").performClick()
        compose.onNodeWithText("Leave tomorrow at 1:30 pm").assertExists()
    }

    @Test fun everyRouteOpens() {
        val routes = listOf(
            Routes.CALENDAR, Routes.MONEY, Routes.MUSIC, Routes.TAX, Routes.CLIENTS, Routes.PACKAGES, Routes.EXPENSES, Routes.TRIPS,
            Routes.booking(1), Routes.editBooking(), Routes.editBooking(1), Routes.editBooking(date = 20_000, clientId = 1),
            Routes.client(1), Routes.editClient(), Routes.invoice(1), Routes.editInvoice(1), Routes.editInvoice(quote = true, bookingId = 1),
            Routes.editSong(), Routes.setList(1), Routes.packing(1), Routes.editExpense(), Routes.editTrip(), Routes.editTrip(bookingId = 5),
        )
        var route by mutableStateOf<String?>(null)
        val viewModel = HarpyViewModel(ApplicationProvider.getApplicationContext())
        val data = SampleData.create()
        compose.setContent { HarpyTheme { HarpyRoot(data, viewModel, route, { route = null }) } }
        routes.forEach { route = it; compose.waitForIdle() }
    }
}
