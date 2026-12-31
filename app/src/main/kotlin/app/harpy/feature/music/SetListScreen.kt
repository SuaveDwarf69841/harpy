package app.harpy.feature.music

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.SetListItem
import app.harpy.data.Song
import app.harpy.data.genreNames
import app.harpy.domain.asDuration
import app.harpy.domain.asRelativeDate
import app.harpy.domain.blockTime
import app.harpy.domain.timeBlock
import app.harpy.platform.shareText
import app.harpy.ui.BOTTOM_BAR
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.listPadding
import app.harpy.ui.sideMargin
import app.harpy.ui.strings

/** What will be played at one booking, in order, with the client's requests. */
@Composable
fun HarpyScope.SetListScreen(bookingId: Long) {
    val booking = data.booking(bookingId) ?: return
    var picking by rememberSaveable { mutableStateOf(false) }
    /** The item whose form is open. Null is none; 0 is a new request. */
    var openItem by rememberSaveable { mutableStateOf<Long?>(null) }
    // Kept here so the list is where it was after a form closes.
    val listState = rememberLazyListState()

    val item = when (val id = openItem) {
        null -> null
        0L -> SetListItem(bookingId = bookingId, title = "", requestedByClient = true)
        else -> data.setListFor(bookingId).firstOrNull { it.id == id }
    }
    if (picking) {
        SongPicker(
            bookingId, onSet = data.setListFor(bookingId).mapNotNull { it.songId }.toSet(),
            onDone = { songs ->
                picking = false
                write { music().addItems(bookingId, songs.map { SetListItem(bookingId = bookingId, songId = it.id, title = it.title) }) }
            },
            onCancel = { picking = false },
        )
    } else if (item != null) {
        SetListItemForm(booking, item, onClose = { openItem = null })
    } else {
        SetList(booking, listState, onPick = { picking = true }, onOpen = { openItem = it })
    }
}

@Composable
private fun HarpyScope.SetList(booking: Booking, listState: LazyListState, onPick: () -> Unit, onOpen: (Long) -> Unit) {
    val context = LocalContext.current
    val saved = data.setListFor(booking.id)
    // Follows the finger while a row is dragged; saved when it is dropped.
    var items by remember(saved) { mutableStateOf(saved) }
    var copying by rememberSaveable { mutableStateOf(false) }

    fun move(from: Int, to: Int) { items = items.moved(from, to) }
    fun saveOrder() { val ids = items.map { it.id }; write { music().reorder(ids) } }

    val reorder = rememberReorderState(
        // Not ::saveOrder, which counts as equal to the last one, so a second drag would save the first one's order.
        listState, onDrop = { saveOrder() },
        onMove = { from, to, down ->
            val start = items.indexOfFirst { it.id == from }
            val end = items.indexOfFirst { it.id == to }
            if (down == (end > start)) move(start, end)
        },
    )

    Screen(
        "Set list", ::back,
        actions = {
            if (saved.isNotEmpty()) {
                IconButton(onClick = { context.shareText(data.setListText(booking), "Set list for ${data.titleOf(booking)}") }) {
                    Icon(Icons.Outlined.Share, "Share set list")
                }
            }
        },
        bottomBar = { AddBar(onPick = { if (data.songs.isEmpty()) go(Routes.editSong(bookingId = booking.id)) else onPick() }, onRequest = { onOpen(0) }) },
    ) { padding ->
        LazyColumn(state = listState, contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "booking") { BookingSummary(booking) }
            if (items.isEmpty()) {
                item(key = "empty") {
                    val canCopy = data.setListsToCopy(booking.id).isNotEmpty()
                    EmptyState(
                        "Nothing on the set list yet",
                        "Add songs from your repertoire, or what the client has asked for.",
                        if (canCopy) "Copy another set list" else null,
                    ) { copying = true }
                }
            }
            itemsIndexed(items, key = { _, item -> item.id }) { i, item ->
                val actions = listOfNotNull(
                    if (i > 0) CustomAccessibilityAction("Move up") { move(i, i - 1); saveOrder(); true } else null,
                    if (i < items.lastIndex) CustomAccessibilityAction("Move down") { move(i, i + 1); saveOrder(); true } else null,
                )
                ItemRow(
                    i + 1, item, data.song(item.songId), actions, reorderable(reorder, item.id),
                    lifted = reorder.dragged == item.id, handle = Modifier.reorderHandle(reorder, item.id), onClick = { onOpen(item.id) },
                )
            }
        }
    }

    if (copying) CopyDialog(booking, onClose = { copying = false })
}

