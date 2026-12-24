package app.harpy.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * A short form over the current screen. Use this for any dialog with a [Field] in it: at the
 * platform's own dialog width a full-width text field keeps asking for a new layout and never
 * settles, so this sets its own width.
 */
@Composable
fun FormDialog(
    title: String,
    onSave: () -> Unit,
    onClose: () -> Unit,
    save: String = "Save",
    canSave: Boolean = true,
    onDelete: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = AlertDialog(
    onDismissRequest = onClose,
    modifier = Modifier.padding(horizontal = 24.dp),
    properties = DialogProperties(usePlatformDefaultWidth = false),
    title = { Text(title) },
    text = { InOrder { Column(Modifier.verticalScroll(rememberScrollState()).then(it), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) } },
    confirmButton = { TextButton(onClick = onSave, enabled = canSave) { Text(save) } },
    dismissButton = {
        Row {
            if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            TextButton(onClick = onClose) { Text("Cancel") }
        }
    },
)
