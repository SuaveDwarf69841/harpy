package app.harpy.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.input.ImeAction
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Presses the keyboard's corner button in every field of every screen where it is an arrow. It has to
 * go to the very next field, and never past something to choose. See FormOrder.kt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h4000dp-xhdpi")
class EveryFieldTest {
    @get:Rule val compose = createComposeRule()

    private val choice = SemanticsMatcher("something to choose") {
        it.config.getOrNull(SemanticsProperties.Role) == Role.DropdownList || SemanticsProperties.Selected in it.config || it.has("Tap to change")
    }
    private val inOrder = compareBy<SemanticsNode>({ it.boundsInRoot.top }, { it.boundsInRoot.left })
    private fun SemanticsNode.has(words: String) = config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == words }
    private fun SemanticsNode.name() = config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text.orEmpty()
    private fun all(what: SemanticsMatcher) = compose.onAllNodes(what).fetchSemanticsNodes().sortedWith(inOrder)

    @Test fun theArrowGoesToTheVeryNextField() {
        var route by mutableStateOf<String?>(null)
        var visit by mutableIntStateOf(0)
        val data = dataForEveryScreen()
        val viewModel = HarpyViewModel(ApplicationProvider.getApplicationContext())
        compose.setContent { key(visit) { HarpyTheme { HarpyRoot(data, viewModel, route, { }) } } }
        var arrows = 0
        val problems = everyRoute.flatMap { to ->
            route = to
            visit++
            compose.waitForIdle()
            all(hasSetTextAction() and hasImeAction(ImeAction.Next)).mapNotNull { from ->
                arrows++
                val field = compose.onNode(SemanticsMatcher("the field") { it.id == from.id })
                field.performSemanticsAction(SemanticsActions.RequestFocus)
                field.performImeAction()
                compose.waitForIdle()
                val next = all(hasSetTextAction() or choice).firstOrNull { inOrder.compare(it, from) > 0 }
                val now = all(isFocused()).firstOrNull()
                if (now != null && now.id == next?.id) null else "$to: ${from.name()} goes to ${now?.name()}, and ${next?.name()} is next"
            }
        }
        assertEquals("", problems.joinToString("\n"))
        assertTrue("only $arrows fields had an arrow", arrows > 30)
    }
}
