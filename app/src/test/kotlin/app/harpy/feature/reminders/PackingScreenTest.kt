package app.harpy.feature.reminders

import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.HarpyViewModel
import app.harpy.SampleData
import app.harpy.insert
import app.harpy.ui.HarpyRoot
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class PackingScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app: HarpyApp = ApplicationProvider.getApplicationContext()

    /** Shows the real database, so changes made on the screen come back to it. */
    private fun openLive(route: String) {
        runBlocking { app.db.insert(SampleData.create()) }
        val viewModel = HarpyViewModel(app)
        compose.setContent {
            val data by viewModel.data.collectAsStateWithLifecycle()
            HarpyTheme { data?.let { HarpyRoot(it, viewModel, route) } }
        }
        waitFor("Packing list")
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun waitUntilGone(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    @Test fun tickAndUntick() {
        openLive(Routes.packing(1))
        waitFor("2 of 4 packed")
        compose.onNodeWithText("Tuning key").assertIsOn()
        compose.onNodeWithText("Stool").assertIsOff().performClick()
        waitFor("3 of 4 packed")
        compose.onNodeWithText("Spare strings").performClick()
        waitFor("All packed")
        compose.screenshot("packing-done")
        compose.onNodeWithText("Untick everything").performScrollTo().performClick()
        waitFor("Nothing packed yet")
        compose.onNodeWithText("Tuning key").assertIsOff()
    }

    @Test fun addAndRemove() {
        openLive(Routes.packing(1))
        compose.onNode(hasText("Add an item")).performScrollTo().performTextInput("  Umbrella ")
        compose.onNode(hasText("Add an item")).performImeAction()
        waitFor("Umbrella")
        compose.onNodeWithText("Edit list").performClick()
        compose.onNodeWithContentDescription("Remove Stool").performClick()
        waitUntilGone("Stool")
        compose.onNodeWithText("Add 7 missing from my usual list").assertExists()
        compose.screenshot("packing-edit")
        compose.onNodeWithText("Add 7 missing from my usual list").performScrollTo().performClick()
        waitFor("Extension lead")
        val labels = runBlocking { app.db.load().packingFor(1).map { it.label } }
        assertEquals(listOf("Harp and cover", "Tuning key", "Spare strings", "Umbrella", "Electronic tuner"), labels.take(5))
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test fun emptyListOffersTheUsualOne() {
        compose.openHarpy(Routes.packing(3))
        compose.onNodeWithText("Use my usual list").assertIsDisplayed()
        compose.screenshot("packing-empty")
    }

    @Test fun light() {
        compose.openHarpy(Routes.packing(1))
        compose.screenshot("packing")
    }

    @Test fun dark() {
        compose.openHarpy(Routes.packing(1), dark = true)
        compose.screenshot("packing-dark")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun largeText() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.packing(1))
        compose.screenshot("packing-large-text")
        compose.onNodeWithText("Edit list").performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Make this my usual list"))
        compose.screenshot("packing-edit-large-text")
    }

    @Test fun deletedBookingStillHasAWayBack() {
        compose.openHarpy(Routes.packing(999))
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Needs attention").assertExists()
    }

    @Test fun homeListsWhatNeedsAttention() {
        compose.openHarpy()
        compose.onNodeWithText("Harbour View Events owes $480.00").performScrollTo().assertIsDisplayed()
        compose.screenshot("home-attention")
        compose.onNodeWithText("Pack for Wedding, Priya Nair").performScrollTo().performClick()
        compose.onNodeWithText("Packing list").assertIsDisplayed()
    }

    @Test fun makeThisTheUsualList() {
        openLive(Routes.packing(1))
        compose.onNodeWithText("Edit list").performClick()
        compose.onNodeWithText("Make this my usual list").performScrollTo().performClick()
        compose.onNodeWithText("Make usual").performClick()
        waitUntilGone("Make this my usual list")
        assertEquals("Harp and cover\nTuning key\nSpare strings\nStool", runBlocking { app.db.settings().get()!!.packingTemplate })
    }

    @Test fun dragToReorder() {
        openLive(Routes.packing(1))
        compose.onNodeWithText("Edit list").performClick()
        val handle = compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true).onFirst()
        handle.performTouchInput { down(center); repeat(20) { moveBy(Offset(0f, 20f)) } }
        compose.waitForIdle()
        compose.screenshot("packing-dragging")
        handle.performTouchInput { up() }
        compose.waitUntil(10_000) { compose.waitForIdle(); runBlocking { app.db.load().packingFor(1).first().label } != "Harp and cover" }
        assertEquals(setOf("Harp and cover", "Tuning key", "Spare strings", "Stool"), runBlocking { app.db.load().packingFor(1).map { it.label } }.toSet())
    }

    @Test fun aSecondDragIsSavedToo() {
        openLive(Routes.packing(1))
        compose.onNodeWithText("Edit list").performClick()
        fun order() = runBlocking { app.db.load().packingFor(1).map { it.label } }
        fun lastToTop() {
            val before = order()
            compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true)[3]
                .performTouchInput { down(center); moveBy(Offset(0f, -30f)); moveBy(Offset(0f, -1500f)); up() }
            compose.waitUntil(10_000) { compose.waitForIdle(); order() != before }
        }
        lastToTop()
        assertEquals(listOf("Stool", "Harp and cover", "Tuning key", "Spare strings"), order())
        // The list on screen has to catch up with the records before it is dragged again.
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            compose.onNodeWithText("Stool").fetchSemanticsNode().positionInRoot.y < compose.onNodeWithText("Harp and cover").fetchSemanticsNode().positionInRoot.y
        }
        lastToTop()
        assertEquals(listOf("Spare strings", "Stool", "Harp and cover", "Tuning key"), order())
    }
}
