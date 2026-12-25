package app.harpy.feature.harps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.CareEntry
import app.harpy.data.CareJob
import app.harpy.data.CareKind
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpProfile
import app.harpy.data.HarpType
import app.harpy.data.ownWords
import app.harpy.data.pastHarpTypes
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.OtherField
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The harp's type and strings. The first time, it also suggests reminders for work most harps need. */
@Composable
fun HarpyScope.HarpSetupScreen(harpId: Long) {
    val harp = data.harp(harpId) ?: return
    val stored = data.harpProfile(harpId)
    val isNew by rememberSaveable { mutableStateOf(stored == null) }
    val original by rememberDraft { stored ?: HarpProfile(harpId) }
    var draft by rememberDraft { original }
    var jobs by rememberDraft<List<CareJob>> { original.usualJobs(today) }
    var skipped by rememberDraft<List<String>> { emptyList() }

    fun save() {
        // The shopping list may have changed since this form opened, and isn't on it.
        val profile = catchUp(original, draft, stored).let { it.copy(toBuy = stored?.toBuy ?: "", otherType = ownWords(it.type == HarpType.OTHER, it.otherType)) }
        write(then = { _: Unit -> back() }) { harps().setUp(profile, if (isNew) jobs.filter { it.title !in skipped } else emptyList()) }
    }

    Screen(
        harp.name.ifBlank { "Harp" }, rememberDiscardGuard(!isNew && draft != original, ::back),
        bottomBar = { SaveBar(if (isNew) "Start care log" else "Save") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            SectionTitle("Type and strings")
            ChoiceChips(draft.type, HarpType.entries, { it.label }, {
                draft = draft.withType(it)
                jobs = draft.usualJobs(today)
                skipped = emptyList()
            })
            if (draft.type == HarpType.OTHER) OtherField(
                "What kind of harp", draft.otherType, { draft = draft.copy(otherType = it) }, data.pastHarpTypes(), otherwise = HarpType.OTHER.label, example = "a wire-strung harp",
            )
            val all = (0..HarpString.LOWEST).map { HarpString(it) }
            ChoiceField("Highest string", HarpString(draft.topString), all.filter { it.place <= draft.bottomString }, { it.label }, { draft = draft.copy(topString = it.place) })
            ChoiceField("Lowest string", HarpString(draft.bottomString), all.filter { it.place >= draft.topString }, { it.label }, { draft = draft.copy(bottomString = it.place) })
            Note("That's ${draft.strings.size} strings. Octaves are counted from the top, so middle C is 4th octave C.")

            if (isNew) {
                SectionTitle("Remind me about")
                jobs.forEachIndexed { i, job ->
                    val on = job.title !in skipped
                    fun change(edited: CareJob) { jobs = jobs.toMutableList().also { it[i] = edited } }
                    SwitchRow(job.title, on, { skipped = if (it) skipped - job.title else skipped + job.title }, help = everyText(job.everyMonths))
                    if (on) key(draft.type, i) {
                        IntField("How often", job.everyMonths, { change(job.copy(everyMonths = it)) }, range = 1..240, suffix = "months")
                        DateField("Last done", job.countFrom, { change(job.copy(countFrom = it)) })
                    }
                }
                Note("If you're not sure when it was last done, leave today's date. You can change these later or add your own.")
            }
        }
    }
}

/** What an entry can be: strings, one of the harp's repeating jobs, a repair, or anything else. */
private data class Work(val label: String, val kind: CareKind, val job: CareJob? = null)

private val STRINGS = Work("Strings replaced", CareKind.STRINGS)
private val REPAIR = Work("Repair", CareKind.REPAIR)
private val OTHER = Work("Something else", CareKind.OTHER)

