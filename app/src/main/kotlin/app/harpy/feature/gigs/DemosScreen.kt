package app.harpy.feature.gigs

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.harpy.data.Demo
import app.harpy.data.Gig
import app.harpy.data.HarpyData
import app.harpy.data.Song
import app.harpy.domain.asLongDate
import app.harpy.domain.asRelativeDate
import app.harpy.feature.email.openWebLink
import app.harpy.feature.music.matchSong
import app.harpy.platform.DemoFiles
import app.harpy.platform.playAudio
import app.harpy.platform.shareFiles
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.TickRow
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDraft
import kotlinx.coroutines.launch

/** The songs on a gig's set list that have a demo, and the ones that still need one. */
class GigDemos(val ready: List<Demo>, val toMake: List<String>)

fun HarpyData.demosAt(gig: Gig): GigDemos {
    val songs = setListFor(gig.bookingId).mapNotNull { it.songId }.distinct()
    return GigDemos(songs.flatMap { demosOf(it) }, songs.filter { demosOf(it).isEmpty() }.mapNotNull { song(it)?.title })
}

/** One line for the gig's own screen. */
fun HarpyData.demosSummary(gig: Gig): String {
    val songs = setListFor(gig.bookingId).mapNotNull { it.songId }.distinct()
    val players = playersAt(gig.id)
    return listOfNotNull(
        when {
            demos.isEmpty() -> "No demos yet"
            songs.isEmpty() -> if (demos.size == 1) "1 demo" else "${demos.size} demos"
            else -> "${songs.count { demosOf(it).isNotEmpty() }} of ${songs.size} songs have a demo"
        },
        if (players.any { it.demosSentOn != null }) "sent to ${players.count { it.demosSentOn != null }} of ${players.size}" else null,
    ).joinToString(", ")
}

/** The words to go with [demos], with a link for each that has one. */
fun HarpyData.demoMessage(demos: List<Demo>, gig: Gig?): String {
    val booking = booking(gig?.bookingId)
    val links = demos.filter { it.link.isNotBlank() }.map { "${it.title}: ${it.link}" }
    return listOfNotNull(
        if (booking != null) "Here are the demos for ${titleOf(booking)} on ${booking.date.asLongDate()}." else "Here are my demos.",
        links.takeIf { it.isNotEmpty() }?.joinToString("\n"),
        settings.businessName.ifBlank { null },
    ).joinToString("\n\n")
}

/** Recordings of the harpist's songs, kept in Harpy or linked to. For a gig, the ones on its set list come first and can be sent to its musicians. */
@Composable
fun HarpyScope.DemosScreen(gigId: Long?) {
    val gig = data.gig(gigId)
    if (gigId != null && gig == null) return
    val context = LocalContext.current
    val app = context.applicationContext
    var adding by remember { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf("") }
    /** The demo whose form is open. 0 is a new link. */
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var sending by rememberSaveable { mutableStateOf(false) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { sources ->
        if (sources.isEmpty()) return@rememberLauncherForActivityResult
        adding = true
        problem = ""
        keepFile(then = { failed: Int ->
            adding = false
            problem = if (failed == 0) "" else if (failed == 1) "One file couldn't be added. Choose an MP3 or another recording." else "$failed files couldn't be added. Choose MP3s or other recordings."
        }) {
            sources.count { source ->
                val added = DemoFiles.import(app, source)
                if (added != null) gigs().save(Demo(songId = data.matchSong(added.name, null), title = added.name, file = added.file))
                added == null
            }
        }
    }

    Screen("Demos", ::back) { padding ->
        ScrollBody(padding) {
            if (adding) {
                Text("Adding the recordings", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else QuickActions(
                listOf(
                    QuickAction("Add MP3s", Icons.Outlined.AudioFile) {
                        try { files.launch(arrayOf("audio/*")) } catch (_: ActivityNotFoundException) { problem = "No app was found for choosing files." }
                    },
                    QuickAction("Add a link", Icons.Outlined.Link) { editing = 0 },
                ),
            )
            if (problem.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            if (data.demos.isEmpty()) EmptyState("No demos yet", "Add recordings of your songs, or links to them on SoundCloud, Dropbox or anywhere else. Then send them to your musicians from here.")
            else Button(onClick = { sending = true }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Send demos", textAlign = TextAlign.Center) }

            val here = gig?.let { data.demosAt(it) }
            if (here != null && here.ready.isNotEmpty()) {
                SectionTitle("On the set list")
                here.ready.forEach { DemoRow(it) { editing = it.id } }
            }
            if (here != null && here.toMake.isNotEmpty()) {
                SectionTitle("Still to make")
                Panel { here.toMake.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) } }
            }
            val rest = data.demos - here?.ready.orEmpty().toSet()
            if (rest.isNotEmpty()) {
                if (gig != null) SectionTitle("Other demos")
                rest.forEach { DemoRow(it) { editing = it.id } }
            }
        }
    }
    editing?.let { id ->
        val stored = data.demos.firstOrNull { it.id == id }
        if (id == 0L || stored != null) DemoDialog(stored) { editing = null }
    }
    if (sending) SendDialog(gig) { sending = false }
}

/** On a song's own page, to play them from there. */
@Composable
fun HarpyScope.SongDemos(song: Song) {
    val demos = data.demosOf(song.id)
    if (demos.isEmpty()) return
    /** The demo whose form is open. */
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    SectionTitle(if (demos.size == 1) "Demo" else "Demos")
    demos.forEach { DemoRow(it) { editing = it.id } }
    demos.firstOrNull { it.id == editing }?.let { DemoDialog(it) { editing = null } }
}

@Composable
private fun DemoRow(demo: Demo, onEdit: () -> Unit) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(demo.title, style = MaterialTheme.typography.titleSmall)
            val facts = listOf(if (demo.file != null) "Recording in Harpy" else "", demo.link, demo.notes).filter { it.isNotBlank() }
            Text(facts.joinToString("\n"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (demo.file != null) IconButton(onClick = { context.playAudio(DemoFiles.file(context, demo.file)) }) { Icon(Icons.Filled.PlayArrow, "Play ${demo.title}") }
        if (demo.link.isNotBlank()) IconButton(onClick = { context.openWebLink(demo.link) }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, "Open the link to ${demo.title}") }
        IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, "Edit ${demo.title}") }
    }
}

