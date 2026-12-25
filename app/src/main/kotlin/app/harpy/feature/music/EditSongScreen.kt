package app.harpy.feature.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.SetListItem
import app.harpy.data.Song
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.stop

/** [id] 0 is a new song, which can start with a [title]. */
@Composable
fun HarpyScope.EditSongScreen(id: Long, bookingId: Long? = null, title: String? = null) {
    val saved = if (id == 0L) Song(title = title.orEmpty()) else data.song(id) ?: return
    val original by rememberDraft { saved }
    var draft by rememberDraft { saved }
    var ownTag by rememberSaveable { mutableStateOf("") }
    var triedToSave by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    fun setTags(tags: List<String>) { draft = draft.copy(tags = cleanTags(tags).joinToString(", ")) }
    fun addOwnTag() { setTags(draft.tagList + ownTag); ownTag = "" }

    fun save() {
        triedToSave = true
        if (draft.title.isBlank() || saving) return
        saving = true
        // A tag that was typed but not added yet was still meant to be kept.
        addOwnTag()
        val song = catchUp(original, draft, data.song(id)).let { it.copy(title = it.title.trim(), composer = it.composer.trim(), notes = it.notes.trim()) }
        write(then = { saved: Long -> if (id == 0L && bookingId == null) replaceWith(Routes.song(saved)) else back() }) {
            music().save(song).also { if (bookingId != null) music().addItems(bookingId, listOf(SetListItem(bookingId = bookingId, songId = it, title = song.title))) }
        }
    }

    Screen(
        if (id == 0L) "Add song" else "Edit song", rememberDiscardGuard(draft != original || ownTag.isNotBlank(), ::back),
        actions = { if (id != 0L) IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, "Delete song") } },
        bottomBar = { SaveBar(if (bookingId != null) "Add to set list" else "Save") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            val twin = data.songs.titled(draft.title).firstOrNull { it.id != id }
            Field(
                "Title", draft.title, { draft = draft.copy(title = it) }, capitals = KeyboardCapitalization.Words,
                error = if (triedToSave && draft.title.isBlank()) "Give the song a title" else "",
                help = if (twin == null || draft.title.isBlank()) "" else "You already have this title" + if (twin.composer.isBlank()) "" else ", by ${twin.composer}",
            )
            Field("Composer or artist", draft.composer, { draft = draft.copy(composer = it) }, capitals = KeyboardCapitalization.Words)
            IntField("Length", draft.minutes, { draft = draft.copy(minutes = it) }, range = 0..600, suffix = "min", help = "Used to add up set lists. Leave at 0 if you're not sure.")

            val tags = cleanTags(draft.tagList)
            TagGroup.entries.forEach { group ->
                val own = tags.filter { tag -> TagGroup.entries.none { tag in it.common } }
                TagChips(group.label, if (group == TagGroup.OWN) own else group.common, tags) { tag ->
                    setTags(if (tag in tags) tags - tag else tags + tag)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Add your own tag", ownTag, { ownTag = it }, Modifier.weight(1f))
                TextButton(onClick = { addOwnTag() }, enabled = ownTag.isNotBlank()) { Text("Add") }
            }
            Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 3, help = "Key, lever or pedal changes, where the music is kept")
        }
    }

    if (deleting) {
        val files = data.sheetsFor(id).map { it.file }
        val lists = data.setListItems.filter { it.songId == id }.map { it.bookingId }.distinct().size
        ConfirmDialog(
            title = "Delete ${saved.title}?",
            text = "It will be removed from your repertoire" + (if (files.isEmpty()) "." else ", with its sheet music.") + when (lists) {
                0 -> ""
                1 -> " The set list it is on will keep its title."
                else -> " The $lists set lists it is on will keep its title."
            },
            confirm = "Delete",
            onConfirm = { deleting = false; delete("Song, ${saved.title}", files.map { "sheets/$it" }, then = ::backTwice) { music().delete(saved) } },
            onDismiss = { deleting = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagChips(label: String, options: List<String>, chosen: List<String>, onToggle: (String) -> Unit) {
    if (options.isEmpty()) return
    Column(stop()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { tag -> FilterChip(selected = tag in chosen, onClick = { onToggle(tag) }, label = { Text(tag) }) }
        }
    }
}
