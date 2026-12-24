package app.harpy.feature.harps

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.harpy.SampleData
import app.harpy.data.CareEntry
import app.harpy.data.CareKind
import app.harpy.data.HarpType
import app.harpy.data.HarpyData
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class HarpScreensTest {
    @get:Rule val compose = createComposeRule()
    private val sample = SampleData.create()
    private val today = LocalDate.now().toEpochDay()

    private fun show(text: String) = compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))

    @Test fun list() {
        compose.openHarpy(Routes.HARPS)
        compose.onNodeWithText("Celtic harp").assertIsDisplayed()
        compose.screenshot("harps")
    }

    @Test fun listEmpty() {
        compose.openHarpy(Routes.HARPS, HarpyData())
        compose.onNodeWithText("Add harp").assertIsDisplayed()
        compose.screenshot("harps-empty")
    }

    @Test fun oneHarp() {
        compose.openHarpy(Routes.harp(1))
        compose.screenshot("harp")
        show("Buzz on 5th octave A")
        compose.screenshot("harp-log")
    }

    @Test fun oneHarpDark() {
        compose.openHarpy(Routes.harp(1), dark = true)
        compose.onNodeWithContentDescription("Harp with 47 strings", substring = true).performTouchInput { click(Offset(width * 0.55f, centerY)) }
        compose.screenshot("harp-chosen-dark")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun largeText() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.harp(1))
        compose.onNodeWithContentDescription("Harp with 47 strings", substring = true).performTouchInput { click(Offset(width * 0.55f, centerY)) }
        compose.screenshot("harp-large-text")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun largeTextForm() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.editCare(harpId = 1))
        compose.onNodeWithContentDescription("3rd octave C").performScrollTo().performClick()
        compose.screenshot("harp-form-large-text")
    }

    @Test fun slidingAlongTheStringsChoosesThem() {
        compose.openHarpy(Routes.harp(1))
        val drawing = compose.onNodeWithContentDescription("Harp with 47 strings", substring = true)
        drawing.performTouchInput { down(Offset(width * 0.5f, centerY)); repeat(10) { moveBy(Offset(-width * 0.05f, 0f)) } }
        compose.onNodeWithText("7th octave C").assertIsDisplayed()
        drawing.performTouchInput { repeat(20) { moveBy(Offset(width * 0.05f, 0f)) }; up() }
        compose.onNodeWithText("Top octave G").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next lower string").performClick()
        compose.onNodeWithText("Top octave F").assertIsDisplayed()
        compose.onNodeWithText("Replaced 23 months ago", substring = true).assertExists()
    }

    @Test fun setUpANewHarp() {
        val app = LiveApp(compose, Routes.harp(2), sample.copy(harpProfiles = sample.harpProfiles.take(1), careJobs = sample.careJobs.take(2)))
        app.untilShown("Set up care log")
        compose.onNodeWithText("Set up care log").performClick()
        compose.onNodeWithText("New bass wires").performScrollTo()
        compose.screenshot("harp-setup")
        compose.onNodeWithText("Lever harp").performScrollTo().performClick()
        compose.onNodeWithText("That's 38 strings.", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Start care log").performClick()
        val data = app.until { it.harpProfile(2) != null }
        assertEquals(HarpType.LEVER, data.harpProfile(2)!!.type)
        assertEquals(listOf("Lever regulation"), data.careJobs.filter { it.equipmentId == 2L }.map { it.title })
        app.untilShown("Lever regulation")
    }

    @Test fun changingTheTypeKeepsTheLogAndShoppingList() {
        val app = LiveApp(compose, Routes.harpSetup(1))
        app.untilShown("Lever harp")
        compose.onNodeWithText("Remind me about").assertDoesNotExist()
        compose.onNodeWithText("Lever harp").performClick()
        compose.onNodeWithText("Save").performClick()
        val data = app.until { it.harpProfile(1)!!.type == HarpType.LEVER }
        assertEquals("3C,4F", data.harpProfile(1)!!.toBuy)
        assertEquals(sample.careJobs, data.careJobs)
        assertEquals(6, data.careLog(1).size)
    }

    @Test fun logABrokenString() {
        val app = LiveApp(compose, Routes.editCare(harpId = 1))
        app.untilShown("Strings replaced")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Choose at least one string").assertIsDisplayed()
        compose.onNodeWithContentDescription("2nd octave E").performClick()
        compose.onNodeWithContentDescription("3rd octave C").performClick()
        compose.onNodeWithText("2E, 3C").assertIsDisplayed()
        compose.screenshot("harp-log-strings")
        compose.onNodeWithText("Add these to strings to buy").performScrollTo().performClick()
        compose.screenshot("harp-log-strings-lower")
        compose.onNodeWithText("Save").performClick()
        val data = app.until { it.careEntries.size == 7 }
        val entry = data.careLog(1).first()
        assertEquals(CareEntry(7, 1, null, today, CareKind.STRINGS, strings = "2E,3C"), entry)
        assertEquals("2E,3C,4F", app.until { it.harpProfile(1)!!.toBuy != "3C,4F" }.harpProfile(1)!!.toBuy)
    }

    @Test fun loggingAJobStartsItsClockAgain() {
        val booked = sample.careJobs.map { if (it.id == 1L) it.copy(bookedFor = today - 1) else it }
        val app = LiveApp(compose, Routes.editCare(harpId = 1, jobId = 1), sample.copy(careJobs = booked))
        app.untilShown("Regulation")
        compose.onNodeWithText("Rosa Keller").performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        val data = app.until { it.careEntries.size == 7 }
        val status = data.status(app.until { it.careJobs.first().bookedFor == null }.careJobs.first(), today)
        assertEquals(CareState.FINE, status.state)
        assertEquals(today, status.lastDone)
        assertEquals("Rosa Keller", data.careLog(1).first().doneBy)
    }

    @Test fun choosingAJobFillsInItsStrings() {
        compose.openHarpy(Routes.editCare(harpId = 1))
        compose.onAllNodesWithText("New bass wires").onFirst().performClick()
        compose.onNodeWithText("5G to 7C").assertIsDisplayed()
        compose.onNodeWithText("Strings replaced").performClick()
        compose.onNodeWithText("Tap each string you replaced").assertIsDisplayed()
        compose.onNodeWithText("Repair").performClick()
        compose.onNodeWithText("What was repaired").assertIsDisplayed()
    }

    @Test fun bookAVisit() {
        val app = LiveApp(compose, Routes.editCareJob(1, 1))
        app.untilShown("It's booked in")
        compose.onNodeWithText("It's booked in").performClick()
        compose.screenshot("harp-job")
        compose.onNodeWithText("Save").performClick()
        assertEquals(today, app.until { it.careJobs.first().bookedFor != null }.careJobs.first().bookedFor)
    }

    @Test fun deletingAReminderKeepsTheLog() {
        val app = LiveApp(compose, Routes.editCareJob(1, 1))
        app.untilShown("Edit reminder")
        compose.onNodeWithContentDescription("Delete reminder").performClick()
        compose.onNodeWithText("Delete").performClick()
        val data = app.until { it.careJobs.size == 2 }
        assertEquals(6, data.careLog(1).size)
        assertNull(data.careEntries.single { it.title == "Regulation" }.jobId)
    }

    @Test fun addAReminder() {
        val app = LiveApp(compose, Routes.editCareJob(harpId = 2))
        app.untilShown("New reminder")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Give the reminder a name").assertIsDisplayed()
        compose.onNodeWithText("What needs doing").performTextInput("Oil the soundboard")
        compose.onNodeWithText("Save").performClick()
        assertTrue(app.until { it.careJobs.size == 4 }.careJobs.any { it.title == "Oil the soundboard" && it.equipmentId == 2L })
    }

    @Test fun boughtStringsComeOffTheList() {
        val app = LiveApp(compose, Routes.harp(1))
        app.untilShown("I've bought them")
        compose.onNodeWithText("I've bought them").performScrollTo().performClick()
        assertEquals("", app.until { it.harpProfile(1)!!.toBuy.isEmpty() }.harpProfile(1)!!.toBuy)
    }
}
