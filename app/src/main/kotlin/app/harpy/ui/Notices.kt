package app.harpy.ui

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harpy.HarpyViewModel
import app.harpy.ScreenNotice

/** Says what was just deleted, with a way to put it back, or why a change wasn't made. Stays while the screen under it changes. */
@Composable
internal fun Notices(viewModel: HarpyViewModel) {
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val bar = remember { SnackbarHostState() }
    LaunchedEffect(notice) {
        val now = notice ?: return@LaunchedEffect
        when (now) {
            is ScreenNotice.Deleted -> {
                val answer = bar.showSnackbar("Deleted ${now.record.title.replaceFirstChar(Char::lowercase)}", "Put back", duration = SnackbarDuration.Long)
                if (answer == SnackbarResult.ActionPerformed) viewModel.putBack(now.record)
            }
            is ScreenNotice.Said -> bar.showSnackbar(now.text)
            is ScreenNotice.Locked -> return@LaunchedEffect
        }
        viewModel.noticeSeen(now)
    }
    // Clear of a Save button or a floating one.
    SnackbarHost(bar, Modifier.navigationBarsPadding().padding(bottom = 84.dp).widthIn(max = READING_WIDTH))

    (notice as? ScreenNotice.Locked)?.let { locked ->
        val close = { viewModel.noticeSeen(locked) }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("${locked.year.label} is locked") },
            text = { Text("You've finished that financial year, and this would change its figures, so nothing was changed. If it has to, unlock the year first on the Tax tab, under Year-end checklist.") },
            confirmButton = { TextButton(onClick = close) { Text("OK") } },
        )
    }
}
