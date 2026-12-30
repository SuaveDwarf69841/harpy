package app.harpy.feature.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.harpy.domain.asDuration
import app.harpy.domain.asRelativeDate
import app.harpy.domain.timeBlock
import app.harpy.feature.gigs.SongDemos
import app.harpy.ui.FactRow
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings

/** One song: what it suits, its playing notes and sheet music, and where it has been played. */
@Composable
fun HarpyScope.SongScreen(id: Long) {
    val song = data.song(id) ?: return
    Screen(
        "Song", ::back,
        actions = { IconButton(onClick = { go(Routes.editSong(id)) }) { Icon(Icons.Outlined.Edit, "Edit song") } },
    ) { padding ->
        ScrollBody(padding) {
            Column {
                Text(song.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                if (song.composer.isNotBlank()) {
                    Text(song.composer, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Tags(song.tagList)
            if (song.minutes > 0 || song.notes.isNotBlank()) Panel {
                if (song.minutes > 0) FactRow("Length", song.minutes.asDuration())
                LabelledText("Playing notes", song.notes)
            }

            if (data.sheetsFor(id).isNotEmpty()) {
                Button(onClick = { go(Routes.playSong(id)) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Open on the music stand", textAlign = TextAlign.Center) }
            }
            SheetSection(song)
            SongDemos(song)

            val bookings = data.bookingsWith(id)
            if (bookings.isNotEmpty()) {
                SectionTitle("On these set lists")
                bookings.forEach { booking ->
                    ListRow(
                        data.titleOf(booking), detail = data.setListFor(booking.id).first { it.songId == id }.moment,
                        trailing = booking.date.asRelativeDate(today), string = MaterialTheme.strings.of(booking.type), onClick = { go(Routes.setList(booking.id)) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tags(tags: List<String>) {
    if (tags.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { tag ->
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(tag, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
