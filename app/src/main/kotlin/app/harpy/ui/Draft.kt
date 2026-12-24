package app.harpy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/**
 * State for a form, seeded once from [initial] and kept through rotation and process death.
 * Works for any @Serializable class, or a List of one. Database changes made while the form is
 * open do not overwrite it.
 */
@Composable
inline fun <reified T : Any> rememberDraft(crossinline initial: () -> T): MutableState<T> {
    val serializer = serializer<T>()
    return rememberSaveable(
        saver = Saver<MutableState<T>, String>(
            save = { Json.encodeToString(serializer, it.value) },
            restore = { mutableStateOf(Json.decodeFromString(serializer, it)) },
        ),
    ) { mutableStateOf(initial()) }
}

/**
 * Asks before throwing away edits. Returns the back action for the screen's top bar.
 * [dirty] is usually `draft != original`.
 */
@Composable
fun rememberDiscardGuard(dirty: Boolean, onBack: () -> Unit): () -> Unit {
    var asking by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = dirty) { asking = true }
    if (asking) {
        ConfirmDialog(
            title = "Discard your changes?", text = "What you typed on this screen won't be saved.",
            confirm = "Discard", onConfirm = { asking = false; onBack() }, onDismiss = { asking = false }, dismiss = "Keep editing",
        )
    }
    return { if (dirty) asking = true else onBack() }
}
