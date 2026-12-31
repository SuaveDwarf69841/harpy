package app.harpy.feature.home

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.HarpType
import app.harpy.data.HarpyData
import app.harpy.domain.asRelativeDate
import app.harpy.ui.openHarpy
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The top of Home. web/test/home.test.mjs has the same cases for when to leave. */
@RunWith(RobolectricTestRunner::class)
class CoverTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.now().toEpochDay()

    private fun open(vararg harps: Pair<Long, HarpType>) {
        val sample = SampleData.create(today)
        compose.openHarpy(data = sample.copy(bookings = sample.bookings.map { it.copy(harp = harps.toMap()[it.id]) }))
    }

    @Test fun namesTheNextThreeWithWhenTheyAreAndTheHarp() {
        open(1L to HarpType.PEDAL, 2L to HarpType.LEVER)
        compose.onNodeWithText("Wedding, Priya Nair").assertTextEquals("Wedding, Priya Nair", "Tomorrow, 3:00 pm", "Pedal harp")
        compose.onNodeWithText("Isla's lesson").assertTextEquals("Isla's lesson", "${(today + 3).asRelativeDate(today)}, 4:00 pm", "Lever harp")
        // Nobody has said which harp this one is on.
        compose.onNodeWithText("Funeral").assertIsDisplayed().assertTextEquals("Funeral", "${(today + 9).asRelativeDate(today)}, 11:00 am", "Not confirmed yet")
        compose.onNodeWithText("Leave tomorrow at 1:30 pm").assertIsDisplayed()
        compose.onAllNodesWithText("Sandalford Estate", substring = true).assertCountEquals(0)
        compose.onNodeWithText("After that").performScrollTo()
        compose.onNodeWithText("Christmas in the atrium").assertTextContains("Harbour View Hotel")
    }

    @Test fun eachOfThemOpensItsBooking() {
        open(4L to HarpType.PEDAL)
        compose.onNodeWithText("Funeral").assertTextContains("Pedal harp, not confirmed yet").performClick()
        compose.onNodeWithText("Karrakatta Chapel").assertExists()
    }

    @Test fun saysWhenToLeaveOrWhateverElseComesFirst() {
        val today = LocalDate.of(2026, 12, 24).toEpochDay()
        val gig = Booking(1, clientId = 1, date = today + 1, startMinute = 15 * 60, endMinute = 17 * 60, travelMinutes = 45, setupMinutes = 45, venue = "Hall")
        fun says(booking: Booking, vararg others: Booking) = HarpyData(bookings = listOf(booking, *others)).firstMove(booking, today)
        assertEquals("Leave tomorrow at 1:30 pm", says(gig))
        assertEquals("Leave Sat 2 Jan 2027 at 1:30 pm", says(gig.copy(date = today + 9)))
        assertEquals("it starts just after midnight", "Leave today at 10:45 pm", says(gig.copy(startMinute = 15, endMinute = 75)))
        assertEquals("Set up tomorrow at 2:15 pm", says(gig.copy(travelMinutes = 0)))
        assertEquals("Starts tomorrow at 3:00 pm", says(gig.copy(travelMinutes = 0, setupMinutes = 0)))
        val earlier = gig.copy(id = 2, startMinute = 13 * 60, endMinute = 14 * 60)
        assertEquals("they are already there", "Starts tomorrow at 3:00 pm", says(gig, earlier))
        assertEquals("they were somewhere else", "Leave tomorrow at 1:30 pm", says(gig, earlier.copy(venue = "Chapel")))
    }
}
