package app.harpy.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.TextLayoutResult
import app.harpy.feature.bookings.HOURS

/** What a person would trip over on the screen, or the dialog, that is open: words cut off, and buttons with no name or too small to hit. */
internal fun ComposeContentTestRule.problems(): List<String> = (unnamed() + tooSmall() + cutOff()).distinct()

internal fun words(node: SemanticsNode): String =
    (node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)).joinToString(" ").trim()

internal fun ComposeContentTestRule.clickable() = onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }

private fun ComposeContentTestRule.unnamed() = clickable().filter { words(it).isEmpty() }.map { "no name at ${it.boundsInRoot}, inside ${it.parent?.let(::words)}" }

private fun ComposeContentTestRule.tooSmall(): List<String> {
    val dp = density.density
    return clickable().filter { it.touchBoundsInRoot.let { box -> box.width / dp < 47.5f || box.height / dp < 47.5f } }
        .map { "too small, ${(it.touchBoundsInRoot.width / dp).toInt()} by ${(it.touchBoundsInRoot.height / dp).toInt()}: ${words(it)}" }
}

/** A week on a phone has columns narrower than many words, so it breaks them as Google Calendar does. Each block says all of it aloud, and the schedule shows it. */
private fun SemanticsNode.isOnTheHours(): Boolean = generateSequence(this) { it.parent }.any { it.config.getOrNull(SemanticsProperties.TestTag) == HOURS }

private fun ComposeContentTestRule.cutOff(): List<String> = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
    .filter { it.config.getOrNull(SemanticsProperties.EditableText) == null }
    .mapNotNull { node ->
        val found = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
        val layout = found.firstOrNull() ?: return@mapNotNull null
        val text = layout.layoutInput.text.text
        val lines = 0 until layout.lineCount
        val short = layout.multiParagraph.height > node.size.height + 2 || layout.lineCount == 1 && layout.multiParagraph.maxIntrinsicWidth > node.size.width + 2
        val split = lines.drop(1).map { layout.getLineStart(it) }.firstOrNull { it in 1..<text.length && text[it - 1].isLetterOrDigit() && text[it].isLetterOrDigit() }
        when {
            node.size.width == 0 || node.size.height == 0 -> null
            lines.any(layout::isLineEllipsized) -> "ends in dots: $text"
            short -> "cut off: $text"
            split != null && !node.isOnTheHours() -> "splits a word: ${text.take(split)}|${text.drop(split)}"
            else -> null
        }
    }
