package app.harpy.feature.music

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Sheet
import app.harpy.platform.SheetFiles
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The music screens on a small phone with Android's largest text, on a tablet, and in the dark. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowPdfRenderer::class, ShadowPdfRenderer.Page::class])
class MusicLooksTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<HarpyApp>()
    private lateinit var app: LiveApp

    private fun open(route: String, dark: Boolean = false) {
        val sheet = runBlocking { SheetFiles.import(context, fakePdf(context.cacheDir, "pages=3")) as SheetFiles.Added }
        app = LiveApp(compose, route, SampleData.create().copy(sheets = listOf(Sheet(songId = 1, file = sheet.file, pages = 3))), dark)
        compose.waitForIdle()
    }

    private fun tapPencil() = compose.onNodeWithContentDescription("Write on the music").performClick()

    @Test @Config(qualifiers = SMALL) fun smallPhone() {
        RuntimeEnvironment.setFontScale(2f)
        open(Routes.song(1))
        app.untilShown("Pages 1 to 3")
        app.settle()
        compose.screenshot("large-song")
        compose.onNodeWithText("Take photo").performScrollTo().assertIsDisplayed()
        compose.screenshot("large-song-2")
    }

    @Test @Config(qualifiers = SMALL) fun smallPhoneSetList() {
        RuntimeEnvironment.setFontScale(2f)
        open(Routes.setList(1))
        app.untilShown("Booked to play")
        compose.screenshot("large-setlist")
        compose.onNodeWithText("Add songs").assertIsDisplayed().performClick()
        compose.screenshot("large-picker")
    }

    @Test @Config(qualifiers = SMALL) fun smallPhoneRepertoire() {
        RuntimeEnvironment.setFontScale(2f)
        open(Routes.MUSIC)
        app.untilShown("4 songs")
        compose.screenshot("large-music")
    }

    @Test @Config(qualifiers = SMALL) fun smallPhoneStand() {
        RuntimeEnvironment.setFontScale(2f)
        open(Routes.playSetList(1))
        app.untilShown("Song 1 of 3 · Page 1 of 3")
        app.settle()
        compose.screenshot("large-stand")
        tapPencil()
        compose.screenshot("large-pencil")
        compose.onNodeWithContentDescription("Done").assertIsDisplayed()
        repeat(3) { compose.onNodeWithText("Next").performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        compose.screenshot("large-title-card")
    }

    @Test @Config(qualifiers = TABLET) fun tablet() {
        open(Routes.MUSIC)
        app.untilShown("Canon in D")
        compose.screenshot("tablet-music")
    }

    @Test @Config(qualifiers = TABLET) fun tabletSetList() {
        open(Routes.setList(1))
        app.untilShown("Canon in D")
        compose.screenshot("tablet-setlist")
    }

    @Test @Config(qualifiers = TABLET) fun tabletStand() {
        open(Routes.playSetList(1))
        app.untilShown("Song 1 of 3 · Page 1 of 3")
        app.settle()
        compose.screenshot("tablet-stand-controls")
        repeat(2) { compose.onNodeWithContentDescription("Next page").performClick() }
        app.settle()
        compose.screenshot("tablet-stand-last-page")
    }

    @Test fun darkTheme() {
        open(Routes.song(1), dark = true)
        app.untilShown("Pages 1 to 3")
        app.settle()
        compose.screenshot("song-dark")
    }

    @Test fun darkSetList() {
        open(Routes.setList(1), dark = true)
        app.untilShown("Canon in D")
        compose.screenshot("setlist-with-stand-dark")
        compose.onNodeWithText("Add songs").performClick()
        compose.screenshot("picker-dark")
    }

    @Test fun darkTitleCard() {
        open(Routes.playSetList(1, 3), dark = true)
        app.untilShown("Theme from their favourite film")
        compose.screenshot("stand-title-card-dark")
    }

    private companion object {
        const val SMALL = "w320dp-h640dp-xhdpi"
        const val TABLET = "w800dp-h1280dp-xhdpi"
    }
}
