package app.harpy.feature.gigs

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.Gig
import app.harpy.data.GigPart
import app.harpy.data.GigTask
import app.harpy.data.GigTaskState
import app.harpy.data.kindName
import app.harpy.domain.asDuration
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.domain.isActive
import app.harpy.feature.music.setListSummary
import app.harpy.feature.reminders.packingProgress
import app.harpy.ui.ChoiceChips
import app.harpy.ui.DateField
import app.harpy.ui.Field
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.TimeField
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings
import app.harpy.ui.tempo

private enum class GigView(val label: String) { BEFORE("To do"), DAY("On the day"), DETAILS("Details") }

/** Where to go for the part of the gig that a task is about. */
private fun Gig.routeTo(part: GigPart): String? = when (part) {
    GigPart.NONE -> null
    GigPart.BOOKING -> Routes.booking(bookingId)
    GigPart.MUSICIANS -> Routes.gigMusicians(id)
    GigPart.SET_LIST -> Routes.setList(bookingId)
    GigPart.DEMOS -> Routes.demos(id)
    GigPart.SOUND -> Routes.gigSound(id)
    GigPart.PROMOTION -> Routes.gigCounts(id)
}

private val GigPart.words: String get() = when (this) {
    GigPart.NONE -> ""
    GigPart.BOOKING -> "the booking"
    GigPart.MUSICIANS -> "the musicians"
    GigPart.SET_LIST -> "the set list"
    GigPart.DEMOS -> "the demos"
    GigPart.SOUND -> "the sound gear"
    GigPart.PROMOTION -> "tickets and engagement"
}

/** One gig the harpist hosts: what to do and by when, the plan for the day, and everything it needs. */
@Composable
fun HarpyScope.GigScreen(id: Long) {
    val gig = data.gig(id) ?: return
    val booking = data.booking(gig.bookingId) ?: return
    // On the day itself, the day's plan is what matters.
    var view by rememberSaveable { mutableStateOf(if (booking.date == today) GigView.DAY else GigView.BEFORE) }
    /** The task whose form is open. 0 is a new one. */
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }

    Screen("Gig", ::back, actions = { IconButton(onClick = { go(Routes.editGig(id)) }) { Icon(Icons.Outlined.Edit, "Edit gig") } }) { padding ->
        ScrollBody(padding) {
            Column {
                Text(data.titleOf(booking), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(listOf(booking.date.asRelativeDate(today), daysAway(booking.date - today)).filter { it.isNotEmpty() }.joinToString(", "), style = MaterialTheme.typography.tempo, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (gig.kindName != data.titleOf(booking)) Text(gig.kindName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!booking.isActive) Text("This gig was called off.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
            }
            Progress(gig)
            ChoiceChips(view, GigView.entries, { it.label }, { view = it })
            when (view) {
                GigView.BEFORE -> BeforeTheDay(gig, booking) { editing = it }
                GigView.DAY -> OnTheDay(gig, booking) { editing = it }
                GigView.DETAILS -> Details(gig, booking)
            }
        }
    }
    editing?.let { task ->
        val stored = data.tasksFor(id).firstOrNull { it.id == task }
        if (task == 0L || stored != null) TaskDialog(gig, booking, stored, onTheDay = view == GigView.DAY) { editing = null }
    }
}

private fun daysAway(days: Long): String = when {
    days < 2 -> ""
    days < 21 -> "in $days days"
    else -> "in ${days / 7} weeks"
}

@Composable
private fun HarpyScope.Progress(gig: Gig) {
    val progress = data.gigProgress(gig.id)
    if (progress.total == 0) return
    val done = progress.done == progress.total
    val color by animateColorAsState(if (done) MaterialTheme.strings.good else MaterialTheme.colorScheme.primary, label = "done")
    val fraction by animateFloatAsState(progress.done.toFloat() / progress.total, label = "progress")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(progress.text, style = MaterialTheme.typography.titleSmall, color = color)
        LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth(), color = color, drawStopIndicator = {})
    }
}

