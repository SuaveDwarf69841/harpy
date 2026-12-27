package app.harpy.feature.students

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.LessonNote
import app.harpy.data.Student
import app.harpy.domain.asMoney
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.feature.bookings.asFullDate
import app.harpy.feature.clients.ActionButton
import app.harpy.feature.expenses.SmallNote
import app.harpy.feature.invoices.LessonsToBillRow
import app.harpy.feature.invoices.taughtAtOldPrice
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.platform.shareText
import app.harpy.feature.reminders.minuteNow
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings
import app.harpy.ui.tempo

/** Notes to read at once. Years of weekly lessons would take a while to draw. */
private const val NOTES_AT_ONCE = 20

/** One student: what they are practising now, their next lesson, and the notes from every lesson. */
@Composable
fun HarpyScope.StudentScreen(id: Long) {
    val student = data.student(id) ?: return
    val notes = remember(data.lessonNotes, id) { data.lessonHistory(id) }
    var shown by rememberSaveable { mutableIntStateOf(NOTES_AT_ONCE) }
    val context = LocalContext.current
    Screen(
        student.name, ::back,
        actions = { IconButton(onClick = { go(Routes.editStudent(id)) }) { Icon(Icons.Outlined.Edit, "Edit student") } },
        floatingAction = {
            ExtendedFloatingActionButton(
                onClick = { go(Routes.editLessonNote(studentId = id)) }, icon = { Icon(Icons.Filled.Add, "Add notes") }, text = { Text("Add notes") },
            )
        },
    ) { padding ->
        ScrollBody(padding) {
            // Only the newest notes count: if nothing was set last time, older practice is finished with.
            val latest = notes.firstOrNull()?.takeIf { it.practice.isNotBlank() }
            if (latest != null) Panel {
                Text("Practising now", style = MaterialTheme.typography.titleMedium)
                Text(latest.practice, style = MaterialTheme.typography.bodyLarge)
                ActionButton("Send", Icons.Outlined.Share) { context.shareText(practiceMessage(student, latest), "Practice for ${student.name}") }
            }
            val next = data.nextLesson(id, today, minuteNow())
            if (next != null) {
                ListRow(
                    "Next lesson", detail = next.venue, trailing = next.date.asRelativeDate(today), trailingDetail = next.startMinute.asTime(),
                    string = MaterialTheme.strings.of(next.type), onClick = { go(Routes.booking(next.id)) },
                )
            } else {
                ListRow("Book a lesson", detail = "Nothing coming up", onClick = { go(Routes.editBooking(clientId = student.clientId, studentId = id)) })
            }
            data.client(student.clientId)?.let { ListRow(it.name, detail = "Client", onClick = { go(Routes.client(it.id)) }) }
            LessonsToBillRow(student.clientId)
            val taken = data.lessonsSoFar(id, today)
            if (student.level.isNotBlank() || student.goals.isNotBlank() || taken > 0 || student.lessonCents > 0) Panel {
                LabelledText("Level", student.level)
                LabelledText("Goals", student.goals)
                if (student.lessonCents > 0) LabelledText("Usual price of a lesson", student.lessonCents.asMoney())
                if (taken > 0) LabelledText("Lessons so far", "$taken")
            }

            SectionTitle("Lesson notes")
            if (notes.isEmpty()) EmptyState("No notes yet", "After a lesson, write down what you covered and what to practise. You'll see it again before the next one.")
            notes.take(shown).forEach { NoteCard(it) }
            if (notes.size > shown) TextButton(onClick = { shown += NOTES_AT_ONCE }) { Text("Show earlier notes") }
            Spacer(Modifier.height(64.dp))
        }
    }
}

/** What happened in one lesson. Opens to edit. */
@Composable
fun HarpyScope.NoteCard(note: LessonNote) = Card(
    onClick = { go(Routes.editLessonNote(note.id)) }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(note.date.asFullDate(today), style = MaterialTheme.typography.tempo, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LabelledText("Covered", note.covered)
        LabelledText("To practise", note.practice)
    }
}

