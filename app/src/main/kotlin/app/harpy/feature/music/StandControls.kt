package app.harpy.feature.music

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.AutoFixNormal
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.harpy.ui.SwitchRow

/** The bars over the music: which song and page this is, the ways to move around, and the pencil. */
@Composable
fun BoxScope.StandControls(
    pieces: List<StandPiece>, piece: Int, where: String, options: StandOptions, tool: Tool?, canUndo: Boolean, canWrite: Boolean,
    onUse: () -> Unit, onClose: () -> Unit, onPiece: (Int) -> Unit, onOptions: (StandOptions) -> Unit, onPencil: (Tool?) -> Unit, onUndo: () -> Unit, onTurn: (Boolean) -> Unit,
) {
    Surface(Modifier.align(Alignment.TopCenter).fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 4.dp) {
        Row(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing).heightIn(min = 60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tool == null) {
                IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close the music stand") }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(pieces[piece].title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val detail = listOf(if (pieces.size > 1) "Song ${piece + 1} of ${pieces.size}" else "", where).filter { it.isNotEmpty() }.joinToString(" · ")
                    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (canWrite) IconButton(onClick = { onUse(); onPencil(Tool.BLACK) }) { Icon(Icons.Outlined.Edit, "Write on the music") }
                if (pieces.size > 1) PieceMenu(pieces, piece, onUse, onPiece)
                OptionsMenu(options, onUse, onOptions)
            } else {
                PencilCase(tool, canUndo, onPencil, onUndo)
            }
        }
    }
    Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 4.dp) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = { onTurn(false) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Back") }
                Button(onClick = { onTurn(true) }, Modifier.weight(2f).heightIn(min = 52.dp)) { Text("Next") }
            }
            if (tool == null) {
                Text(
                    "Tap the music to turn, or its left side to go back. Tap the top for these controls. Bluetooth page-turn pedals work too.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PieceMenu(pieces: List<StandPiece>, current: Int, onUse: () -> Unit, onPiece: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true; onUse() }) { Icon(Icons.AutoMirrored.Outlined.QueueMusic, "Go to a song") }
        DropdownMenu(open, onDismissRequest = { open = false }, Modifier.heightIn(max = 480.dp)) {
            pieces.forEachIndexed { i, piece ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text("${i + 1}. ${piece.title}", style = MaterialTheme.typography.bodyLarge, color = if (i == current) MaterialTheme.colorScheme.primary else Color.Unspecified)
                            if (piece.moment.isNotBlank()) Text(piece.moment, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    onClick = { open = false; onPiece(i) },
                )
            }
        }
    }
}

@Composable
private fun OptionsMenu(options: StandOptions, onUse: () -> Unit, onOptions: (StandOptions) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true; onUse() }) { Icon(Icons.Outlined.Tune, "Display options") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            Column(Modifier.widthIn(max = 320.dp).padding(horizontal = 16.dp)) {
                SwitchRow("Dark paper", options.darkPaper, { onOptions(options.copy(darkPaper = it)) }, help = "White notes on black, for a dim room")
                SwitchRow("Trim margins", options.trimMargins, { onOptions(options.copy(trimMargins = it)) }, help = "Makes the music on a PDF bigger")
                SwitchRow("Half-page turns", options.halfPageTurns, { onOptions(options.copy(halfPageTurns = it)) }, help = "Held upright, shows the top of the next page while you finish this one")
            }
        }
    }
}

@Composable
private fun RowScope.PencilCase(tool: Tool, canUndo: Boolean, onPencil: (Tool?) -> Unit, onUndo: () -> Unit) {
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        Tool.entries.forEach { choice ->
            Box(
                Modifier.size(48.dp).selectable(choice == tool, role = Role.RadioButton) { onPencil(choice) }
                    .semantics { contentDescription = choice.pen?.let { "${it.label} pencil" } ?: "Rubber" },
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    Modifier.size(38.dp), shape = CircleShape, color = Color.Transparent,
                    border = if (choice == tool) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (choice.pen == null) Icon(Icons.Outlined.AutoFixNormal, null)
                        else Box(Modifier.size(22.dp).clip(CircleShape).background(choice.pen.swatch()))
                    }
                }
            }
        }
        IconButton(onUndo, enabled = canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
    }
    Button(onClick = { onPencil(null) }, Modifier.padding(end = 8.dp)) { Text("Done") }
}

@Composable
private fun Pen.swatch(): Color = when (this) {
    Pen.BLACK -> MaterialTheme.colorScheme.onSurface
    Pen.RED -> Color(0xFFD23B2E)
    Pen.BLUE -> Color(0xFF2F74CC)
}
