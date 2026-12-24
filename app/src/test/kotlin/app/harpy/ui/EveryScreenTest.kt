package app.harpy.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Opens every screen, on a small phone with the largest text and on an ordinary one, and looks for
 * what a person would trip over: words cut off, buttons that a screen reader can't name, and
 * buttons too small to hit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h5000dp-xhdpi")
class EveryScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun withTheLargestTextOnASmallPhone() = visit(textSize = 2f)

    @Test @Config(qualifiers = "w412dp-h4000dp-xhdpi") fun withOrdinaryText() = visit(textSize = 1f)

    private fun visit(textSize: Float) {
        var route by mutableStateOf<String?>(null)
        var visit by mutableIntStateOf(0)
        RuntimeEnvironment.setFontScale(textSize)
        val data = dataForEveryScreen()
        val viewModel = HarpyViewModel(ApplicationProvider.getApplicationContext())
        compose.setContent { key(visit) { HarpyTheme { HarpyRoot(data, viewModel, route, { }) } } }
        val problems = everyRoute.flatMap { to ->
            route = to
            visit++
            compose.waitForIdle()
            compose.problems().map { "$to: $it" }
        }
        assertEquals("", problems.joinToString("\n"))
    }
}
