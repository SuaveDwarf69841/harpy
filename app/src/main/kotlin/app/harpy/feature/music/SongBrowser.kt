package app.harpy.feature.music

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.harpy.data.Song
import app.harpy.ui.EmptyState
import app.harpy.ui.ROW_GAP
import app.harpy.ui.fieldColors
import app.harpy.ui.rememberDraft
import app.harpy.ui.sideMargin

/**
 * A list of songs with a search box and mood and occasion filters. Used by the repertoire and the
 * song picker. [bottom] is the space left to scroll past a floating button. [onAdd] starts a new
 * song with the title that was searched for.
 */
@Composable
fun SongBrowser(songs: List<Song>, bottom: Dp, onAdd: (String) -> Unit, row: @Composable (Song) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var chosen by rememberDraft { emptyList<String>() }
    val inUse = songs.tagsInUse()
    // A tag may have gone from the last song that had it while this list was in the background.
    val tags = chosen.filter { tag -> inUse.values.any { tag in it } }
    val found = songs.search(text, tags)
    val side = sideMargin()
    val keyboard = LocalSoftwareKeyboardController.current

    Column(Modifier.imePadding()) {
        TextField(
            value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().padding(start = side, end = side, top = 12.dp, bottom = 4.dp),
            placeholder = { Text("Search songs, composers, moods") }, singleLine = true, colors = fieldColors(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = if (text.isEmpty()) null else ({ IconButton(onClick = { text = "" }) { Icon(Icons.Filled.Close, "Clear search") } }),
        )
        LazyColumn(Modifier.padding(top = 4.dp), contentPadding = PaddingValues(start = side, end = side, bottom = bottom), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            inUse.forEach { (group, groupTags) ->
                item(key = group.name) {
                    TagRow(group.label, groupTags, tags) { tag -> chosen = if (tag in tags) tags - tag else tags + tag }
                }
            }
            item(key = "count") {
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        songCount(found.size), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (tags.isNotEmpty()) TextButton(onClick = { chosen = emptyList() }) { Text("Clear filters") }
                }
            }
            val title = text.asTitle().takeIf { it.isNotEmpty() && songs.titled(it).isEmpty() }
            val add = title?.let { "Add “$it”" }
            if (found.isEmpty()) item(key = "none") { EmptyState("No songs match", "Try fewer filters or a different word.", add) { title?.let(onAdd) } }
            items(found, key = { it.id }) { row(it) }
            if (found.isNotEmpty() && add != null) item(key = "add") { TextButton(onClick = { onAdd(title) }) { Text(add) } }
        }
    }
}

@Composable
private fun TagRow(label: String, tags: List<String>, chosen: List<String>, onToggle: (String) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tags.forEach { tag -> FilterChip(selected = tag in chosen, onClick = { onToggle(tag) }, label = { Text(tag) }) }
        }
    }
}
