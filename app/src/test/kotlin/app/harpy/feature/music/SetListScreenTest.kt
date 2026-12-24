package app.harpy.feature.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.SetListItem
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SetListScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun setList() {
        compose.openHarpy(Routes.setList(1))
        compose.onNodeWithText("3 songs, 9 min").assertIsDisplayed()
        compose.onNodeWithText("2 hr 30 min").assertIsDisplayed()
        compose.onNodeWithText("Not in your repertoire").assertIsDisplayed()
        compose.screenshot("setlist")
        compose.onNodeWithContentDescription("Share set list").performClick()
        assertTrue(shadowOf(ApplicationProvider.getApplicationContext<HarpyApp>()).nextStartedActivity != null)
    }

    @Test fun setListDark() {
        compose.openHarpy(Routes.setList(1), dark = true)
        compose.screenshot("setlist-dark")
        compose.onNodeWithText("Theme from their favourite film").performClick()
        compose.screenshot("setlist-item-dark")
    }

    @Test fun addingSongsInTheOrderTicked() {
        val app = LiveApp(compose, Routes.setList(3))
        app.untilShown("Nothing on the set list yet")
        compose.screenshot("setlist-empty")
        compose.onNodeWithText("Add songs").performClick()
        compose.onNodeWithText("She Moved Through the Fair").performScrollTo().performClick()
        compose.onNodeWithText("Canon in D").performScrollTo().performClick()
        compose.screenshot("setlist-pick")
        compose.onNodeWithText("Add 2 songs").performClick()
        val list = app.until { it.setListFor(3).size == 2 }.setListFor(3)
        assertEquals(listOf("She Moved Through the Fair", "Canon in D"), list.map { it.title })
        assertEquals(listOf(3L, 1L), list.map { it.songId })
        app.untilShown("2 songs, 9 min")
    }

    @Test fun aNewSongGoesStraightOntoTheListItWasAddedFrom() {
        val app = LiveApp(compose, Routes.setList(3), SampleData.create().copy(songs = emptyList(), setListItems = emptyList()))
        compose.onNodeWithText("Add songs").performClick()
        compose.onNodeWithText("Title").performTextInput("Danny Boy")
        compose.onNodeWithText("Add to set list").performClick()
        val first = app.until { it.setListFor(3).size == 1 }
        assertEquals(first.songs.single().id to "Danny Boy", first.setListFor(3).single().let { it.songId to it.title })
        app.untilShown("Set list")

        // With a repertoire to choose from, a new one can still be added on the way, without losing what was ticked.
        compose.onNodeWithText("Add songs").performClick()
        compose.onNodeWithText("Already on this set list").assertIsDisplayed()
        compose.onNodeWithText("New song").performClick()
        compose.onNodeWithText("Title").performTextInput("Ash Grove")
        compose.onNodeWithText("Add to set list").performClick()
        app.until { it.setListFor(3).size == 2 }
        app.untilShown("Ash Grove")
        compose.screenshot("setlist-new-song")
        assertEquals(listOf("Danny Boy", "Ash Grove"), app.load().setListFor(3).map { it.title })
    }

    @Test fun clientRequests() {
        val app = LiveApp(compose, Routes.setList(4))
        app.untilShown("Client request")
        compose.onNodeWithText("Client request").performClick()
        compose.onNodeWithText("Song").performTextInput("clair")
        compose.onNodeWithText("The client asked for it").assertIsOn()
        compose.screenshot("setlist-request")
        compose.onNodeWithText("Clair de Lune, Claude Debussy").performClick()
        compose.onNodeWithText("In your repertoire, by Claude Debussy").assertIsDisplayed()
        compose.onNodeWithText("Reflection").performClick()
        compose.onNodeWithText("Add request").performClick()
        val first = app.until { it.setListFor(4).size == 1 }.setListFor(4).single()
        assertEquals(listOf(2L, "Clair de Lune", "Reflection", true), listOf(first.songId, first.title, first.moment, first.requestedByClient))

        compose.onNodeWithText("Client request").performClick()
        compose.onNodeWithText("Add request").performClick()
        compose.onNodeWithText("Say which song").assertIsDisplayed()
        compose.onNodeWithText("Song").performTextInput("Danny Boy")
        compose.onNodeWithText("Add request").performClick()
        assertEquals(null, app.until { it.setListFor(4).size == 2 }.setListFor(4).last().songId)
    }

    @Test fun closingAFormWarnsBeforeLosingEdits() {
        compose.openHarpy(Routes.setList(1))
        compose.onNodeWithText("Canon in D").performClick()
        compose.onNodeWithText("Song").performTextInput("The ")
        compose.onNodeWithText("Not in your repertoire").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithText("Booked to play").assertIsDisplayed()
    }

    @Test fun aRequestJoinsTheRepertoire() {
        val app = LiveApp(compose, Routes.setList(1))
        app.untilShown("Theme from their favourite film")
        compose.onNodeWithText("Theme from their favourite film").performClick()
        compose.onNodeWithText("Add to repertoire").performScrollTo().performClick()
        val data = app.until { it.songs.size == 5 }
        assertEquals("Theme from their favourite film", data.song(data.setListFor(1).last().songId)!!.title)
        app.untilShown("Sheet music")
    }

    @Test fun removingFromTheSetList() {
        val app = LiveApp(compose, Routes.setList(1))
        app.untilShown("Canon in D")
        compose.onNodeWithText("Canon in D").performClick()
        compose.screenshot("setlist-item")
        compose.onNodeWithContentDescription("Remove from set list").performClick()
        compose.onNodeWithText("It stays in your repertoire.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Remove").performClick()
        assertEquals(listOf("A Thousand Years", "Theme from their favourite film"), app.until { it.setListFor(1).size == 2 }.setListFor(1).map { it.title })
        assertEquals("still in the repertoire", 4, app.load().songs.size)
    }

    @Test fun draggingChangesTheOrder() {
        val app = LiveApp(compose, Routes.setList(1))
        app.untilShown("Canon in D")
        val handle = compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true).onFirst()
        handle.performTouchInput { down(center); repeat(26) { moveBy(Offset(0f, 20f)) } }
        compose.waitForIdle()
        compose.screenshot("setlist-dragging")
        handle.performTouchInput { up() }
        assertEquals("Canon in D", app.until { it.setListFor(1).first().title != "Canon in D" }.setListFor(1).last().title)
    }

    @Test fun draggingUpAndFarAtOnce() {
        val app = LiveApp(compose, Routes.setList(1))
        app.untilShown("Canon in D")
        val handles = compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true)
        handles[2].performTouchInput { down(center); moveBy(Offset(0f, -30f)); moveBy(Offset(0f, -900f)); up() }
        assertEquals(
            listOf("Theme from their favourite film", "Canon in D", "A Thousand Years"),
            app.until { it.setListFor(1).first().title != "Canon in D" }.setListFor(1).map { it.title },
        )
    }

    @Test fun aSecondDragIsSavedToo() {
        val app = LiveApp(compose, Routes.setList(1))
        app.untilShown("Canon in D")
        val handles = compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true)
        handles[2].performTouchInput { down(center); moveBy(Offset(0f, -30f)); moveBy(Offset(0f, -900f)); up() }
        app.until { it.setListFor(1).first().title == "Theme from their favourite film" }
        app.settle()
        handles[2].performTouchInput { down(center); moveBy(Offset(0f, -30f)); moveBy(Offset(0f, -900f)); up() }
        assertEquals(
            listOf("A Thousand Years", "Theme from their favourite film", "Canon in D"),
            app.until { it.setListFor(1).first().title != "Theme from their favourite film" }.setListFor(1).map { it.title },
        )
    }

    @Test fun screenReadersCanMoveSongs() {
        val app = LiveApp(compose, Routes.setList(1))
        app.untilShown("A Thousand Years")
        val row = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and hasText("A Thousand Years"))
        val up = row.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Move up" }
        compose.runOnUiThread { up.action() }
        assertEquals(
            listOf("A Thousand Years", "Canon in D", "Theme from their favourite film"),
            app.until { it.setListFor(1).first().title == "A Thousand Years" }.setListFor(1).map { it.title },
        )
    }

    @Test fun copyingAnotherSetList() {
        val app = LiveApp(compose, Routes.setList(3))
        app.untilShown("Copy another set list")
        compose.onNodeWithText("Copy another set list").performClick()
        // Dialogs are windows of their own, so this one needs its own picture.
        compose.onNode(isDialog()).captureRoboImage("build/screenshots/setlist-copy.png")
        compose.onNode(hasText("Wedding, Priya Nair") and hasAnyAncestor(isDialog())).performClick()
        val copied = app.until { it.setListFor(3).size == 3 }
        assertEquals(copied.setListFor(1).map { it.title to it.moment }, copied.setListFor(3).map { it.title to it.moment })
        assertTrue(copied.setListFor(3).none { it.requestedByClient })
    }

    @Test fun aLongListScrollsWhileDragging() {
        val sample = SampleData.create()
        val many = (1..20).map { SetListItem(100L + it, 3, null, "Tune $it", position = it) }
        val app = LiveApp(compose, Routes.setList(3), sample.copy(setListItems = many))
        app.untilShown("Tune 1")
        val handle = compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true).onFirst()
        // Held still near the bottom of the screen, the way a finger would.
        val room = compose.onRoot().fetchSemanticsNode().size.height * 0.85f - handle.fetchSemanticsNode().positionInRoot.y
        handle.performTouchInput { down(center); repeat(20) { moveBy(Offset(0f, room / 20)) } }
        compose.waitForIdle()
        compose.screenshot("setlist-dragging-long")
        handle.performTouchInput { up() }
        val order = app.until { it.setListFor(3).first().title != "Tune 1" }.setListFor(3).map { it.title }
        assertEquals("the others keep their order", (2..20).map { "Tune $it" }, order - "Tune 1")
        assertEquals("scrolled all the way down", "Tune 1", order.last())
    }
}