/** [id] 0 is a new entry, for a job or a string when one was chosen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HarpyScope.EditCareScreen(id: Long, harpId: Long?, jobId: Long?, stringPlace: Long?) {
    val stored = data.careEntries.firstOrNull { it.id == id }
    if (id != 0L && stored == null) return
    val harp = data.harp(stored?.equipmentId ?: harpId ?: return) ?: return
    val profile = data.harpProfile(harp.id) ?: return
    val works = listOf(STRINGS) + data.careJobs.filter { it.equipmentId == harp.id }.map { Work(it.title, it.kind, it) } + REPAIR + OTHER

    fun CareEntry.of(work: Work) = copy(
        jobId = work.job?.id, kind = work.kind, title = work.job?.title.orEmpty(),
        strings = work.job?.strings ?: if (work.kind == CareKind.STRINGS && this.jobId == null) strings else "",
    )

    val original by rememberDraft {
        stored ?: CareEntry(equipmentId = harp.id, date = today, strings = stringPlace?.let { HarpString(it.toInt()).code }.orEmpty())
            .let { blank -> works.firstOrNull { it.job != null && it.job.id == jobId }?.let { blank.of(it) } ?: blank }
    }
    var draft by rememberDraft { original }
    var buy by rememberSaveable { mutableStateOf(false) }
    var cost by rememberSaveable { mutableStateOf(false) }
    var checked by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    // An entry can outlive its job, and then it keeps its title.
    val work = works.firstOrNull { it.job?.id == draft.jobId && it.kind == draft.kind } ?: OTHER
    val chosen = parseStrings(draft.strings)
    val needsStrings = work == STRINGS && chosen.isEmpty()
    val needsTitle = (work == REPAIR || work == OTHER) && draft.title.isBlank()

    fun save() {
        checked = true
        if (needsStrings || needsTitle) return
        val entry = catchUp(original, draft, stored).let { it.copy(title = it.title.trim(), doneBy = it.doneBy.trim(), notes = it.notes.trim()) }
        val toBuy = (parseStrings(profile.toBuy) + chosen).asCodes()
        write(then = { _: Long ->
            if (!cost) back() else replaceWith(
                Routes.editExpense(category = if (entry.kind == CareKind.STRINGS) ExpenseCategory.STRINGS else ExpenseCategory.REPAIRS, supplier = entry.doneBy, date = entry.date),
            )
        }) { harps().save(entry).also { if (buy) harps().setToBuy(harp.id, toBuy) } }
    }

    Screen(
        if (id == 0L) "Add to log" else "Edit entry", rememberDiscardGuard(draft != original, ::back),
        actions = { if (id != 0L) IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, "Delete entry") } },
        bottomBar = { SaveBar { save() } },
    ) { padding ->
        ScrollBody(padding) {
            SectionTitle("What was done")
            ChoiceChips(work, works, { it.label }, { if (it != work) draft = draft.of(it) })
            if (work == REPAIR || work == OTHER) {
                Field(
                    if (work == REPAIR) "What was repaired" else "What was done", draft.title, { draft = draft.copy(title = it) },
                    error = if (checked && needsTitle) "Say what was done" else "",
                )
            }
            if (draft.kind == CareKind.STRINGS) {
                StringPicker(profile, chosen, { draft = draft.copy(strings = it.asCodes()) }, error = if (checked && needsStrings) "Choose at least one string" else "")
            }
            DateField("Date", draft.date, { draft = draft.copy(date = it) })
            if (draft.date > today) Note("This date hasn't happened yet.")
            Field("Done by", draft.doneBy, { draft = draft.copy(doneBy = it) }, capitals = KeyboardCapitalization.Words, help = "Leave empty if you did it yourself")
            val helpers = data.careHelpers()
            if (draft.doneBy.isBlank() && helpers.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    helpers.forEach { name -> SuggestionChip(onClick = { draft = draft.copy(doneBy = name) }, label = { Text(name) }) }
                }
            }
            Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 3, help = if (draft.kind == CareKind.STRINGS) "Such as the brand, gut or nylon, and the gauge" else "")
            if (id == 0L) {
                if (chosen.isNotEmpty()) SwitchRow("Add these to strings to buy", buy, { buy = it }, help = "If you used up your spares")
                SwitchRow("Add the cost to expenses", cost, { cost = it }, help = "Opens a new expense after you save")
            }
        }
    }

    if (deleting) {
        ConfirmDialog(
            "Delete this entry?", "It will be removed from this harp's log." + if (draft.jobId == null) "" else " When the job is next due will be worked out again.",
            confirm = "Delete", onDismiss = { deleting = false },
            onConfirm = { deleting = false; delete("Harp care, ${original.title.ifBlank { original.kind.label }}", then = ::back) { harps().delete(original) } },
        )
    }
}

/** A reminder for work that comes round again. [id] 0 is a new one. */
@Composable
fun HarpyScope.EditCareJobScreen(id: Long, harpId: Long?) {
    val stored = data.careJobs.firstOrNull { it.id == id }
    if (id != 0L && stored == null) return
    val harp = data.harp(stored?.equipmentId ?: harpId ?: return) ?: return
    val profile = data.harpProfile(harp.id) ?: return
    val lastDone = stored?.let { data.status(it, today).lastDone }

    val original by rememberDraft { stored ?: CareJob(equipmentId = harp.id, countFrom = today) }
    var draft by rememberDraft { original }
    var checked by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    fun save() {
        checked = true
        if (draft.title.isBlank()) return
        val job = catchUp(original, draft, stored).let { it.copy(title = it.title.trim(), strings = if (it.kind == CareKind.STRINGS) it.strings else "") }
        write(then = { _: Long -> back() }) { harps().save(job) }
    }

    Screen(
        if (id == 0L) "New reminder" else "Edit reminder", rememberDiscardGuard(draft != original, ::back),
        actions = { if (id != 0L) IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, "Delete reminder") } },
        bottomBar = { SaveBar { save() } },
    ) { padding ->
        ScrollBody(padding) {
            // First, so that whoever chooses "Other" goes on to say what it is.
            ChoiceChips(draft.kind, CareKind.entries, { it.label }, { draft = draft.copy(kind = it) })
            Field(
                "What needs doing", draft.title, { draft = draft.copy(title = it) }, error = if (checked && draft.title.isBlank()) "Give the reminder a name" else "",
                help = "Such as Regulation, or New bass wires",
            )
            IntField("How often", draft.everyMonths, { draft = draft.copy(everyMonths = it) }, range = 1..240, suffix = "months", help = everyText(draft.everyMonths))
            if (lastDone == null) DateField("Last done", draft.countFrom, { draft = draft.copy(countFrom = it) })
            else Note("Last done ${lastDone.ago(today)}. To change that, edit the entry in the log.")

            SectionTitle("Technician's visit")
            SwitchRow("It's booked in", draft.bookedFor != null, { draft = draft.copy(bookedFor = if (it) maxOf(today, original.bookedFor ?: today) else null) }, help = "Harpy reminds you the day before instead")
            draft.bookedFor?.let { day -> DateField("Date of the visit", day, { draft = draft.copy(bookedFor = it) }) }

            if (draft.kind == CareKind.STRINGS) {
                SectionTitle("Strings this replaces")
                StringPicker(profile, parseStrings(draft.strings), { draft = draft.copy(strings = it.asCodes()) }, error = "Choose any that are always replaced")
            }
        }
    }

    if (deleting) {
        ConfirmDialog(
            "Delete this reminder?", "You won't be told when it's due. What you've already logged stays.",
            confirm = "Delete", onDismiss = { deleting = false },
            onConfirm = { deleting = false; delete("Harp reminder, ${original.title}", then = ::back) { harps().delete(original) } },
        )
    }
}
