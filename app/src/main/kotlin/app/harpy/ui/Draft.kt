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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.serializer

/**
 * State for a form, seeded once from [initial] and kept through rotation and process death.
 * Works for any @Serializable class, or a List of one. Database changes made while the form is
 * open do not overwrite it, and [catchUp] puts them in when it is saved.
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
 * A form as it should be saved. Its record may have changed on the website while it was open, and saving it must
 * not put the old details back. What was filled in since it was [opened] stays, and everything else is as it is
 * [now], which is null for something new. web/site/js/merge.js does the same.
 */
inline fun <reified T : Any> catchUp(opened: T, draft: T, now: T?): T {
    if (now == null || now == opened) return draft
    val serializer = serializer<T>()
    val caughtUp = catchUpJson(Json.encodeToJsonElement(serializer, opened), Json.encodeToJsonElement(serializer, draft), Json.encodeToJsonElement(serializer, now))
    return Json.decodeFromJsonElement(serializer, caughtUp!!)
}

/** A detail that holds what it starts with isn't written down, so it is null here. */
fun catchUpJson(opened: JsonElement?, draft: JsonElement?, now: JsonElement?): JsonElement? = when {
    opened == draft -> now
    opened is JsonObject && draft is JsonObject && now is JsonObject ->
        JsonObject((draft.keys + now.keys).mapNotNull { key -> catchUpJson(opened[key], draft[key], now[key])?.let { key to it } }.toMap())
    else -> draft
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
