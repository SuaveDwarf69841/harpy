package app.harpy.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp

/**
 * Goes straight under a menu while its "Other" is chosen, for the harpist to say what it is. It may be
 * left empty, and then it is still called [otherwise]. [past] is what they typed before, to use again.
 * See data/OwnWords.kt for the names that come out of it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OtherField(
    label: String, value: String, onChange: (String) -> Unit, past: List<String>, otherwise: String = "Other", example: String = "",
    capitals: KeyboardCapitalization = KeyboardCapitalization.Sentences,
) = Column {
    Field(
        label, value, onChange, capitals = capitals,
        help = if (value.isNotBlank()) "" else listOf(if (example.isEmpty()) "" else "Such as $example.", "Leave empty to call it “$otherwise”.").filter { it.isNotEmpty() }.joinToString(" "),
    )
    val matching = past.filter { it.contains(value.trim(), ignoreCase = true) && !it.equals(value.trim(), ignoreCase = true) }.take(3)
    if (matching.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        matching.forEach { words -> SuggestionChip(onClick = { onChange(words) }, label = { Text(words, maxLines = 1) }) }
    }
}