/** The to-do list as a timeline: everything due by the same day is together, under how long before the gig that is. */
@Composable
private fun HarpyScope.BeforeTheDay(gig: Gig, booking: Booking, onOpen: (Long) -> Unit) {
    val timeline = data.timeline(gig)
    val fitting = data.fittingIn(gig, today)
    if (booking.isActive && fitting.isNotEmpty()) Panel {
        Text("Some of this should have been done by now.", style = MaterialTheme.typography.titleSmall)
        Text("Harpy can spread what is left over the time before the gig.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { write<Unit> { gigs().moveTasks(fitting) } }, Modifier.align(Alignment.End)) { Text("Fit it into the time left") }
    }
    if (timeline.isEmpty()) Text("Nothing to do before the day yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    timeline.forEach { due ->
        val left = due.tasks.count { it.state == GigTaskState.TO_DO }
        val late = booking.isActive && left > 0 && due.day < today
        SectionTitle(leadText(due.daysBefore)) {
            Text(
                if (left == 0) "Done" else if (late) "Was due ${due.day.asShortDate(today)}" else "By ${due.day.asRelativeDate(today).lowercaseDay()}",
                style = MaterialTheme.typography.bodyMedium, color = if (left == 0) MaterialTheme.strings.good else if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { due.tasks.forEach { TaskRow(gig, it) { onOpen(it.id) } } }
    }
    TextButton(onClick = { onOpen(0) }) { Text("Add something to do") }
}

private fun String.lowercaseDay() = if (this in listOf("Today", "Tomorrow", "Yesterday")) lowercase() else this

@Composable
private fun HarpyScope.TaskRow(gig: Gig, task: GigTask, time: String = "", length: String = "", timeColor: Color = Color.Unspecified, menu: @Composable () -> Unit = {}, onOpen: () -> Unit) {
    val touch = LocalHapticFeedback.current
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val settled = task.state != GigTaskState.TO_DO
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                task.state == GigTaskState.DONE, enabled = task.state != GigTaskState.NOT_NEEDED, modifier = Modifier.semantics { contentDescription = "Done: ${task.title}" },
                onCheckedChange = { done ->
                    touch.performHapticFeedback(if (done) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                    write<Unit> { gigs().setState(task.id, if (done) GigTaskState.DONE else GigTaskState.TO_DO) }
                },
            )
            Column(Modifier.weight(1f).clickable(onClickLabel = "Change", onClick = onOpen).heightIn(min = 52.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
                if (time.isNotEmpty()) Text(time, style = MaterialTheme.typography.titleSmall, color = timeColor)
                Text(task.title, style = MaterialTheme.typography.bodyLarge, color = if (settled) quiet else Color.Unspecified, textDecoration = if (settled) TextDecoration.LineThrough else null)
                val facts = listOf(if (task.state == GigTaskState.NOT_NEEDED) "Not needed" else "", length, task.who, task.notes).filter { it.isNotBlank() }
                if (facts.isNotEmpty()) Text(facts.joinToString("\n"), style = MaterialTheme.typography.bodyMedium, color = quiet)
            }
            gig.routeTo(task.part)?.let { route ->
                IconButton(onClick = { go(route) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Open ${task.part.words}", tint = MaterialTheme.colorScheme.primary) }
            }
            menu()
        }
    }
}

/** When to start each job so that everything is ready as the doors open. */
@Composable
private fun HarpyScope.OnTheDay(gig: Gig, booking: Booking, onOpen: (Long) -> Unit) {
    val ready = data.readyMinute(gig)
    val plan = data.dayPlan(gig)
    val spare = data.tasksFor(gig.id).filter { it.daysBefore == 0 && it.state == GigTaskState.NOT_NEEDED }
    // Only the ones that go wherever they fit can change places.
    val movable = plan.map { it.task }.filter { it.atMinute == null }.sortedBy { it.position }
    fun swap(task: GigTask, step: Int) {
        val other = movable.getOrNull(movable.indexOfFirst { it.id == task.id } + step) ?: return
        val ids = data.tasksFor(gig.id).map { if (it.id == task.id) other.id else if (it.id == other.id) task.id else it.id }
        write<Unit> { gigs().reorder(ids) }
    }

    if (plan.isEmpty()) Text("Nothing planned for the day yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    else Text(
        "Start at ${plan.first().start.dayTime()} to have everything ready by ${ready.asTime()}. Tap a job to change how long it takes.",
        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    plan.tooLate(ready).forEach {
        Text("“${it.task.title}” finishes at ${it.end.asTime()}, after ${if (gig.doorsMinute != null) "the doors open" else "the music starts"}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.strings.warning)
    }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        plan.forEach { job ->
            val place = movable.indexOfFirst { it.id == job.task.id }
            TaskRow(
                gig, job.task, time = job.start.dayTime(), timeColor = MaterialTheme.colorScheme.primary,
                length = if (job.task.minutes == 0) "How long does it take?" else job.task.minutes.asDuration() + (if (job.task.atMinute != null) ", at a set time" else "") + if (job.task.alongside) ", while you get on with the rest" else "",
                menu = {
                    if (place >= 0 && movable.size > 1) MoveMenu(job.task.title, if (place > 0) ({ swap(job.task, -1) }) else null, if (place < movable.lastIndex) ({ swap(job.task, 1) }) else null)
                },
            ) { onOpen(job.task.id) }
        }
        spare.forEach { TaskRow(gig, it) { onOpen(it.id) } }
        if (plan.isNotEmpty()) {
            if (gig.doorsMinute != null) Moment(gig.doorsMinute, "Doors open")
            Moment(booking.startMinute, "Music starts")
        }
    }
    TextButton(onClick = { onOpen(0) }) { Text("Add a job for the day") }
}

/** A time to be ready for, which there is nothing to tick off about. */
@Composable
private fun Moment(minute: Int, what: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 52.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(minute.asTime(), style = MaterialTheme.typography.titleSmall)
    Text(what, style = MaterialTheme.typography.bodyLarge)
}

private fun Int.dayTime(): String = if (this < 0) "${asTime()} the day before" else asTime()

@Composable
private fun MoveMenu(title: String, onEarlier: (() -> Unit)?, onLater: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "Move $title") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            if (onEarlier != null) DropdownMenuItem({ Text("Do it earlier") }, onClick = { open = false; onEarlier() })
            if (onLater != null) DropdownMenuItem({ Text("Do it later") }, onClick = { open = false; onLater() })
        }
    }
}

/** Each part of the gig, with how it is going. */
@Composable
private fun HarpyScope.Details(gig: Gig, booking: Booking) {
    ListRow(
        "Date, time and venue", onClick = { go(Routes.booking(booking.id)) },
        detail = listOf(
            "${booking.date.asRelativeDate(today)}, ${booking.startMinute.asTime()} to ${booking.endMinute.asTime()}", if (gig.doorsMinute != null) "Doors open at ${gig.doorsMinute.asTime()}" else "", booking.venue.ifBlank { "No venue yet" },
        ).filter { it.isNotEmpty() }.joinToString("\n"),
    )
    ListRow("Musicians", detail = data.playersSummary(gig.id), onClick = { go(Routes.gigMusicians(gig.id)) })
    ListRow("Set list", detail = data.setListSummary(booking.id), onClick = { go(Routes.setList(booking.id)) })
    ListRow("Demos", detail = data.demosSummary(gig), onClick = { go(Routes.demos(gig.id)) })
    ListRow("Sound gear", detail = data.soundSummary(gig.id), onClick = { go(Routes.gigSound(gig.id)) })
    ListRow("Tickets and engagement", detail = data.countsSummary(gig), onClick = { go(Routes.gigCounts(gig.id)) })
    ListRow("Packing list", detail = data.packingProgress(booking.id).text, onClick = { go(Routes.packing(booking.id)) })
}

/** Adds something to do ([stored] null) or changes it. */
@Composable
private fun HarpyScope.TaskDialog(gig: Gig, booking: Booking, stored: GigTask?, onTheDay: Boolean, onClose: () -> Unit) {
    // Next week is a likelier day than any other for something that has just been thought of.
    val original by rememberDraft { stored ?: GigTask(gigId = gig.id, daysBefore = if (onTheDay) 0 else (booking.date - today - 7).coerceIn(1, 7).toInt()) }
    var draft by rememberDraft { original }
    val forTheDay = draft.daysBefore == 0
    FormDialog(
        if (stored == null) "Something to do" else "Change this",
        canSave = draft.title.isNotBlank(),
        onSave = {
            val saved = catchUp(original, draft, stored).let { it.copy(title = it.title.trim(), who = it.who.trim(), notes = it.notes.trim(), atMinute = it.atMinute.takeIf { _ -> it.daysBefore == 0 }) }
            write<Unit> { gigs().save(saved) }
            onClose()
        },
        onClose = onClose,
        onDelete = if (stored == null) null else ({ delete("To do, ${stored.title}") { gigs().delete(stored) }; onClose() }),
    ) {
        Field("What to do", draft.title, { draft = draft.copy(title = it) })
        SwitchRow("It's a job for the day", forTheDay, { draft = draft.copy(daysBefore = if (it) 0 else original.daysBefore.coerceAtLeast(1)) })
        if (forTheDay) {
            IntField("How long it takes", draft.minutes, { draft = draft.copy(minutes = it) }, range = 0..1440, suffix = "min", help = if (draft.minutes >= 60) draft.minutes.asDuration() else "")
            SwitchRow("It happens at a set time", draft.atMinute != null, { draft = draft.copy(atMinute = if (it) maxOf(0, booking.startMinute - 60) else null, alongside = false) }, help = "Such as a time of prayer. Harpy plans the other jobs around it.")
            draft.atMinute?.let { at -> TimeField("Starts at", at, { draft = draft.copy(atMinute = it) }) }
            if (draft.atMinute == null) SwitchRow("Someone else does it", draft.alongside, { draft = draft.copy(alongside = it) }, help = "It can go on while you do the next job.")
        } else {
            DateField("Do it by", booking.date - draft.daysBefore, { draft = draft.copy(daysBefore = (booking.date - it).coerceIn(1, 730).toInt()) })
            Text("${leadText(draft.daysBefore)}. It moves if the gig does.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Field("Who", draft.who, { draft = draft.copy(who = it) }, help = "Who is doing it, or who you booked")
        Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 2)
        SwitchRow("Not needed for this gig", draft.state == GigTaskState.NOT_NEEDED, { draft = draft.copy(state = if (it) GigTaskState.NOT_NEEDED else GigTaskState.TO_DO) })
    }
}
