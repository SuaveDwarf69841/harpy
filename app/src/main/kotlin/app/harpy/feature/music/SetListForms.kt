package app.harpy.feature.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.SetListItem
import app.harpy.data.Song
import app.harpy.domain.asRelativeDate
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SwitchRow
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings

/** The repertoire with tick boxes. [onSet] are songs already on this set list; they can be added again. */
@Composable
fun HarpyScope.SongPicker(bookingId: Long, onSet: Set<Long>, onDone: (List<Song>) -> Unit, onCancel: () -> Unit) {
    /** In the order they were ticked, which is the order they are added. */
    var ticked by rememberDraft { emptyList<Long>() }
    BackHandler(onBack = onCancel)
    Screen(
        "Add songs", onCancel,
        actions = { TextButton(onClick = { go(Routes.editSong(bookingId = bookingId)) }) { Text("New song") } },
        bottomBar = {
            if (ticked.isNotEmpty()) SaveBar("Add ${songCount(ticked.size)}") { onDone(ticked.mapNotNull { data.song(it) }) }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SongBrowser(data.songs, bottom = 32.dp, onAdd = { go(Routes.editSong(bookingId = bookingId, title = it)) }) { song ->
                PickRow(song, song.id in ticked, song.id in onSet) { ticked = if (song.id in ticked) ticked - song.id else ticked + song.id }
            }
        }
    }
}

/** Ruled like a [ListRow], with a box to tick. */
@Composable
private fun PickRow(song: Song, ticked: Boolean, already: Boolean, onToggle: () -> Unit) {
    val rule = MaterialTheme.colorScheme.outlineVariant
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { val y = size.height + ROW_GAP.toPx() / 2; drawLine(rule, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()) }
            .clip(MaterialTheme.shapes.medium).toggleable(ticked, role = Role.Checkbox, onValueChange = { onToggle() }).heightIn(min = 52.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Checkbox(ticked, onCheckedChange = null)
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.titleSmall)
            val detail = listOf(song.composer, song.tagList.joinToString(", ")).filter { it.isNotBlank() }.joinToString("\n")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (already) Text("Already on this set list", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.strings.good)
        }
    }
}

/** Adds a client request ([item] id 0) or changes something already on the set list. */
@Composable
fun HarpyScope.SetListItemForm(booking: Booking, item: SetListItem, onClose: () -> Unit) {
    val original by rememberDraft { item }
    var draft by rememberDraft { original }
    var triedToSave by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val isNew = item.id == 0L
    val song = data.song(draft.songId)

    fun setTitle(title: String) { draft = draft.copy(title = title, songId = data.matchSong(title, draft.songId)) }
    fun save(write: (SetListItem) -> Unit) {
        triedToSave = true
        if (draft.title.isBlank()) return
        onClose()
        write(catchUp(original, draft, item).let { it.copy(title = it.title.trim(), moment = it.moment.trim()) })
    }
    fun saveItem() = save { edited ->
        write { if (isNew) music().addItems(booking.id, listOf(edited)) else music().saveItems(listOf(edited)) }
    }

    // First, so that the discard guard's own handler comes before it.
    BackHandler(onBack = onClose)
    Screen(
        if (isNew) "Client request" else "Change song", rememberDiscardGuard(draft != original, onClose),
        actions = {
            if (!isNew) IconButton(onClick = { removing = true }) { Icon(Icons.Outlined.Delete, "Remove from set list") }
        },
        bottomBar = { SaveBar(if (isNew) "Add request" else "Save") { saveItem() } },
    ) { padding ->
        ScrollBody(padding) {
            Field(
                "Song", draft.title, { setTitle(it) }, capitals = KeyboardCapitalization.Words,
                error = if (triedToSave && draft.title.isBlank()) "Say which song" else "",
                help = when {
                    draft.title.isBlank() -> ""
                    song == null -> "Not in your repertoire"
                    song.composer.isBlank() -> "In your repertoire"
                    else -> "In your repertoire, by ${song.composer}"
                },
            )
            if (song == null && draft.title.trim().length >= 2) {
                Suggestions("From your repertoire", data.songs.search(draft.title).take(4), { if (it.composer.isBlank()) it.title else "${it.title}, ${it.composer}" }) {
                    draft = draft.copy(title = it.title, songId = it.id)
                }
            }
            Field("When to play it", draft.moment, { draft = draft.copy(moment = it) })
            if (draft.moment.isBlank()) Suggestions("", momentsFor(booking.type), { it }) { draft = draft.copy(moment = it) }
            SwitchRow("The client asked for it", draft.requestedByClient, { draft = draft.copy(requestedByClient = it) })
            // Both keep what was changed here before leaving for the song's own form.
            if (!isNew && song != null) {
                ListRow("Open in repertoire", detail = "Sheet music, length and playing notes", onClick = { saveItem(); go(Routes.song(song.id)) })
            } else if (!isNew) {
                ListRow("Add to repertoire", detail = "Then add its sheet music, length and playing notes", onClick = {
                    save { edited -> write(then = { id: Long -> go(Routes.song(id)) }) { music().addToRepertoire(edited) } }
                })
            }
        }
    }

    if (removing) {
        ConfirmDialog(
            title = "Remove ${item.title}?", text = "It will come off this set list." + if (item.songId != null) " It stays in your repertoire." else "",
            confirm = "Remove", onConfirm = { onClose(); delete("From a set list, ${item.title}") { music().delete(item) } }, onDismiss = { removing = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Suggestions(label: String, options: List<T>, text: (T) -> String, onPick: (T) -> Unit) {
    if (options.isEmpty()) return
    Column {
        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option -> SuggestionChip(onClick = { onPick(option) }, label = { Text(text(option)) }) }
        }
    }
}

/** Starts an empty set list from one played before. */
@Composable
fun HarpyScope.CopyDialog(booking: Booking, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Copy another set list") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                data.setListsToCopy(booking.id).forEach { other ->
                    ListRow(
                        data.titleOf(other), detail = data.setListSummary(other.id), trailing = other.date.asRelativeDate(today),
                        string = MaterialTheme.strings.of(other.type),
                        onClick = { val items = data.copyOfSetList(other.id); onClose(); write { music().addItems(booking.id, items) } },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
