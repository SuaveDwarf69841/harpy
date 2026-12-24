package app.harpy.feature.homehours

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.HomeHours
import app.harpy.data.HomeWork
import app.harpy.domain.FinancialYear
import app.harpy.domain.asDuration
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.domain.toDate
import app.harpy.feature.expenses.AddButton
import app.harpy.feature.expenses.SmallNote
import app.harpy.feature.expenses.Suggestions
import app.harpy.feature.expenses.YearField
import app.harpy.feature.expenses.yearsWith
import app.harpy.feature.tax.HomeClaim
import app.harpy.feature.tax.homeClaim
import app.harpy.feature.tax.isLocked
import app.harpy.ui.ChoiceChips
import app.harpy.ui.DateField
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.Field
import app.harpy.ui.FieldPair
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Screen
import app.harpy.ui.SectionTitle
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDraft
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import androidx.compose.runtime.key as keyed

private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

/** Teaching, practice and paperwork done at home, for the ATO's hourly rate. */
@Composable
fun HarpyScope.HomeHoursScreen() {
    var endYear by rememberSaveable { mutableIntStateOf(FinancialYear.of(today).endYear) }
    val year = FinancialYear(endYear)
    val shown = data.hoursIn(year)
    val now = LocalTime.now().let { it.hour * 60 + it.minute }
    val lessons = data.lessonsToCount(year, today, now)
    // 0 is a new entry.
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var counting by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current.applicationContext
    var timing by remember { mutableStateOf(HoursTimer.running(context)) }
    // When the timer was stopped, until what it counted is saved.
    var stoppedAt by rememberSaveable { mutableStateOf<Long?>(null) }
    fun forgetTimer() { HoursTimer.clear(context); timing = null; stoppedAt = null }

    Screen("Hours at home", ::back, floatingAction = { AddButton("Add hours") { editing = 0 } }) { padding ->
        LazyColumn(contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { YearField(year, yearsWith(data.homeHours.map { it.date }, today)) { endYear = it.endYear } }
            if (today in year) {
                item {
                    TimerPanel(
                        timing, today,
                        onStart = { HoursTimer.start(context, data.usualWork()); timing = HoursTimer.running(context) },
                        onStop = { stoppedAt = System.currentTimeMillis() }, onDrop = ::forgetTimer,
                    )
                }
            }
            if (shown.isNotEmpty()) item { Total(data.homeClaim(year), year) }
            if (lessons.isNotEmpty()) item { LessonsOffer(lessons) { counting = true } }
            if (shown.isEmpty()) {
                item {
                    EmptyState(
                        "No hours in ${year.label}",
                        "Write down the time you teach, practise or do paperwork at home, on the day you do it. The ATO lets you claim a set rate for each hour, but only for hours recorded as you go.",
                    )
                }
                return@LazyColumn
            }
            shown.groupBy { it.date.toDate().withDayOfMonth(1) }.forEach { (month, entries) ->
                item(key = "$month") {
                    SectionTitle(month.format(MONTH)) { Text(entries.sumOf { it.minutes }.asDuration(), style = MaterialTheme.typography.titleSmall) }
                }
                items(entries, key = { it.id }) { entry ->
                    val lesson = data.booking(entry.bookingId)
                    ListRow(
                        lesson?.let(data::titleOf) ?: entry.work.label,
                        detail = listOf(entry.date.asShortDate(today), entry.notes).filter { it.isNotBlank() }.joinToString(", "),
                        trailing = entry.minutes.asDuration(), onClick = { editing = entry.id },
                    )
                }
            }
        }
    }

    editing?.let { id ->
        val entry = data.homeHours.firstOrNull { it.id == id }
        if (id == 0L || entry != null) HoursDialog(entry) { editing = null }
    }
    val stopped = stoppedAt
    timing?.let { if (stopped != null) HoursDialog(null, it.toHours(stopped), forgotten = it.isForgotten(stopped), onSaved = ::forgetTimer) { stoppedAt = null } }
    if (counting) LessonsDialog(lessons) { counting = false }
}

@Composable
private fun Total(claim: HomeClaim, year: FinancialYear) = Panel {
    FactRow("Worked at home in ${year.label}", claim.minutes.asDuration(), strong = true)
    if (claim.isClaimed) FactRow("Claim at ${claim.rate.cents}c an hour", claim.claimCents.asMoney())
    SmallNote(
        if (!claim.isClaimed) "Kept as a record. The hourly rate is turned off for this year on the Tax tab."
        else "The rate covers power, internet, phone, stationery and ink, so none of those can be claimed as well. Keep one bill for each as proof.",
    )
}

