package app.harpy.feature.music

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Lets rows of a LazyColumn be dragged into a new order. Rows that can move have a Long key;
 * anything else in the column, such as a heading, stays where it is.
 *
 * [onMove] says which row to move to which row's place, and whether that is further down. The
 * finger can move again before the list is laid out, so ignore a move that has already been made.
 */
class ReorderState(
    private val list: LazyListState,
    private val scope: CoroutineScope,
    private val onMove: (from: Long, to: Long, down: Boolean) -> Unit,
    private val onDrop: () -> Unit,
) {
    var dragged by mutableStateOf<Long?>(null)
        private set
    private var startOffset = 0
    private var distance by mutableFloatStateOf(0f)
    private var scrolling: Job? = null

    private fun row(key: Any?): LazyListItemInfo? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    /** How far the dragged row is drawn from its place in the list, so it stays under the finger. */
    val shift: Float get() = row(dragged)?.let { startOffset + distance - it.offset } ?: 0f

    fun start(key: Long) {
        startOffset = row(key)?.offset ?: return
        distance = 0f
        dragged = key
    }

    fun drag(delta: Float) {
        distance += delta
        makeRoom()
        if (scrolling?.isActive != true) scrolling = scope.launch { scrollAtEdges() }
    }

    fun drop() {
        if (dragged == null) return
        dragged = null
        distance = 0f
        onDrop()
    }

    /** Moves the dragged row past every row whose middle it has reached. */
    private fun makeRoom() {
        val row = row(dragged) ?: return
        val top = startOffset + distance
        val others = list.layoutInfo.visibleItemsInfo.filter { it.key is Long }
        val below = others.lastOrNull { it.index > row.index && top + row.size > it.offset + it.size / 2f }
        val over = below ?: others.firstOrNull { it.index < row.index && top < it.offset + it.size / 2f } ?: return
        // The list holds its place by its first row, which would otherwise carry the view along with it.
        if (row.index == list.firstVisibleItemIndex || over.index == list.firstVisibleItemIndex) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        onMove(row.key as Long, over.key as Long, below != null)
    }

    /** Keeps scrolling while the row is held past the top or bottom, faster the further it is. */
    private suspend fun scrollAtEdges() {
        while (true) {
            val row = row(dragged) ?: return
            val top = startOffset + distance
            val end = list.layoutInfo.viewportEndOffset - list.layoutInfo.afterContentPadding
            val past = if (top < 0) top else (top + row.size - end).coerceAtLeast(0f)
            if (past == 0f) return
            withFrameNanos {}
            if (list.scrollBy((past / 8).coerceIn(-24f, 24f)) == 0f) return
            makeRoom()
        }
    }
}

@Composable
fun rememberReorderState(list: LazyListState, onMove: (from: Long, to: Long, down: Boolean) -> Unit, onDrop: () -> Unit): ReorderState {
    val scope = rememberCoroutineScope()
    val move by rememberUpdatedState(onMove)
    val drop by rememberUpdatedState(onDrop)
    return remember(list) { ReorderState(list, scope, { from, to, down -> move(from, to, down) }, { drop() }) }
}

/** For the row itself: follows the finger while dragged, and slides aside for others. */
fun LazyItemScope.reorderable(state: ReorderState, key: Long): Modifier =
    if (state.dragged == key) Modifier.zIndex(1f).graphicsLayer { translationY = state.shift } else Modifier.animateItem()

/** For the handle inside the row. */
fun Modifier.reorderHandle(state: ReorderState, key: Long): Modifier = pointerInput(state, key) {
    detectVerticalDragGestures(onDragStart = { state.start(key) }, onDragEnd = { state.drop() }, onDragCancel = { state.drop() }) { change, amount ->
        change.consume()
        state.drag(amount)
    }
}

/** This list with the item at [from] moved to [to]. */
fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    if (from !in indices || to !in indices) this else toMutableList().apply { add(to, removeAt(from)) }
