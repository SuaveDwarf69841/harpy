package app.harpy.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A small phone with Android's largest text, and wider screens. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp-xhdpi")
class LargeTextTest {
    @get:Rule val compose = createComposeRule()

    @Test fun tabLabelsAreNeverCutOff() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy()
        listOf("Home", "Calendar", "Money", "Music", "Tax").forEach { label ->
            val node = compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(BOTTOM_BAR)), useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
            val layout = mutableListOf<TextLayoutResult>()
            assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action!!(layout))
            assertTrue("$label is cut off", layout.single().multiParagraph.maxIntrinsicWidth <= node.size.width + 1)
        }
        compose.screenshot("large-home")
    }

    @Test fun longTitlesShrinkToFitTheBar() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.BRANDING)
        val title = compose.onNodeWithText("Look of your paperwork").assertIsDisplayed().fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>()
        assertTrue(title.config[SemanticsActions.GetTextLayoutResult].action!!(layout))
        assertFalse("The title is cut off", layout.single().isLineEllipsized(0))
    }

    @Test fun calendar() = look(Routes.CALENDAR, "large-calendar")

    @Test fun money() = look(Routes.MONEY, "large-money")

    @Test fun booking() = look(Routes.booking(1), "large-booking")

    @Config(qualifiers = "w891dp-h411dp-xhdpi")
    @Test fun phoneOnItsSide() {
        compose.openHarpy(Routes.MONEY)
        compose.onNodeWithText("Tax").assertIsDisplayed()
        compose.screenshot("wide-money")
    }

    @Config(qualifiers = "w891dp-h411dp-xhdpi")
    @Test fun homeOnItsSide() {
        compose.openHarpy()
        compose.screenshot("wide-home")
    }

    private fun look(route: String, name: String) {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(route)
        compose.screenshot(name)
    }
}
