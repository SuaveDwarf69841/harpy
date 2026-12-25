package app.harpy.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The keyboard's corner button goes to the next field to type in, and never jumps over a choice. */
@RunWith(RobolectricTestRunner::class)
class FormOrderTest {
    @get:Rule val compose = createComposeRule()

    private val typed = mutableStateMapOf<String, String>()
    private var cents by mutableStateOf(4_000L)
    private var more by mutableStateOf(false)

    @Composable private fun Text(label: String, lines: Int = 1) = Field(label, typed[label].orEmpty(), { typed[label] = it }, lines = lines)

    @Composable private fun Form() {
        Text("Name")
        if (more) Text("Business")
        FieldPair({ Field("Phone", typed["Phone"].orEmpty(), { typed["Phone"] = it }, it) }, { MoneyField("Fee", cents, { cents = it }, it) })
        ChoiceField("Kind", "Wedding", listOf("Wedding", "Other"), { it }, {})
        Text("Venue")
        Text("Notes", lines = 3)
    }

    private fun field(label: String): SemanticsNodeInteraction = compose.onNode(hasSetTextAction() and hasText(label))
    private fun selection(label: String) = field(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange)

    private fun walk() {
        field("Name").performScrollTo().performClick()
        field("Name").assert(hasImeAction(ImeAction.Next)).performImeAction()
        field("Phone").assertIsFocused().assert(hasImeAction(ImeAction.Next)).performImeAction()
        field("Fee").assertIsFocused()
        assertEquals("all of a number is ready to be replaced", TextRange(0, 5), selection("Fee"))
        field("Fee").performTextInput("55")
        assertEquals(5_500L, cents)

        field("Fee").assert(hasImeAction(ImeAction.Done)).performImeAction()
        field("Venue").assertIsNotFocused() // the kind comes first, and it is chosen, not typed

        field("Venue").performScrollTo().performClick()
        field("Venue").assert(hasImeAction(ImeAction.Next)).performImeAction()
        field("Notes").assertIsFocused().assert(hasImeAction(ImeAction.Default))
    }

    @Test fun nextGoesDownTheScreen() {
        compose.setContent { ScrollBody(PaddingValues()) { Form() } }
        walk()
    }

    @Test fun nextGoesDownADialog() {
        compose.setContent { ScrollBody(PaddingValues()) { Field("Under the dialog", "", {}); FormDialog("New", {}, {}) { Form() } } }
        walk()
    }

    @Test fun aFieldThatAppearsTakesItsPlace() {
        typed["Business"] = "Harbour View"
        compose.setContent { ScrollBody(PaddingValues()) { Form() } }
        field("Name").performClick()
        more = true
        field("Name").performImeAction()
        field("Business").assertIsFocused()
        assertEquals("words are added to", TextRange(12), selection("Business"))
        more = false
        field("Name").performClick()
        field("Name").performImeAction()
        field("Phone").assertIsFocused()
    }

    @Test fun typingAfterAZeroReplacesIt() {
        var minutes = 0
        compose.setContent { IntField("Setup", minutes, { minutes = it }, suffix = "min") }
        field("Setup").performTextInputSelection(TextRange(1))
        field("Setup").performTextInput("2")
        field("Setup").performTextInput("5")
        field("Setup").assertTextContains("25")
        assertEquals(TextRange(2), selection("Setup"))
        assertEquals(25, minutes)
    }

    @Test fun theLastFieldClosesTheKeyboard() {
        compose.setContent { ScrollBody(PaddingValues()) { Text("Name"); Text("Phone") } }
        field("Phone").performClick()
        field("Phone").assert(hasImeAction(ImeAction.Done)).performImeAction()
        field("Name").assertIsNotFocused()
    }
}
