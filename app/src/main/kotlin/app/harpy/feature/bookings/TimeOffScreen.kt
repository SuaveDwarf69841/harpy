package app.harpy.feature.bookings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harpy.data.TimeOff
import app.harpy.domain.asShortDate
import app.harpy.feature.invoices.asSentence
import app.harpy.feature.invoices.bookingCount
import app.harpy.feature.invoices.lessonCount
import app.harpy.feature.reminders.minuteNow
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.FirstFew
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings

/** Holidays and other days off, each with anything already booked in it. */
@Composable
fun HarpyScope.TimeOffScreen() {
    // 0 is a new one.
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var earlier by rememberSaveable { mutableStateOf(false) }
    val ahead = data.timeOff.ahead(today)
    val gone = (data.timeOff - ahead.toSet()).sortedByDescending { it.firstDay }
    Screen(
        "Time off", ::back,
        floatingAction = { ExtendedFloatingActionButton(onClick = { editing = 0 }, icon = { Icon(Icons.Filled.Add, "Add time off") }, text = { Text("Add time off") }) },
    ) { padding ->
        ScrollBody(padding) {
            if (ahead.isEmpty()) EmptyState("No time off coming up", "Add school holidays and other days you aren't working. Weekly lessons can then skip them, and a booking on one of those days will say so.")
            ahead.forEach { Off(it) { editing = it.id } }
            if (gone.isNotEmpty() && !earlier) TextButton(onClick = { earlier = true }) { Text("Show earlier time off") }
            if (earlier) gone.forEach { ListRow(it.name(), detail = it.days(), string = MaterialTheme.colorScheme.outline, onClick = { editing = it.id }) }
            Spacer(Modifier.height(64.dp))
        }
    }
    editing?.let { id ->
        val stored = data.timeOff.firstOrNull { it.id == id }
        if (id == 0L || stored != null) TimeOffDialog(stored) { editing = null }
    }
}

@Composable
private fun HarpyScope.Off(timeOff: TimeOff, onEdit: () -> Unit) {
    var cancelling by rememberSaveable { mutableStateOf(false) }
    val booked = data.bookingsIn(timeOff, today, minuteNow())
    val lessons = booked.lessons()
    val cancelled = data.canPutBack(timeOff, today, minuteNow())
    Panel(onClick = onEdit) {
        Text(timeOff.name(), Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium)
        Text(timeOff.days(), style = MaterialTheme.typography.bodyLarge)
        if (booked.isNotEmpty()) Text("${bookingCount(booked)} still in your calendar", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.strings.warning)
        if (lessons.isNotEmpty()) TextButton(onClick = { cancelling = true }, Modifier.align(Alignment.End)) { Text("Cancel ${if (lessons.size == 1) "the lesson" else "the ${lessons.size} lessons"}") }
        if (cancelled.isNotEmpty()) {
            Text("${if (cancelled.size == 1) "1 cancelled lesson" else "${cancelled.size} cancelled lessons"} that nobody has been told about", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { write<Unit> { putBackBookings(cancelled.map { it.id }) } }, Modifier.align(Alignment.End)) { Text("Put ${if (cancelled.size == 1) "it" else "them"} back") }
        }
    }
    FirstFew(booked, "Show all ${booked.size}") {
        ListRow(data.titleOf(it), detail = it.playingTimes(), trailing = it.date.asShortDate(today), string = MaterialTheme.strings.of(it.type), onClick = { go(Routes.booking(it.id)) })
    }
    val invoiced = data.stillInvoiced(timeOff, today)
    if (invoiced.isNotEmpty()) SectionTitle("Cancelled, but still on an invoice")
    FirstFew(invoiced, "Show all ${invoiced.size}") { (booking, invoices) ->
        ListRow(data.titleOf(booking), detail = "On ${invoices.map { it.number }.asSentence()}. Open it to settle that.", trailing = booking.date.asShortDate(today), string = MaterialTheme.colorScheme.outline, onClick = { go(Routes.booking(booking.id)) })
    }
    if (cancelling) ConfirmDialog(
        "Cancel ${lessonCount(lessons.size)}?",
        "They stay in your calendar, marked as cancelled. Harpy then writes a message for each client, for you to check and send. Any that are already on an invoice are then listed here, so that you can settle them.",
        "Cancel ${if (lessons.size == 1) "it" else "them"}", onDismiss = { cancelling = false }, dismiss = "Keep ${if (lessons.size == 1) "it" else "them"}",
        onConfirm = { cancelling = false; write<Unit> { cancelBookings(lessons.map { it.id }) } },
    )
}

/** Time off, stored or new. [start] is the day a new one begins with. */
@Composable
internal fun HarpyScope.TimeOffDialog(stored: TimeOff?, start: Long = today, onClose: () -> Unit) {
    val original by rememberDraft { stored ?: TimeOff(firstDay = start, lastDay = start) }
    var draft by rememberDraft { original }
    FormDialog(
        if (stored == null) "Add time off" else "Edit time off",
        onSave = {
            val saved = catchUp(original, draft, stored).let { it.copy(title = it.title.trim(), lastDay = maxOf(it.firstDay, it.lastDay)) }
            write<Unit> { bookings().save(saved) }
            onClose()
        },
        onClose = onClose,
        onDelete = if (stored == null) null else ({ delete("Time off, ${stored.days()}") { bookings().delete(stored) }; onClose() }),
    ) {
        Field("Name (optional)", draft.title, { draft = draft.copy(title = it) }, help = "Such as summer holidays")
        // Whichever is changed, the other follows, so that it can never end before it starts.
        DateField("First day", draft.firstDay, { draft = draft.copy(firstDay = it, lastDay = maxOf(it, draft.lastDay)) })
        DateField("Last day", draft.lastDay, { draft = draft.copy(lastDay = it, firstDay = minOf(it, draft.firstDay)) })
    }
}
