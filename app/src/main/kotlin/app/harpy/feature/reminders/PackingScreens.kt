package app.harpy.feature.reminders

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.PackingItem
import app.harpy.data.Settings
import app.harpy.domain.asRelativeDate
import app.harpy.domain.timeBlock
import app.harpy.feature.music.moved
import app.harpy.feature.music.rememberReorderState
import app.harpy.feature.music.reorderHandle
import app.harpy.feature.music.reorderable
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.Screen
import app.harpy.ui.fieldColors
import app.harpy.ui.listPadding
import app.harpy.ui.strings

/** Checklist for one booking. */
@Composable
fun HarpyScope.PackingScreen(bookingId: Long) {
    val booking = data.booking(bookingId)
    val saved = data.packingFor(bookingId)
    // Follows the finger while an item is dragged; saved when it is dropped.
    var items by remember(saved) { mutableStateOf(saved) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val touch = LocalHapticFeedback.current

    fun move(from: Int, to: Int) { items = items.moved(from, to) }
    fun saveOrder() { val ids = items.map { it.id }; write { packing().reorder(ids) } }
    val reorder = rememberReorderState(
        // Not ::saveOrder, which counts as equal to the last one, so a second drag would save the first one's order.
        list, onDrop = { saveOrder() },
        onMove = { from, to, down ->
            val start = items.indexOfFirst { it.id == from }
            val end = items.indexOfFirst { it.id == to }
            if (down == (end > start)) move(start, end)
        },
    )

    fun tick(item: PackingItem, packed: Boolean) {
        val last = packed && items.all { it.packed || it.id == item.id }
        touch.performHapticFeedback(if (last) HapticFeedbackType.Confirm else if (packed) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        write { packing().setPacked(item.id, packed) }
    }

    Screen(
        "Packing list", ::back,
        actions = { if (saved.isNotEmpty()) TextButton(onClick = { editing = !editing }) { Text(if (editing) "Done" else "Edit list") } },
    ) { padding ->
        // An old notification can lead to a booking that has since been deleted.
        if (booking == null) return@Screen
        val missing = data.usualItemsMissing(bookingId)
        val played = booking.timeBlock().start < LeaveAlerts.minutesNow()
        LazyColumn(
            Modifier.consumeWindowInsets(padding).imePadding(), state = list,
            contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(if (editing) 8.dp else 6.dp),
        ) {
            item(key = "summary") { PackingSummary(booking, items) }
            if (items.isEmpty()) item(key = "empty") {
                EmptyState(
                    "Nothing on this list yet", "Add what you need for this booking, or start with your usual list.",
                    "Use my usual list".takeIf { missing.isNotEmpty() },
                ) { write { packing().add(bookingId, missing) } }
            }
            itemsIndexed(items, key = { _, item -> item.id }) { i, item ->
                if (editing) {
                    val actions = listOfNotNull(
                        if (i > 0) CustomAccessibilityAction("Move up") { move(i, i - 1); saveOrder(); true } else null,
                        if (i < items.lastIndex) CustomAccessibilityAction("Move down") { move(i, i + 1); saveOrder(); true } else null,
                    )
                    EditableItem(
                        item, reorderable(reorder, item.id).semantics { customActions = actions }, Modifier.reorderHandle(reorder, item.id),
                        lifted = reorder.dragged == item.id,
                    ) { delete("Packing, ${item.label}") { packing().delete(item) } }
                } else PackableItem(item, Modifier.animateItem()) { tick(item, it) }
            }
            item(key = "add") { AddItem { label -> write { packing().add(bookingId, listOf(label)) } } }
            if (editing && items.isNotEmpty()) item(key = "usual") {
                Column {
                    if (missing.isNotEmpty()) {
                        TextButton(onClick = { write { packing().add(bookingId, missing) } }) { Text("Add ${missing.size} missing from my usual list") }
                    }
                    if (items.map { it.label } != usualItems(data.settings)) TextButton(onClick = { asking = true }) { Text("Make this my usual list") }
                    Text(
                        "Changes here are for this booking only.", Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (items.any { it.packed }) item(key = "untick") {
                TextButton(onClick = { write { packing().untickAll(bookingId) } }) { Text(if (played) "Tick it all off again for the trip home" else "Untick everything") }
            }
        }
    }

    if (asking) {
        ConfirmDialog(
            "Make this your usual list?", "New bookings will start with these ${items.size} items in place of your usual list. Lists you already have won't change.",
            confirm = "Make usual", onDismiss = { asking = false },
            onConfirm = {
                asking = false
                val template = items.joinToString("\n") { it.label }
                write { settings().update((settings().get() ?: Settings()).copy(packingTemplate = template)) }
            },
        )
    }
}

@Composable
private fun HarpyScope.PackingSummary(booking: Booking, items: List<PackingItem>) = Panel(Modifier.padding(bottom = 6.dp)) {
    val packed = items.count { it.packed }
    val progress = PackingProgress(packed, items.size)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(data.titleOf(booking), style = MaterialTheme.typography.titleMedium)
            Text(
                if (booking.date < today) booking.date.asRelativeDate(today) else booking.departure(today),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(progress.isDone, enter = scaleIn() + fadeIn()) { Icon(Icons.Filled.CheckCircle, null, Modifier.size(40.dp), tint = MaterialTheme.strings.good) }
    }
    if (items.isNotEmpty()) {
        val color by animateColorAsState(if (progress.isDone) MaterialTheme.strings.good else MaterialTheme.colorScheme.primary, label = "done")
        val fraction by animateFloatAsState(packed.toFloat() / items.size, label = "packed")
        Text(progress.text, style = MaterialTheme.typography.titleSmall, color = color)
        LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth(), color = color, drawStopIndicator = {})
    }
}

@Composable
private fun ItemCard(modifier: Modifier, lifted: Boolean = false, content: @Composable () -> Unit) = Card(
    modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
    colors = CardDefaults.cardColors(containerColor = if (lifted) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow),
    elevation = CardDefaults.cardElevation(if (lifted) 6.dp else 0.dp),
) { content() }

/** The whole row is the target, because it gets ticked with an arm around a harp. */
@Composable
private fun PackableItem(item: PackingItem, modifier: Modifier, onChange: (Boolean) -> Unit) = ItemCard(modifier) {
    Row(
        Modifier.fillMaxWidth().toggleable(item.packed, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val color by animateColorAsState(if (item.packed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, label = "item")
        Checkbox(item.packed, onCheckedChange = null)
        Text(item.label, style = MaterialTheme.typography.bodyLarge, color = color, textDecoration = if (item.packed) TextDecoration.LineThrough else null)
    }
}

@Composable
private fun EditableItem(item: PackingItem, modifier: Modifier, handle: Modifier, lifted: Boolean, onRemove: () -> Unit) = ItemCard(modifier, lifted) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(handle.size(48.dp), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.DragHandle, "Drag to reorder", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(item.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, "Remove ${item.label}") }
    }
}

/** Stays open after each item, so several can be added in a row. */
@Composable
private fun AddItem(onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    fun add() {
        if (text.isBlank()) return
        onAdd(text.trim())
        text = ""
    }
    TextField(
        text, { text = it }, Modifier.fillMaxWidth().padding(top = 6.dp), label = { Text("Add an item") }, singleLine = true, colors = fieldColors(),
        trailingIcon = { if (text.isNotBlank()) IconButton(onClick = ::add) { Icon(Icons.Filled.Add, "Add") } },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
    )
}