@Composable
private fun HarpyScope.LessonsOffer(lessons: List<Booking>, onChoose: () -> Unit) = Panel {
    Text(
        if (lessons.size == 1) "1 lesson isn't counted yet" else "${lessons.size} lessons aren't counted yet",
        style = MaterialTheme.typography.titleSmall,
    )
    Text(
        "They have no travel in your calendar, so they were probably at home. Together they come to ${lessons.sumOf { it.minutes }.asDuration()}.",
        style = MaterialTheme.typography.bodyMedium,
    )
    TextButton(onClick = onChoose, Modifier.align(Alignment.End)) { Text("Check and add") }
}

/** The harpist says which ones really happened at home, because the ATO only takes hours that were worked. */
@Composable
private fun HarpyScope.LessonsDialog(lessons: List<Booking>, onClose: () -> Unit) {
    var away by rememberSaveable { mutableStateOf(listOf<Long>()) }
    FormDialog(
        "Which were at home?", save = "Add them",
        onSave = {
            val hours = hoursFromLessons(lessons, atHome = lessons.map { it.id }.toSet() - away.toSet())
            write { tax().saveHours(hours) }
            onClose()
        },
        onClose = onClose,
    ) {
        SmallNote("Untick any that were somewhere else or didn't go ahead. If one ran longer or shorter, add it, then open it to change its time.")
        lessons.forEach { lesson ->
            val ticked = lesson.id !in away
            Row(
                Modifier.fillMaxWidth().toggleable(ticked, role = Role.Checkbox) { away = if (it) away - lesson.id else away + lesson.id }.heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(ticked, onCheckedChange = null)
                Column {
                    Text(data.titleOf(lesson), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${lesson.date.asShortDate(today)}, ${lesson.startMinute.asTime()}, ${lesson.minutes.asDuration()}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** One entry, stored or new. A new one starts as [start] and can cover several days of the same week, for practice that is the same every day. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.HoursDialog(
    stored: HomeHours?, start: HomeHours = HomeHours(date = today, work = data.usualWork()), forgotten: Boolean = false, onSaved: () -> Unit = {}, onClose: () -> Unit,
) {
    val original by rememberDraft { stored ?: start }
    var draft by rememberDraft { original }
    var others by rememberSaveable { mutableStateOf(listOf<Long>()) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var filledIn by rememberSaveable { mutableLongStateOf(0) }
    val days = (others + draft.date).distinct().sorted()
    val fullest = days.maxBy { data.otherMinutesOn(it, original.id) }
    val problem = when {
        draft.minutes <= 0 -> "Enter how long you worked"
        data.otherMinutesOn(fullest, original.id) + draft.minutes > MINUTES_A_DAY -> "That's more than 24 hours on ${fullest.asShortDate(today)}"
        draft.date > today -> "Add hours once you've worked them"
        days.any(data::isLocked) -> "${FinancialYear.of(days.first(data::isLocked)).label} is locked. Unlock it on the Tax tab first, under Year-end checklist."
        else -> ""
    }

    FormDialog(
        if (stored == null) "Add hours at home" else "Edit hours",
        onSave = {
            tried = true
            if (problem.isEmpty()) {
                val saved = days.map { draft.copy(date = it, notes = draft.notes.trim()) }
                write { tax().saveHours(saved) }
                onSaved()
                onClose()
            }
        },
        onClose = onClose,
        onDelete = if (stored == null) null else ({ delete("Hours at home, ${stored.date.asShortDate(today)}, ${stored.minutes.asDuration()}") { tax().delete(stored) }; onClose() }),
    ) {
        if (forgotten) Text("The timer ran for a long time. If you forgot to stop it, change the hours to what you really worked.", style = MaterialTheme.typography.bodyMedium)
        ChoiceChips(draft.work, HomeWork.entries, { it.label }, { draft = draft.copy(work = it) })
        keyed(filledIn) {
            FieldPair(
                { IntField("Hours", draft.minutes / 60, { h -> draft = draft.copy(minutes = h * 60 + draft.minutes % 60) }, it, 0..23) },
                { IntField("Minutes", draft.minutes % 60, { m -> draft = draft.copy(minutes = draft.minutes / 60 * 60 + m) }, it, 0..59) },
            )
        }
        if (tried && problem.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (stored == null && draft.minutes == 0) Suggestions(data.usualMinutes(draft.work), { it.asDuration() }) { draft = draft.copy(minutes = it); filledIn++ }
        DateField("Day", draft.date, { draft = draft.copy(date = it); others = emptyList() })
        if (stored == null) {
            val week = draft.date.toDate().let { it.minusDays(it.dayOfWeek.value - 1L).toEpochDay() }
            val choices = (week..week + 6).filter { it != draft.date && it <= today }
            if (choices.isNotEmpty()) {
                Text("The same on other days that week", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    choices.forEach { day ->
                        FilterChip(day in others, { others = if (day in others) others - day else others + day }, { Text(day.toDate().dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)) })
                    }
                }
            }
        }
        Field("Notes", draft.notes, { draft = draft.copy(notes = it) })
        SmallNote("Put in the time you really worked. The ATO doesn't accept an estimate.")
    }
}
