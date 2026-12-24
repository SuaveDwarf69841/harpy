package app.harpy.feature.music

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.harpy.platform.SheetFiles
import app.harpy.platform.SheetPage
import app.harpy.platform.SheetPages
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.LimitTextSize
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.strings
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json

/** One song, full screen. */
@Composable
fun HarpyScope.PlaySongScreen(id: Long) {
    val song = data.song(id) ?: return
    MusicStand(data.piecesFor(song), startPiece = 0)
}

/** A booking's whole set list, one song after another, starting at [itemId] if it is given. */
@Composable
fun HarpyScope.PlaySetListScreen(bookingId: Long, itemId: Long?) {
    if (data.booking(bookingId) == null) return
    val items = data.setListFor(bookingId)
    if (items.isEmpty()) {
        Screen("Music stand", ::back) { padding -> Box(Modifier.padding(padding)) { EmptyState("Nothing on the set list yet", "Add songs to it, then open the music stand again.") } }
        return
    }
    MusicStand(data.piecesForSetList(bookingId), startPiece = items.indexOfFirst { it.id == itemId }.coerceAtLeast(0))
}

/** A page once it has been drawn. No [page] means that the file couldn't be opened. */
private class Loaded(val page: SheetPage?)

@Composable
private fun HarpyScope.MusicStand(pieces: List<StandPiece>, startPiece: Int) {
    val context = LocalContext.current.applicationContext
    val pages = remember(pieces) { pieces.pages() }
    var at by rememberSaveable { mutableIntStateOf(pages.indexOfFirst { it.piece == startPiece }) }
    var part by rememberSaveable { mutableIntStateOf(0) }
    var controls by rememberSaveable { mutableStateOf(true) }
    /** Null when the pencil is away. */
    var pencil by rememberSaveable { mutableStateOf<Tool?>(null) }
    var options by remember { mutableStateOf(loadStandOptions(context)) }
    val marks = remember { mutableStateMapOf<String, List<Mark>>() }
    var topBar by remember { mutableIntStateOf(0) }
    var bottomBar by remember { mutableIntStateOf(0) }
    var comingBar by remember { mutableIntStateOf(0) }

    // The controls cover some of the first page, so they leave by themselves unless they are being used.
    var using by rememberSaveable { mutableStateOf(false) }
    val showFor = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(CONTROLS_MILLIS, containsControls = true) ?: CONTROLS_MILLIS
    LaunchedEffect(Unit) {
        delay(showFor)
        if (!using) controls = false
    }

    // Sheet music may have been removed since.
    val index = at.coerceIn(pages.indices)
    val current = pages[index]
    val piece = pieces[current.piece]

    StageMode()
    val paper = if (options.darkPaper) Color.Black else Color.White
    val ink = if (options.darkPaper) Color(0xFFECECEC) else Color(0xFF17212B)

    BoxWithConstraints(Modifier.fillMaxSize().keepScreenOn().background(paper).windowInsetsPadding(WindowInsets.displayCutout)) {
        val view = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        // On its side, a phone is too short for a whole page to be readable.
        val fillWidth = view.width > view.height
        val loaded = rememberPages(pages, index, view, fillWidth, options.trimMargins)
        LoadMarks(marks, listOfNotNull(current, pages.getOrNull(index + 1)))

        val page = loaded[index]?.page
        val nextPage = pages.getOrNull(index + 1)?.takeIf { it.piece == current.piece && it.sheet != null }
        val halfTurn = options.halfPageTurns && !fillWidth && pencil == null && nextPage != null
        // Whatever has to stay on screen goes beside the music, never over it.
        val coming = pieces.getOrNull(current.piece + 1)?.takeIf { pages[index + 1].piece != current.piece }
        val above = if (pencil != null) topBar else 0
        val below = if (pencil != null) bottomBar else if (coming != null) comingBar else 0
        val paperHeight = view.height - above - below
        val pageHeight = page?.heightAt(view.width) ?: 0f
        val parts = when {
            fillWidth && page != null -> partsOf(pageHeight, paperHeight)
            halfTurn -> 2
            else -> 1
        }
        val shownPart = part.coerceAtMost(parts - 1)
        KeepPlace(paperHeight.takeIf { fillWidth && page != null }) { before -> part = partAt(partOffset(part, pageHeight, before), pageHeight, paperHeight) }

        fun turn(forward: Boolean, keepControls: Boolean = false) {
            val from = Place(index, part)
            val to = if (forward) from.next(parts, pages.size) else from.previous(parts)
            at = to.page
            part = to.part
            // Nothing left to turn to, so show where we are.
            using = using || keepControls
            controls = keepControls || (to.page == index && minOf(to.part, parts - 1) == shownPart)
        }

        // Not ::turn, which counts as equal to the last page's, so the pedals would keep turning from there.
        TurnWithKeys({ turn(it) }, Modifier.fillMaxSize()) {
            if (current.sheet != null) Box(Modifier.fillMaxSize().padding(top = above.px(), bottom = below.px())) {
                val key = markKey(current)
                Paper(
                    PaperPage(page, marks[key].orEmpty()),
                    if (halfTurn && shownPart == 1) PaperPage(loaded[index + 1]?.page, marks[markKey(pages[index + 1])].orEmpty()) else null,
                    fillWidth, shownPart, options.darkPaper, pencil,
                    onMarks = { changed ->
                        marks[key] = changed
                        keepFile { SheetFiles.saveMarks(context, current.sheet.file, current.page, changed.asText()) }
                    },
                )
                if (loaded[index] != null && page == null) {
                    Text("This page can't be opened. Try adding the file again.", Modifier.align(Alignment.Center).padding(32.dp), color = ink, textAlign = TextAlign.Center)
                }
            }
            if (pencil == null) TapZones(onTurn = { turn(it) }, onControls = { controls = !controls; using = true })
            if (current.sheet == null) {
                TitleCard(
                    piece, number = if (pieces.size > 1) "${current.piece + 1} of ${pieces.size}" else "", ink,
                    onAdd = piece.song?.let { song -> { go(Routes.song(song.id)) } }, Modifier.align(Alignment.Center),
                )
            }
            if (coming != null && pencil == null) ComingUp(coming, Modifier.align(Alignment.BottomCenter).onSizeChanged { comingBar = it.height })
            if (controls || pencil != null) {
                StandControls(
                    pieces, current.piece, where = pages.whereIs(index), options, pencil,
                    canUndo = !marks[markKey(current)].isNullOrEmpty(), canWrite = page != null,
                    onUse = { using = true }, onClose = ::back, onPiece = { chosen -> at = pages.indexOfFirst { it.piece == chosen }; part = 0 },
                    onOptions = { options = it; saveStandOptions(context, it) },
                    onPencil = { pencil = it; if (it == null) controls = false },
                    onUndo = {
                        val sheet = current.sheet ?: return@StandControls
                        val fewer = marks[markKey(current)].orEmpty().dropLast(1)
                        marks[markKey(current)] = fewer
                        keepFile { SheetFiles.saveMarks(context, sheet.file, current.page, fewer.asText()) }
                    },
                    onTurn = { turn(it, keepControls = true) }, onHeights = { top, bottom -> topBar = top; bottomBar = bottom },
                )
            }
        }
    }
}

