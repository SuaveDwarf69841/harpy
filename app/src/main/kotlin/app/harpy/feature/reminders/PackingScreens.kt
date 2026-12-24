package app.harpy.feature.reminders

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.PackingItem
import app.harpy.domain.asRelativeDate
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.strings

/** Checklist for one booking. */
@Composable
fun HarpyScope.PackingScreen(bookingId: Long) {
    val booking = data.booking(bookingId)
    val items = data.packingFor(bookingId)
    var editing by rememberSaveable { mutableStateOf(false) }
    Screen(
        "Packing list", ::back,
        actions = { if (items.isNotEmpty()) TextButton(onClick = { editing = !editing }) { Text(if (editing) "Done" else "Edit list") } },
    ) { padding ->
        // An old notification can lead to a booking that has since been deleted.
        if (booking == null) return@Screen
        val missing = data.usualItemsMissing(bookingId)
        ScrollBody(padding) {
            PackingSummary(booking, items)
            if (items.isEmpty()) {
                EmptyState(
                    "Nothing on this list yet", "Add what you need for this booking, or start with your usual list.",
                    "Use my usual list".takeIf { missing.isNotEmpty() },
                ) { write { packing().add(bookingId, missing) } }
            } else {
                Card(
                    Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        items.forEach { item ->
                            if (editing) RemovableItem(item) { write { packing().delete(item) } }
                            else PackableItem(item) { packed -> write { packing().setPacked(item.id, packed) } }
                        }
                    }
                }
            }
            AddItem { label -> write { packing().add(bookingId, listOf(label)) } }
            if (editing && items.isNotEmpty()) {
                if (missing.isNotEmpty()) {
                    TextButton(onClick = { write { packing().add(bookingId, missing) } }) { Text("Add ${missing.size} missing from my usual list") }
                }
                Text(
                    "Changes here are for this booking only. Your usual list is in Settings.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (items.any { it.packed }) {
                TextButton(onClick = { write { packing().untickAll(bookingId) } }) { Text("Untick everything") }
            }
        }
    }
}

@Composable
private fun HarpyScope.PackingSummary(booking: Booking, items: List<PackingItem>) = Panel {
    Column {
        Text(data.titleOf(booking), style = MaterialTheme.typography.titleMedium)
        Text(
            if (booking.date < today) booking.date.asRelativeDate(today) else booking.departure(today),
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (items.isNotEmpty()) {
        val progress = data.packingProgress(booking.id)
        val color = if (progress.isDone) MaterialTheme.strings.good else MaterialTheme.colorScheme.primary
        val fraction by animateFloatAsState(progress.packed.toFloat() / progress.total, label = "packed")
        Text(progress.text, style = MaterialTheme.typography.titleSmall, color = color)
        LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth(), color = color, drawStopIndicator = {})
    }
}

/** The whole row is the target, because it gets ticked with an arm around a harp. */
@Composable
private fun PackableItem(item: PackingItem, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(item.packed, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Checkbox(item.packed, onCheckedChange = null)
        Text(
            item.label, style = MaterialTheme.typography.bodyLarge,
            color = if (item.packed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            textDecoration = if (item.packed) TextDecoration.LineThrough else null,
        )
    }
}

@Composable
private fun RemovableItem(item: PackingItem, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
    OutlinedTextField(
        text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Add an item") }, singleLine = true,
        trailingIcon = { if (text.isNotBlank()) IconButton(onClick = ::add) { Icon(Icons.Filled.Add, "Add") } },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
    )
}
