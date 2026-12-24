package app.harpy.feature.music

import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Sheet
import app.harpy.platform.SheetFiles
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowPdfRenderer::class, ShadowPdfRenderer.Page::class])
class PlayScreensTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<HarpyApp>()
    private lateinit var app: LiveApp

    /** The sample business, with a three-page PDF for Canon in D and two pages for A Thousand Years. */
    private fun open(route: String) {
        val sheets = runBlocking { listOf(1L to 3, 4L to 2).map { (song, pages) -> Sheet(songId = song, file = import(fakePdf(context.cacheDir, "pages=$pages")), pages = pages) } }
        app = LiveApp(compose, route, SampleData.create().copy(sheets = sheets))
        compose.waitForIdle()
    }

    private suspend fun import(source: Uri) = (SheetFiles.import(context, source) as SheetFiles.Added).file

    private fun shows(text: String) = compose.onNodeWithText(text).assertIsDisplayed()
    private fun key(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }
    private fun next() = compose.onNodeWithContentDescription("Next page").performClick()
    private fun controls() = compose.onNodeWithContentDescription("Show or hide the controls").performTouchInput { down(center); up() }

    @Test fun playingThroughASetList() {
        open(Routes.playSetList(1))
        app.untilShown("Song 1 of 3 · Page 1 of 3")
        app.settle()
        compose.screenshot("stand-controls")
        next()
        compose.onNodeWithText("Song 1 of 3 · Page 2 of 3").assertDoesNotExist()
        app.settle()
        compose.screenshot("stand")
        next()
        app.settle()
        shows("Next: A Thousand Years")
        shows("Lever change F sharp in bridge")
        compose.screenshot("stand-coming-up")
        next()
        controls()
        shows("Song 2 of 3 · Page 1 of 2")
        compose.onNodeWithText("Next").performClick()
        shows("Song 2 of 3 · Page 2 of 2")
        compose.onNodeWithText("Next").performClick()
        shows("Song 3 of 3")
        compose.screenshot("stand-title-card")
        compose.onNodeWithText("Back").performClick()
        shows("Song 2 of 3 · Page 2 of 2")
        compose.onNodeWithContentDescription("Go to a song").performClick()
        compose.onNodeWithText("1. Canon in D").performClick()
        shows("Song 1 of 3 · Page 1 of 3")
    }

    @Test fun pedalsAndSwipesTurnPages() {
        open(Routes.playSong(1))
        app.untilShown("Page 1 of 3")
        for ((forward, back) in listOf(Key.PageDown to Key.PageUp, Key.DirectionDown to Key.DirectionUp, Key.DirectionRight to Key.DirectionLeft, Key.Enter to Key.Spacebar)) {
            key(forward); controls(); shows("Page 2 of 3")
            key(forward); controls(); shows("Page 3 of 3")
            key(back); key(back); controls(); shows("Page 1 of 3")
        }
        compose.onRoot().performTouchInput { swipeLeft() }
        controls()
        shows("Page 2 of 3")
        compose.onRoot().performTouchInput { swipeRight() }
        controls()
        shows("Page 1 of 3")
        compose.onNodeWithContentDescription("Previous page").performClick()
        shows("Page 1 of 3")
    }

    @Test fun theLastTurnShowsWhereWeAre() {
        open(Routes.playSong(4))
        app.untilShown("Page 1 of 2")
        next()
        compose.onNodeWithText("Page 2 of 2").assertDoesNotExist()
        next()
        shows("Page 2 of 2")
    }

    @Test fun controlsLeaveByThemselvesUnlessInUse() {
        open(Routes.playSong(1))
        app.untilShown("Page 1 of 3")
        compose.mainClock.advanceTimeBy(7_000)
        compose.onNodeWithText("Page 1 of 3").assertDoesNotExist()
        controls()
        compose.mainClock.advanceTimeBy(20_000)
        shows("Page 1 of 3")
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun onItsSideAPageIsReadInParts() {
        open(Routes.playSong(1))
        app.untilShown("Page 1 of 3")
        app.settle()
        next()
        app.settle()
        compose.screenshot("stand-landscape")
        controls()
        shows("Page 1 of 3")
        next(); next(); next()
        controls()
        shows("Page 2 of 3")
        compose.onNodeWithText("Back").performClick()
        shows("Page 1 of 3")
        compose.screenshot("stand-landscape-controls")
    }

    @Test fun halfPageTurnsAndDarkPaper() {
        open(Routes.playSong(1))
        app.untilShown("Page 1 of 3")
        compose.onNodeWithContentDescription("Display options").performClick()
        compose.onNodeWithText("Dark paper").performClick()
        compose.onNodeWithText("Half-page turns").performClick()
        compose.onNodeWithContentDescription("Display options").assertExists()
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
        next()
        app.settle()
        compose.screenshot("stand-half-dark")
        controls()
        shows("Page 1 of 3")
        next()
        controls()
        shows("Page 2 of 3")
    }

    @Test fun pencilMarksAreKept() {
        open(Routes.playSong(1))
        app.untilShown("Page 1 of 3")
        app.settle()
        compose.onNodeWithContentDescription("Write on the music").performClick()
        compose.onNodeWithContentDescription("Red pencil").performClick()
        compose.onNodeWithContentDescription("Sheet music").performTouchInput {
            down(Offset(300f, 700f)); repeat(12) { moveBy(Offset(30f, if (it % 2 == 0) 40f else -40f)) }; up()
        }
        compose.onNodeWithContentDescription("Blue pencil").performClick()
        compose.onNodeWithContentDescription("Sheet music").performTouchInput { down(Offset(300f, 1100f)); repeat(12) { moveBy(Offset(40f, 0f)) }; up() }
        val file = runBlocking { app.load().sheets.first { it.songId == 1L }.file }
        fun saved() = runBlocking { readMarks(SheetFiles.loadMarks(context, file, 0)) }
        app.until { saved().size == 2 }
        compose.screenshot("stand-pencil")
        assertEquals(listOf(Pen.RED, Pen.BLUE), saved().map { it.pen })
        assertTrue("on the page", saved().flatMap { it.points }.all { it in 0f..1f })

        compose.onNodeWithContentDescription("Rubber").performClick()
        compose.onNodeWithContentDescription("Sheet music").performTouchInput { down(Offset(500f, 1100f)); moveBy(Offset(4f, 4f)); up() }
        app.until { saved().map { it.pen } == listOf(Pen.RED) }
        compose.onNodeWithContentDescription("Undo").performClick()
        app.until { saved().isEmpty() }
        compose.onNodeWithContentDescription("Done").performClick()
        key(Key.PageDown)
        controls()
        shows("Page 2 of 3")
    }

    private fun drawAt(position: Offset) =
        compose.onNodeWithContentDescription("Sheet music").performTouchInput { down(position); moveBy(Offset(30f, 0f)); up() }

    /** How far down the first page each mark was made, from 0 to 1. */
    private fun marksDownThePage(): List<Float> = runBlocking {
        readMarks(SheetFiles.loadMarks(context, app.load().sheets.first { it.songId == 1L }.file, 0)).map { it.points[1] }
    }

    @Test fun theFirstLineCanBeWrittenOn() {
        open(Routes.playSong(1))
        app.untilShown("Page 1 of 3")
        app.settle()
        compose.onNodeWithContentDescription("Write on the music").performClick()
        drawAt(Offset(300f, 40f))
        app.until { marksDownThePage().size == 1 }
        assertTrue("${marksDownThePage()}", marksDownThePage().single() < 0.12f)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun writingOnItsSideStaysAtTheSameLine() {
        open(Routes.playSong(1))
        app.untilShown("Page 1 of 3")
        app.settle()
        next(); next()
        app.settle()
        controls()
        compose.onNodeWithContentDescription("Write on the music").performClick()
        app.settle()
        compose.screenshot("stand-landscape-pencil")
        drawAt(Offset(600f, 60f))
        app.until { marksDownThePage().size == 1 }
        // The third part of the page starts at 1.6 screens down.
        val top = marksDownThePage().single()
        assertTrue("$top", top in 0.45f..0.65f)
        repeat(6) { compose.onNodeWithText("Next").performClick(); if (it == 0) app.settle() }
        compose.onNodeWithText("Back").performClick()
    }

    @Test fun aMissingFileSaysSo() {
        app = LiveApp(compose, Routes.playSong(1), SampleData.create().copy(sheets = listOf(Sheet(songId = 1, file = "gone.pdf"))))
        app.untilShown("This page can't be opened. Try adding the file again.")
    }

    @Test fun songPageListsItsSheetMusic() {
        open(Routes.song(1))
        app.untilShown("Pages 1 to 3")
        app.settle()
        compose.screenshot("song")
        compose.onNodeWithContentDescription("Move or remove").performScrollTo().performClick()
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("Remove").performClick()
        app.until { data -> data.sheetsFor(1).isEmpty() }
        app.untilShown("Add a PDF or photos of the pages, then play from this phone or tablet. No internet needed.")
        assertEquals("the file waits a week, in case it's wanted back", 2, SheetFiles.dir(context).list()!!.size)
        assertEquals(0, compose.onAllNodesWithContentDescription("Move or remove").fetchSemanticsNodes().size)
    }

    @Test fun openingTheStandFromASetList() {
        open(Routes.setList(1))
        app.untilShown("Sheet music for 2 of 3, one after another.")
        compose.screenshot("setlist-with-stand")
        compose.onNodeWithText("Open the music stand").performClick()
        app.untilShown("Song 1 of 3 · Page 1 of 3")
        compose.onNode(hasContentDescription("Close the music stand")).performClick()
        app.untilShown("Booked to play")
    }
}