@Composable
fun HarpyScope.EditStudentScreen(id: Long, clientId: Long?) {
    val original by rememberDraft { data.student(id) ?: Student(clientId = clientId ?: 0) }
    if (data.client(original.clientId) == null) return
    var draft by rememberDraft { original }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    fun save() {
        tried = true
        if (draft.name.isBlank() || saving) return
        saving = true
        val edited = catchUp(original, draft, data.student(id)).trimmed()
        write(then = { saved: Long -> if (id == 0L) replaceWith(Routes.student(saved)) else back() }) { students().save(edited) }
    }

    Screen(
        if (id == 0L) "New student" else "Edit student", rememberDiscardGuard(draft != original, ::back),
        bottomBar = { SaveBar(if (id == 0L) "Add student" else "Save") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            Field(
                "Name", draft.name, { draft = draft.copy(name = it) }, capitals = KeyboardCapitalization.Words,
                error = if (tried && draft.name.isBlank()) "Add the student's name." else "",
            )
            Field("Level", draft.level, { draft = draft.copy(level = it) }, help = "Such as beginner, or the grade they are working on")
            MoneyField("Usual price of a lesson", draft.lessonCents, { draft = draft.copy(lessonCents = it) }, help = "Harpy fills it in on their invoices. Leave it empty to go by what you charged last time.")
            if (id != 0L) data.taughtAtOldPrice(draft.copy(id = id), today).takeIf { it.isNotEmpty() }?.let { SmallNote(it) }
            Field("Goals", draft.goals, { draft = draft.copy(goals = it) }, lines = 3, help = "An exam, a concert, or a piece they want to play")
            if (id != 0L) TextButton(onClick = { deleting = true }) { Text("Delete student", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (deleting) {
        val notes = when (val n = data.notesFor(id).size) { 0 -> ""; 1 -> "The notes from their lesson go too. "; else -> "The notes from their $n lessons go too. " }
        ConfirmDialog(
            "Delete ${original.name}?", notes + "Their bookings stay, without the student's name. $DELETED_NOTE", "Delete",
            onConfirm = { deleting = false; delete("Student, ${original.name}", then = ::backTwice) { students().delete(original) } },
            onDismiss = { deleting = false },
        )
    }
}

/** Written during or after a lesson, with last time's practice in view. */
@Composable
fun HarpyScope.EditLessonNoteScreen(id: Long, studentId: Long?, bookingId: Long?) {
    val original by rememberDraft {
        data.lessonNotes.firstOrNull { it.id == id } ?: LessonNote(studentId = studentId ?: 0, bookingId = bookingId, date = data.booking(bookingId)?.date ?: today)
    }
    val student = data.student(original.studentId) ?: return
    var draft by rememberDraft { original }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val empty = draft.covered.isBlank() && draft.practice.isBlank()

    fun save() {
        tried = true
        if (empty || saving) return
        saving = true
        val edited = catchUp(original, draft, data.lessonNotes.firstOrNull { it.id == id }).trimmed()
        write(then = { _: Long -> back() }) { students().save(edited) }
    }

    Screen(
        "Notes for ${student.name}", rememberDiscardGuard(draft != original, ::back),
        bottomBar = { SaveBar { save() } },
    ) { padding ->
        ScrollBody(padding) {
            data.practiceBefore(student.id, draft.date)?.let { last ->
                Panel { LabelledText("Practice set on ${last.date.asShortDate(today)}", last.practice) }
            }
            DateField("Lesson date", draft.date, { draft = draft.copy(date = it) })
            Field(
                "What you covered", draft.covered, { draft = draft.copy(covered = it) }, lines = 4,
                error = if (tried && empty) "Write something here or below first." else "",
            )
            Field("To practise for next time", draft.practice, { draft = draft.copy(practice = it) }, lines = 4)
            if (id != 0L) TextButton(onClick = { deleting = true }) { Text("Delete these notes", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (deleting) {
        ConfirmDialog(
            "Delete these notes?", "The lesson itself stays in your calendar. $DELETED_NOTE", "Delete",
            onConfirm = { deleting = false; delete("Lesson notes, ${student.name}", then = ::back) { students().delete(original) } },
            onDismiss = { deleting = false },
        )
    }
}