@Composable
private fun AddBar(onPick: () -> Unit, onRequest: () -> Unit) {
    val request: @Composable (Modifier) -> Unit = { OutlinedButton(onRequest, it.heightIn(min = 52.dp)) { Text("Client request") } }
    val add: @Composable (Modifier) -> Unit = { Button(onPick, it.heightIn(min = 52.dp)) { Text("Add songs") } }
    Surface(Modifier.testTag(BOTTOM_BAR), color = MaterialTheme.colorScheme.surfaceContainer) {
        val around = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = sideMargin(), vertical = 10.dp)
        // Large text or a small phone leaves no room for two labels side by side.
        if (LocalWindowInfo.current.containerDpSize.width / LocalDensity.current.fontScale < 340.dp) {
            Column(around, verticalArrangement = Arrangement.spacedBy(8.dp)) { add(Modifier.fillMaxWidth()); request(Modifier.fillMaxWidth()) }
        } else {
            Row(around, horizontalArrangement = Arrangement.spacedBy(12.dp)) { request(Modifier.weight(1f)); add(Modifier.weight(1f)) }
        }
    }
}

/** Which booking this is, and whether there is enough music to fill it. */
@Composable
private fun HarpyScope.BookingSummary(booking: Booking) {
    val totals = data.setListTotals(booking.id)
    val block = booking.timeBlock()
    Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        ListRow(
            data.titleOf(booking), detail = "Play ${block.start.blockTime()} to ${block.end.blockTime()}" + if (booking.genreNames.isEmpty()) "" else "\nGenre requested: ${booking.genreNames}",
            trailing = booking.date.asRelativeDate(today),
            string = MaterialTheme.strings.of(booking.type), onClick = { go(Routes.booking(booking.id)) },
        )
        if (totals.songs > 0) Panel {
            FactRow("Music so far", if (totals.minutes == 0) songCount(totals.songs) else "${songCount(totals.songs)}, ${totals.minutes.asDuration()}")
            FactRow("Booked to play", booking.playingMinutes().asDuration())
            if (totals.withoutLength > 0) {
                Text(
                    if (totals.withoutLength == 1) "1 song has no length, so it isn't counted in the time." else "${totals.withoutLength} songs have no length, so they aren't counted in the time.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(onClick = { go(Routes.playSetList(booking.id)) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Open the music stand", textAlign = TextAlign.Center) }
            val ready = data.songsWithSheets(booking.id)
            Text(
                if (ready == 0) "None of these songs have sheet music yet. The stand shows their names and playing notes."
                else "Sheet music for $ready of ${totals.songs}, one after another.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ItemRow(
    number: Int, item: SetListItem, song: Song?, actions: List<CustomAccessibilityAction>, modifier: Modifier, lifted: Boolean, handle: Modifier, onClick: () -> Unit,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = if (lifted) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            Modifier.clickable(onClickLabel = "Change", onClick = onClick).semantics { customActions = actions }.padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$number", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.titleSmall, color = quiet)
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                val facts = listOf(
                    item.moment, if (item.requestedByClient) "Client request" else "", song?.minutes?.takeIf { it > 0 }?.asDuration().orEmpty(),
                ).filter { it.isNotBlank() }
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = quiet)
                if (song == null) {
                    Text("Not in your repertoire", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.strings.warning)
                } else if (song.notes.isNotBlank()) {
                    Text(song.notes, style = MaterialTheme.typography.bodySmall, color = quiet)
                }
            }
            Box(handle.size(48.dp), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.DragHandle, "Drag to reorder", tint = quiet) }
        }
    }
}
