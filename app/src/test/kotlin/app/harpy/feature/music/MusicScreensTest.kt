package app.harpy.feature.music

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.harpy.data.HarpyData
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MusicScreensTest {
    @get:Rule val compose = createComposeRule()

    @Test fun repertoireNarrowsByOccasionMoodAndWords() {
        compose.openHarpy(Routes.MUSIC)
        compose.onNodeWithText("4 songs").assertIsDisplayed()
        compose.screenshot("music")
        compose.onNodeWithText("Processional").performClick()
        compose.onNodeWithText("Romantic").performClick()
        compose.onNodeWithText("1 song").assertIsDisplayed()
        compose.onNodeWithText("A Thousand Years").assertIsDisplayed()
        compose.onNodeWithText("Canon in D").assertDoesNotExist()
        compose.screenshot("music-filtered")
        compose.onNodeWithText("Clear filters").performClick()
        compose.onNodeWithText("Search songs, composers, moods").performTextInput("debussy")
        compose.onNodeWithText("Clair de Lune").assertIsDisplayed()
        compose.onNodeWithText("1 song").assertIsDisplayed()
        compose.onNodeWithText("debussy").performTextReplacement("zither")
        compose.onNodeWithText("No songs match").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("4 songs").assertIsDisplayed()
    }

    @Test fun aSongThatIsntThereCanBeAddedFromTheSearch() {
        compose.openHarpy(Routes.MUSIC)
        val search = "Search songs, composers, moods"
        compose.onNodeWithText(search).performTextInput("clair de lune ")
        compose.onAllNodesWithText("Add “", substring = true).assertCountEquals(0)
        compose.onNodeWithText("clair de lune ").performTextReplacement("clair")
        compose.onNodeWithText("Clair de Lune").assertIsDisplayed()
        compose.onNodeWithText("Add “Clair”").assertIsDisplayed()
        compose.onNodeWithText("clair").performTextReplacement("river & sea? 50%")
        compose.screenshot("music-add-searched")
        compose.onNodeWithText("Add “River & Sea? 50%”").performClick()
        compose.onNodeWithText("Add song").assertIsDisplayed()
        compose.onNodeWithText("River & Sea? 50%").assertIsDisplayed()
    }

    @Test fun dark() {
        compose.openHarpy(Routes.MUSIC, dark = true)
        compose.onNodeWithText("Romantic").performClick()
        compose.screenshot("music-dark")
        compose.onNodeWithText("Set lists").performClick()
        compose.screenshot("music-setlists-dark")
    }

    @Test fun setListsOfEveryBooking() {
        compose.openHarpy(Routes.MUSIC)
        compose.onNodeWithText("Set lists").performClick()
        compose.onNodeWithText("3 songs, 9 min, 1 not in your repertoire").assertIsDisplayed()
        compose.onNodeWithText("Isla's lesson").assertDoesNotExist()
        compose.screenshot("music-setlists")
        compose.onNodeWithText("Wedding, Priya Nair").performClick()
        compose.onNodeWithText("Booked to play").assertIsDisplayed()
    }

    @Test fun nothingYet() {
        compose.openHarpy(Routes.MUSIC, HarpyData())
        compose.onNodeWithText("No songs yet").assertIsDisplayed()
        compose.screenshot("music-empty")
        compose.onNodeWithText("Set lists").performClick()
        compose.onNodeWithText("No set lists yet").assertIsDisplayed()
    }

    @Test fun addingASong() {
        val app = LiveApp(compose, Routes.editSong())
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Give the song a title").assertIsDisplayed()
        compose.onNodeWithText("Title").performTextInput("clair de lune")
        compose.onNodeWithText("You already have this title, by Claude Debussy").assertIsDisplayed()
        compose.onNodeWithText("clair de lune").performTextReplacement("Greensleeves ")
        compose.onNodeWithText("0").performTextReplacement("4")
        compose.onNodeWithText("Christmas").performScrollTo().performClick()
        compose.onNodeWithText("Add your own tag").performScrollTo().performTextInput("harbour cruise")
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("harbour cruise").performScrollTo().assertIsSelected()
        compose.screenshot("song-new")
        compose.onNodeWithText("Add your own tag").performScrollTo().performTextInput("folk")
        compose.onNodeWithText("Save").performClick()
        val song = app.until { data -> data.songs.any { it.title == "Greensleeves" } }.songs.single { it.title == "Greensleeves" }
        assertEquals("a tag typed but not added is kept", "Christmas, harbour cruise, Folk" to 4, song.tags to song.minutes)
    }

    @Test fun editingAndDeletingASong() {
        val app = LiveApp(compose, Routes.editSong(1))
        compose.screenshot("song-edit")
        compose.onNodeWithText("Classical").performScrollTo().assertIsSelected().performClick()
        compose.onNodeWithText("Canon in D").performScrollTo().performTextReplacement("Canon")
        compose.onNodeWithText("Save").performClick()
        val saved = app.until { it.song(1)?.title == "Canon" }
        assertEquals("Ceremony, Processional", saved.song(1)!!.tags)
        assertEquals("Canon", saved.setListFor(1).first().title)
    }

    @Test fun deletingSaysWhatStays() {
        val app = LiveApp(compose, Routes.editSong(1))
        compose.onNodeWithContentDescription("Delete song").performClick()
        compose.onNodeWithText("The set list it is on will keep its title.", substring = true).assertIsDisplayed()
        compose.screenshot("song-delete")
        compose.onNodeWithText("Delete").performClick()
        assertEquals("Canon in D", app.until { it.song(1) == null }.setListFor(1).first().title)
    }

    @Test fun songFormDark() {
        compose.openHarpy(Routes.editSong(4), dark = true)
        compose.onAllNodesWithText("A Thousand Years").assertCountEquals(1)
        compose.screenshot("song-edit-dark")
    }
}
