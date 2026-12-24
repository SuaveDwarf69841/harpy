package app.harpy.feature.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.domain.asDuration
import app.harpy.domain.asRelativeDate
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.SectionTitle
import app.harpy.ui.sideMargin
import app.harpy.ui.strings

private enum class MusicTab(val label: String) { REPERTOIRE("Repertoire"), SET_LISTS("Set lists") }

/** Repertoire, searchable by title, composer, mood or occasion, and the set list of each booking. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HarpyScope.MusicScreen() {
    var tab by rememberSaveable { mutableStateOf(MusicTab.REPERTOIRE) }
    Screen(
        "Music",
        floatingAction = {
            if (tab == MusicTab.REPERTOIRE && data.songs.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    text = { Text("Add song") }, icon = { Icon(Icons.Filled.Add, "Add song") }, onClick = { go(Routes.editSong()) },
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = tab.ordinal, containerColor = MaterialTheme.colorScheme.background) {
                MusicTab.entries.forEach { entry -> Tab(selected = entry == tab, onClick = { tab = entry }, text = { Text(entry.label) }) }
            }
            when (tab) {
                MusicTab.REPERTOIRE -> Repertoire()
                MusicTab.SET_LISTS -> SetLists()
            }
        }
    }
}

@Composable
private fun HarpyScope.Repertoire() {
    if (data.songs.isEmpty()) {
        EmptyState("No songs yet", "Add the pieces you play, with the moods and occasions they suit, and find them here.", "Add song") { go(Routes.editSong()) }
        return
    }
    SongBrowser(data.songs, bottom = 96.dp, onAdd = { go(Routes.editSong(title = it)) }) { song ->
        ListRow(
            song.title, detail = listOf(song.composer, song.tagList.joinToString(", ")).filter { it.isNotBlank() }.joinToString("\n"),
            trailing = if (song.minutes > 0) song.minutes.asDuration() else "",
            trailingDetail = data.sheetsFor(song.id).sumOf { it.pages }.let { if (it == 0) "" else if (it == 1) "1 page" else "$it pages" },
            trailingDetailColor = MaterialTheme.colorScheme.onSurfaceVariant, onClick = { go(Routes.song(song.id)) },
        )
    }
}

@Composable
private fun HarpyScope.SetLists() {
    val ahead = data.bookingsNeedingMusic(today)
    val earlier = data.earlierSetLists(today)
    if (ahead.isEmpty() && earlier.isEmpty()) {
        EmptyState("No set lists yet", "Each booking has its own set list. Add a wedding, event or funeral to start one.", "Add booking") { go(Routes.editBooking()) }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = sideMargin(), end = sideMargin(), top = 12.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(ROW_GAP),
    ) {
        items(ahead, key = { it.id }) { SetListRow(it) }
        if (earlier.isNotEmpty()) item { SectionTitle("Earlier") }
        items(earlier, key = { it.id }) { SetListRow(it) }
    }
}

@Composable
private fun HarpyScope.SetListRow(booking: Booking) = ListRow(
    data.titleOf(booking), detail = data.setListSummary(booking.id), trailing = booking.date.asRelativeDate(today),
    string = MaterialTheme.strings.of(booking.type), onClick = { go(Routes.setList(booking.id)) },
)
