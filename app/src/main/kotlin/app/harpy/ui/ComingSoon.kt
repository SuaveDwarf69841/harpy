package app.harpy.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Stands in for a screen that has not been built yet. Delete this file when nothing uses it. */
@Composable
fun ComingSoon(title: String, onBack: (() -> Unit)? = null) = Screen(title, onBack) { padding ->
    Box(Modifier.padding(padding)) { EmptyState("Not built yet", "This part of Harpy is on its way.") }
}
