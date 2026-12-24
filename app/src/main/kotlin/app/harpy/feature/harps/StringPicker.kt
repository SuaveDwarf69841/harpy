package app.harpy.feature.harps

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.harpy.data.HarpProfile
import app.harpy.ui.LimitTextSize
import app.harpy.ui.strings

/** One row for each octave, from E down to F, with C red and F blue as they are on the harp. */
@Composable
fun StringPicker(profile: HarpProfile, chosen: List<HarpString>, onChange: (List<HarpString>) -> Unit, error: String = "") {
    val all = profile.strings
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (chosen.isEmpty()) error.ifBlank { "Tap each string you replaced" } else chosen.describe(),
            style = MaterialTheme.typography.titleSmall,
            color = if (chosen.isEmpty() && error.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        all.groupBy { it.octave }.forEach { (octave, strings) ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                // Seven keys have to fit beside it. Each key says its own octave to a screen reader.
                LimitTextSize(1.2f) {
                    Text(
                        octaveLabel(octave), Modifier.width(34.dp).clearAndSetSemantics { }, softWrap = false,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                "EDCBAGF".forEach { letter ->
                    val string = strings.firstOrNull { it.letter == letter }
                    if (string == null) Box(Modifier.weight(1f))
                    else StringKey(string, string in chosen, Modifier.weight(1f)) { on -> onChange((if (on) chosen + string else chosen - string).sorted()) }
                }
            }
        }
        Row {
            val wires = profile.bassWires
            if (wires.isNotEmpty() && !chosen.containsAll(wires)) TextButton(onClick = { onChange((chosen + wires).distinct().sorted()) }) { Text("All bass wires") }
            if (chosen.isNotEmpty()) TextButton(onClick = { onChange(emptyList()) }) { Text("Clear") }
        }
    }
}

@Composable
private fun StringKey(string: HarpString, chosen: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val color = when (string.letter) {
        'C' -> MaterialTheme.colorScheme.error
        'F' -> MaterialTheme.strings.lesson
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier.height(44.dp).toggleable(chosen, role = Role.Checkbox, onValueChange = onChange).semantics { contentDescription = string.label },
        shape = MaterialTheme.shapes.small,
        color = if (chosen) color else Color.Transparent,
        contentColor = if (chosen) MaterialTheme.colorScheme.surface else color,
        border = BorderStroke(1.dp, if (chosen) color else color.copy(alpha = 0.45f)),
    ) {
        Box(contentAlignment = Alignment.Center) { Text(string.letter.toString(), Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.titleSmall) }
    }
}
