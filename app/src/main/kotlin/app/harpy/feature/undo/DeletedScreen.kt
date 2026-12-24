package app.harpy.feature.undo

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.harpy.feature.backup.asMoment
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody

/** Everything deleted in the last week, newest first, with a way to put each one back. */
@Composable
fun HarpyScope.DeletedScreen() {
    var emptying by rememberSaveable { mutableStateOf(false) }
    Screen("Recently deleted", ::back) { padding ->
        ScrollBody(padding) {
            if (data.deleted.isEmpty()) {
                EmptyState("Nothing here", "Anything you delete waits here for $UNDO_DAYS days, in case you want it back.")
                return@ScrollBody
            }
            Text(
                "Harpy keeps these for $UNDO_DAYS days, then deletes them for good.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            data.deleted.forEach { record ->
                ListRow(record.title, detail = "Deleted ${record.deletedAt.asMoment()}", trailing = "Put back", onClick = { putBack(record) })
            }
            TextButton(onClick = { emptying = true }, Modifier.align(Alignment.End)) { Text("Delete all for good", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (emptying) {
        ConfirmDialog(
            "Delete all of these for good?", "They can't be put back after this, except from a backup.", "Delete for good",
            onConfirm = { emptying = false; forget(data.deleted) }, onDismiss = { emptying = false },
        )
    }
}

/** For the Settings screen. */
fun deletedSummary(count: Int): String = when (count) {
    0 -> "Nothing to put back"
    1 -> "1 thing you can put back"
    else -> "$count things you can put back"
}
