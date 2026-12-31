package app.harpy.feature.homehours

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.data.HomeHours
import app.harpy.data.HomeWork
import app.harpy.feature.music.LiveApp
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h2000dp-xhdpi")
class HoursTimerTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val perth = ZoneId.of("Australia/Perth")
    private val evening = LocalDateTime.of(2026, 12, 23, 23, 10).atZone(perth).toInstant().toEpochMilli()
    private fun minutes(n: Long) = n * Timing.MINUTE

    @Before fun noTimer() = HoursTimer.clear(context)

    @Test fun workPastMidnightBelongsToTheDayItStarted() {
        val day = LocalDate.of(2026, 12, 23).toEpochDay()
        val timing = Timing(HomeWork.PRACTICE, evening)
        assertEquals(HomeHours(date = day, minutes = 95, work = HomeWork.PRACTICE), timing.toHours(evening + minutes(95) + 30_000, perth))
        assertEquals("Since 11:10 pm", timing.startedText(day, perth))
        assertEquals("Since 11:10 pm, Wed 23 Dec", timing.startedText(day + 1, perth))
    }

    @Test fun theTimeCountedMakesSense() {
        val timing = Timing(HomeWork.ADMIN, evening)
        assertEquals("Stopped at once", 1, timing.minutes(evening + 5_000))
        assertEquals("The phone's clock was put back", 1, timing.minutes(evening - minutes(60)))
        assertEquals("Left on for days", 24 * 60, timing.minutes(evening + minutes(5_000)))
        assertFalse(timing.isForgotten(evening + minutes(300)))
        assertTrue(timing.isForgotten(evening + minutes(600)))
    }

    @Test fun theStopwatchCountsInSeconds() {
        val timing = Timing(HomeWork.PRACTICE, evening)
        fun shown(seconds: Long) = timing.elapsed(evening + seconds * 1_000 + 400).asStopwatch()
        assertEquals("00:00:00", shown(0))
        assertEquals("00:00:59", shown(59))
        assertEquals("01:25:07", shown(85 * 60 + 7))
        assertEquals("Left on for days", "24:00:00", shown(300_000))
        assertEquals("The phone's clock was put back", "00:00:00", shown(-3_600))
    }

    @Test fun theStopwatchKeepsMoving() {
        var now = evening + 58_000
        compose.setContent { HarpyTheme { RunningStopwatch(Timing(HomeWork.PRACTICE, evening)) { now } } }
        compose.onNodeWithContentDescription("Just started").assertIsDisplayed()
        now += 2_000
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithContentDescription("1 min").assertIsDisplayed()
    }

    /** The pictures to look at: before starting, running, and with the largest text on a small phone. */
    private fun look(name: String, dark: Boolean = false, running: Boolean = true, second: Int = 7) {
        if (running) HoursTimer.start(context, HomeWork.PRACTICE, System.currentTimeMillis() - (85 * 60 + second) * 1_000)
        compose.openHarpy(Routes.HOME_HOURS, dark = dark)
        compose.onNodeWithContentDescription(if (running) "1 hr 25 min" else "Stopwatch, not started").assertIsDisplayed()
        compose.screenshot("stopwatch-$name")
    }

    private fun small(textSize: Float) {
        RuntimeEnvironment.setFontScale(textSize)
        RuntimeEnvironment.setQualifiers("+w320dp-h640dp-xhdpi")
    }

    @Test fun stopwatchReady() = look("ready", running = false)
    @Test fun stopwatchReadyDark() = look("ready-dark", dark = true, running = false)
    @Test fun stopwatchRunning() = look("running")
    @Test fun stopwatchRunningDark() = look("running-dark", dark = true, second = 33)
    @Test fun stopwatchOnASmallPhone() { small(1f); look("small") }
    @Test fun stopwatchLargestText() { small(2f); look("large") }

    @Test fun startStopAndSave() {
        val app = LiveApp(compose, Routes.HOME_HOURS, SampleData.create().copy(homeHours = emptyList()))
        compose.onNodeWithText("Start timer").performClick()
        compose.onNodeWithContentDescription("Just started").assertIsDisplayed()
        assertEquals(HomeWork.PRACTICE, HoursTimer.running(context)?.work)

        compose.onNodeWithText("Stop and add").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Just started").assertIsDisplayed()

        compose.onNodeWithText("Stop and add").performClick()
        compose.onNodeWithText("Minutes").performTextReplacement("40")
        compose.onNodeWithText("Save").performClick()
        assertEquals(40, app.until { it.homeHours.isNotEmpty() }.homeHours.single().minutes)
        compose.onNodeWithText("Start timer").assertIsDisplayed()
        assertNull(HoursTimer.running(context))
    }

    @Test fun aTimerLeftRunningIsShownAndQuestioned() {
        HoursTimer.start(context, HomeWork.TEACHING, System.currentTimeMillis() - minutes(615))
        compose.openHarpy(Routes.HOME_HOURS)
        compose.onNodeWithContentDescription("10 hr 15 min").assertIsDisplayed()
        compose.screenshot("hours-timer")
        compose.onNodeWithText("Stop and add").performClick()
        compose.onNodeWithText("The timer ran for a long time.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Don't count it").performClick()
        assertNull(HoursTimer.running(context))
    }

    @Test fun homeStartsStopsAndSaves() {
        val app = LiveApp(compose, Routes.HOME, SampleData.create().copy(homeHours = emptyList()))
        compose.onNodeWithText("Hours at home").assertTextEquals("Hours at home", "Nothing yet today")
        compose.onNodeWithText("Start timer").performClick()
        compose.onNodeWithContentDescription("Just started").assertIsDisplayed()
        compose.onNodeWithText("Stop and add").performClick()
        compose.onNodeWithText("Add hours at home").assertIsDisplayed()
        compose.onNodeWithText("Minutes").performTextReplacement("40")
        compose.onNodeWithText("Save").performClick()
        assertEquals(40, app.until { it.homeHours.isNotEmpty() }.homeHours.single().minutes)
        app.untilShown("40 min today")
        compose.onNodeWithContentDescription("Stopwatch, not started").assertIsDisplayed()
        assertNull(HoursTimer.running(context))
    }

    @Test fun homeAndHoursAtHomeShowTheSameTimer() {
        compose.openHarpy()
        compose.onNodeWithText("Start timer").performClick()
        compose.onNodeWithText("Hours at home").performClick()
        compose.onNodeWithText("Financial year").assertIsDisplayed()
        compose.onNodeWithContentDescription("Just started").assertIsDisplayed()
        compose.onNodeWithText("Don't count it").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Start timer").assertIsDisplayed()
    }

    @Test fun stopwatchOnHome() {
        HoursTimer.start(context, HomeWork.PRACTICE, System.currentTimeMillis() - (85 * 60 + 7) * 1_000)
        compose.openHarpy()
        compose.onNodeWithContentDescription("1 hr 25 min").assertIsDisplayed()
        compose.screenshot("stopwatch-home")
    }
}