private fun markKey(page: StandPage) = "${page.sheet?.file}.${page.page}"

/** "Page 2 of 5" within the song, or nothing for a title card. */
private fun List<StandPage>.whereIs(index: Int): String {
    val current = this[index]
    if (current.sheet == null) return ""
    val own = indices.filter { this[it].piece == current.piece }
    return "Page ${own.indexOf(index) + 1} of ${own.size}"
}

@Composable
private fun Int.px(): Dp = with(LocalDensity.current) { toDp() }

/** Tells [onChange] the old height when [height] changes, so the player can be kept at the same line of music. */
@Composable
private fun KeepPlace(height: Float?, onChange: (before: Float) -> Unit) {
    var before by remember { mutableStateOf(height) }
    LaunchedEffect(height) {
        val old = before
        if (old != null && height != null && old != height) onChange(old)
        if (height != null) before = height
    }
}

private fun SheetPage.heightAt(width: Float) = width * picture.height / picture.width

/** Draws the page at [index] first, then the ones either side, so a turn is instant. Lets go of the rest. */
@Composable
private fun rememberPages(pages: List<StandPage>, index: Int, view: Size, fillWidth: Boolean, trim: Boolean): SnapshotStateMap<Int, Loaded> {
    val context = LocalContext.current.applicationContext
    val reader = remember { SheetPages(context) }
    DisposableEffect(reader) { onDispose { reader.close() } }
    val loaded = remember(pages, view, trim) { mutableStateMapOf<Int, Loaded>() }
    LaunchedEffect(loaded, index) {
        val near = listOf(index, index + 1, index - 1).filter { pages.getOrNull(it)?.sheet != null }
        loaded.keys.filter { it !in near }.forEach { loaded.remove(it) }
        near.filter { it !in loaded }.forEach { i ->
            val sheet = pages[i].sheet!!
            loaded[i] = Loaded(reader.load(sheet.file, pages[i].page, view.width.toInt(), if (fillWidth) ANY_HEIGHT else view.height.toInt(), trim))
        }
    }
    return loaded
}

private const val ANY_HEIGHT = 1_000_000
private const val CONTROLS_MILLIS = 6_000L

@Composable
private fun LoadMarks(marks: SnapshotStateMap<String, List<Mark>>, pages: List<StandPage>) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(pages) {
        pages.forEach { page ->
            val sheet = page.sheet ?: return@forEach
            val key = markKey(page)
            if (key !in marks) {
                val saved = readMarks(SheetFiles.loadMarks(context, sheet.file, page.page))
                // Something may have been written while this was loading.
                if (key !in marks) marks[key] = saved
            }
        }
    }
}