/** A new link ([stored] null), or any demo's title, link and notes. */
@Composable
private fun HarpyScope.DemoDialog(stored: Demo?, onClose: () -> Unit) {
    val original by rememberDraft { stored ?: Demo() }
    var draft by rememberDraft { original }
    var tried by rememberSaveable { mutableStateOf(false) }
    val link = webLink(draft.link)
    // Without a recording, a link is all there is.
    val linkMissing = draft.file == null && draft.link.isBlank()
    val song = data.matchSong(draft.title, draft.songId)
    FormDialog(
        if (stored == null) "Link to a demo" else "Edit demo",
        onSave = {
            tried = true
            if (draft.title.isNotBlank() && link != null && !linkMissing) {
                val saved = catchUp(original, draft, stored).let { it.copy(title = it.title.trim(), link = webLink(it.link) ?: it.link, notes = it.notes.trim(), songId = song) }
                write<Unit> { gigs().save(saved) }
                onClose()
            }
        },
        onClose = onClose,
        onDelete = if (stored == null) null else ({ delete("Demo, ${stored.title}", listOfNotNull(stored.file?.let { "demos/$it" })) { gigs().delete(stored) }; onClose() }),
    ) {
        Field(
            "Song", draft.title, { draft = draft.copy(title = it) }, capitals = KeyboardCapitalization.Words, error = if (tried && draft.title.isBlank()) "Say which song it is." else "",
            help = if (draft.title.isBlank()) "" else if (song != null) "In your repertoire" else "Not in your repertoire, so Harpy can't match it to a set list",
        )
        LinkField("Link", draft.link, { draft = draft.copy(link = it) }, tried, help = if (tried && linkMissing) "Paste the link to the recording." else if (draft.file != null) "Optional, because the recording is in Harpy" else "")
        Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 2, help = "Such as the key, or what to listen for")
    }
}

/** Chooses which demos to send, and for a gig, who to. */
@Composable
private fun HarpyScope.SendDialog(gig: Gig?, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val players = gig?.let { data.playersAt(it.id) }.orEmpty().mapNotNull { player -> data.musician(player.musicianId)?.let { player to it } }
    val likely = gig?.let { data.demosAt(it).ready }.orEmpty().ifEmpty { data.demos }
    var demos by rememberDraft { likely.map { it.id } }
    var people by rememberDraft { players.filter { it.first.demosSentOn == null }.map { it.second.id } }
    FormDialog(
        "Send demos", save = "Choose an app", canSave = demos.isNotEmpty(), onClose = onClose,
        onSave = {
            val chosen = data.demos.filter { it.id in demos }
            val to = players.filter { it.second.id in people }
            scope.launch {
                val copies = DemoFiles.named(context, chosen.mapNotNull { demo -> demo.file?.let { demo.title to it } })
                context.shareFiles(copies, "audio/*", "Demos" + (gig?.let { " for ${data.titleOf(data.booking(it.bookingId)!!)}" } ?: ""), data.demoMessage(chosen, gig), to.map { it.second.email }.filter { it.isNotBlank() })
                // Harpy can't see whether it was sent, and it is easily put right on the gig's musicians.
                if (to.isNotEmpty()) write<Unit> { gigs().savePlayers(to.map { it.first.copy(demosSentOn = today) }) }
                onClose()
            }
        },
    ) {
        if (players.isNotEmpty()) {
            SectionTitle("Who to")
            players.forEach { (player, musician) ->
                TickRow(
                    musician.name, if (player.demosSentOn != null) "Sent ${player.demosSentOn.asRelativeDate(today)}" else musician.email.ifBlank { "No email address yet" }, musician.id in people,
                ) { people = if (it) people + musician.id else people - musician.id }
            }
        }
        SectionTitle("Which demos")
        data.demos.forEach { demo -> TickRow(demo.title, if (demo.file != null) "Recording" else "Link", demo.id in demos) { demos = if (it) demos + demo.id else demos - demo.id } }
    }
}