/** Hides the clock and the navigation bar. A swipe from the edge brings them back for a moment. */
@Composable
private fun StageMode() {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window, view) {
        val bars = WindowCompat.getInsetsController(window, view)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/**
 * Bluetooth page-turn pedals act as keyboards. Between them, their modes send Page Up and Page Down,
 * the arrow keys, or Space and Enter, with the right-hand pedal turning forwards in each.
 */
internal fun turnFor(key: Key): Boolean? = when (key) {
    Key.PageDown, Key.DirectionDown, Key.DirectionRight, Key.Enter, Key.NumPadEnter -> true
    Key.PageUp, Key.DirectionUp, Key.DirectionLeft, Key.Spacebar -> false
    else -> null
}

@Composable
private fun TurnWithKeys(onTurn: (Boolean) -> Unit, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    val focus = remember { FocusRequester() }
    val turn by rememberUpdatedState(onTurn)
    fun onKey(event: KeyEvent): Boolean {
        val forward = turnFor(event.key) ?: return false
        // A pedal held down repeats, and must still turn only one page.
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) turn(forward)
        return true
    }
    // Keys only arrive while something in here has the focus. A button that had it may go away.
    var focused by remember { mutableStateOf(false) }
    Box(modifier.onPreviewKeyEvent(::onKey).focusRequester(focus).onFocusChanged { focused = it.hasFocus }.focusable(), content = content)
    LaunchedEffect(focused) { if (!focused) focus.requestFocus() }
}

/** Most of the screen turns forwards, so it can be hit without looking. */
@Composable
private fun TapZones(onTurn: (Boolean) -> Unit, onControls: () -> Unit) {
    val turn by rememberUpdatedState(onTurn)
    Column(
        Modifier.fillMaxSize().pointerInput(Unit) {
            var moved = Offset.Zero
            detectDragGestures(
                onDragStart = { moved = Offset.Zero },
                onDragEnd = {
                    val along = if (abs(moved.x) > abs(moved.y)) moved.x else moved.y
                    if (abs(along) > 40.dp.toPx()) turn(along < 0)
                },
            ) { change, amount -> change.consume(); moved += amount }
        },
    ) {
        Zone("Show or hide the controls", Modifier.fillMaxWidth().weight(0.16f), onControls)
        Row(Modifier.fillMaxWidth().weight(0.84f)) {
            Zone("Previous page", Modifier.fillMaxHeight().weight(0.3f)) { turn(false) }
            Zone("Next page", Modifier.fillMaxHeight().weight(0.7f)) { turn(true) }
        }
    }
}

@Composable
private fun Zone(label: String, modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.clickable(interactionSource = null, indication = null, onClick = onClick).semantics { contentDescription = label })

/** Stands in for sheet music, with what is worth knowing before playing the piece from memory. */
@Composable
private fun TitleCard(piece: StandPiece, number: String, ink: Color, onAdd: (() -> Unit)?, modifier: Modifier) = LimitTextSize(1.3f) {
    Column(modifier.padding(32.dp).widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val quiet = ink.copy(alpha = 0.7f)
        val above = listOf(number, piece.moment).filter { it.isNotBlank() }.joinToString(" · ")
        if (above.isNotEmpty()) Text(above, style = MaterialTheme.typography.titleMedium, color = quiet)
        Text(piece.title, style = MaterialTheme.typography.displaySmall, color = ink, textAlign = TextAlign.Center)
        if (!piece.song?.composer.isNullOrBlank()) Text(piece.song.composer, style = MaterialTheme.typography.titleLarge, color = quiet, textAlign = TextAlign.Center)
        if (!piece.song?.notes.isNullOrBlank()) Text(piece.song.notes, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall, color = ink, textAlign = TextAlign.Center)
        if (onAdd != null) OutlinedButton(
            onAdd, Modifier.padding(top = 20.dp), border = BorderStroke(1.dp, quiet), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink),
        ) { Text("Add sheet music") }
    }
}

/** Under a song's last page: what comes next, and any levers or pedals to set for it. */
@Composable
private fun ComingUp(next: StandPiece, modifier: Modifier) = LimitTextSize(1.3f) {
    val colors = MaterialTheme.strings
    Surface(modifier.fillMaxWidth(), color = colors.hero) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("Next: ${next.title}", style = MaterialTheme.typography.titleMedium, color = colors.onHero, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!next.song?.notes.isNullOrBlank()) {
                Text(next.song.notes, style = MaterialTheme.typography.bodyLarge, color = colors.onHeroQuiet, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private const val PREFERENCES = "music_stand"

private fun loadStandOptions(context: Context): StandOptions = try {
    context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString("options", null)?.let { Json.decodeFromString(it) } ?: StandOptions()
} catch (_: IllegalArgumentException) {
    StandOptions()
}

private fun saveStandOptions(context: Context, options: StandOptions) =
    context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putString("options", Json.encodeToString(options)) }
