package app.harpy.feature.harps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.harpy.data.CareEntry
import app.harpy.data.CareKind
import app.harpy.data.Equipment
import app.harpy.data.EquipmentKind
import app.harpy.data.HarpProfile
import app.harpy.data.HarpType
import app.harpy.data.ownWords
import app.harpy.data.typeName
import app.harpy.domain.asShortDate
import app.harpy.domain.toDate
import app.harpy.platform.shareText
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.SectionTitle
import app.harpy.ui.listPadding
import app.harpy.ui.strings

/** Every harp still owned, with whatever each one needs next. */
@Composable
fun HarpyScope.HarpsScreen() {
    val harps = data.harps()
    Screen("Harps", ::back, floatingAction = { if (harps.isNotEmpty()) AddButton("Add harp") { go(Routes.editEquipment(kind = EquipmentKind.HARP)) } }) { padding ->
        LazyColumn(contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            if (harps.isEmpty()) item {
                EmptyState(
                    "No harps yet", "Add your harp to keep a record of its strings, regulation and repairs, and to be told when something is due.", "Add harp",
                ) { go(Routes.editEquipment(kind = EquipmentKind.HARP)) }
            }
            items(harps, key = { it.id }) { harp ->
                val next = data.careJobs(harp.id, today).firstOrNull()
                ListRow(
                    harp.name.ifBlank { "Harp" },
                    detail = when {
                        data.harpProfile(harp.id) == null -> "Set up its care log"
                        next == null -> "Nothing planned"
                        else -> "${next.job.title}: ${next.text(today).replaceFirstChar { it.lowercase() }}"
                    },
                    string = next?.color() ?: MaterialTheme.colorScheme.outlineVariant, onClick = { go(Routes.harp(harp.id)) },
                )
            }
        }
    }
}

@Composable
internal fun JobStatus.color(): Color = when (state) {
    CareState.OVERDUE -> MaterialTheme.colorScheme.error
    CareState.SOON, CareState.VISIT_PASSED -> MaterialTheme.strings.warning
    CareState.FINE, CareState.BOOKED -> MaterialTheme.strings.good
}

/** One harp: its strings, what is due, what to buy and everything done to it. */
@Composable
fun HarpyScope.HarpScreen(id: Long) {
    val harp = data.harp(id)
    val profile = data.harpProfile(id)
    var chosenPlace by rememberSaveable { mutableIntStateOf(-1) }
    Screen(
        harp?.name.orEmpty().ifBlank { "Harp" }, ::back,
        actions = { if (profile != null) IconButton(onClick = { go(Routes.harpSetup(id)) }) { Icon(Icons.Outlined.Tune, "Type and strings") } },
        floatingAction = { if (profile != null) AddButton("Add to log") { go(Routes.editCare(harpId = id)) } },
    ) { padding ->
        if (harp == null) return@Screen
        LazyColumn(contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            if (profile == null) {
                item {
                    EmptyState(
                        "Look after this harp", "Keep a log of new strings, regulation and repairs, and Harpy will tell you when something is due.", "Set up care log",
                    ) { go(Routes.harpSetup(id)) }
                }
                return@LazyColumn
            }
            val log = data.careLog(id)
            if (ownWords(profile.type == HarpType.OTHER, profile.otherType).isNotEmpty()) item { Quiet(profile.typeName) }
            item { StringsPanel(profile, log, HarpString(chosenPlace.coerceAtLeast(0)).takeIf { chosenPlace >= 0 && it in profile.strings }) { chosenPlace = it.place } }
            val often = log.oftenBroken(today)
            if (often.isNotEmpty()) item { OftenBroken(often) }
            if (profile.toBuy.isNotBlank()) item { ToBuyPanel(harp, profile) }

            item { SectionTitle("Coming up") { TextButton(onClick = { go(Routes.editCareJob(harpId = id)) }) { Text("Add reminder") } } }
            val jobs = data.careJobs(id, today)
            if (jobs.isEmpty()) item { Quiet("No reminders yet. Add one for regulation, new bass wires or anything else that comes round.") }
            items(jobs, key = { "job${it.job.id}" }) { JobPanel(it) }

            item { SectionTitle("Log") }
            if (log.isEmpty()) item { Quiet("Nothing logged yet.") }
            log.groupBy { it.date.toDate().year }.forEach { (year, entries) ->
                if (year != today.toDate().year) item(key = "year$year") { Text("$year", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(entries, key = { "entry${it.id}" }) { entry ->
                    ListRow(entry.heading(), detail = entry.summary(), trailing = entry.date.asShortDate(entry.date), string = entry.kind.color(), onClick = { go(Routes.editCare(entry.id, id)) })
                }
            }
        }
    }
}

@Composable
private fun CareKind.color(): Color = when (this) {
    CareKind.STRINGS -> MaterialTheme.strings.lesson
    CareKind.REGULATION -> MaterialTheme.strings.good
    CareKind.REPAIR -> MaterialTheme.strings.wedding
    CareKind.OTHER -> MaterialTheme.strings.other
}

/** The harp on its green cover, with whatever is known about the string being touched. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.StringsPanel(profile: HarpProfile, log: List<CareEntry>, chosen: HarpString?, onChoose: (HarpString) -> Unit) = Card(
    Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.strings.hero, contentColor = MaterialTheme.strings.onHero),
) {
    val quiet = MaterialTheme.strings.onHeroQuiet
    val dates = log.stringDates()
    val thisYear = dates.values.count { it > today.toDate().minusYears(1).toEpochDay() }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HarpDrawing(profile.strings, dates, today, chosen, "Harp with ${profile.strings.size} strings, $thisYear replaced in the last year", onChoose)
        if (chosen == null) {
            Text(
                if (dates.isEmpty()) "Slide a finger along the strings to choose one." else "Slide a finger along the strings to see when each was replaced. The brighter the string, the newer it is.",
                Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = quiet,
            )
        } else {
            val replaced = dates[chosen]
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Left is lower on the drawing, so the arrows match what the finger sees.
                IconButton(onClick = { onChoose(HarpString(chosen.place + 1)) }, enabled = chosen.place < profile.bottomString) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Next lower string") }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(chosen.label, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Text(
                        if (replaced == null) "No replacement logged" else "Replaced ${replaced.ago(today)}, ${replaced.asShortDate(today)}",
                        style = MaterialTheme.typography.bodyMedium, color = quiet, textAlign = TextAlign.Center,
                    )
                }
                IconButton(onClick = { onChoose(HarpString(chosen.place - 1)) }, enabled = chosen.place > profile.topString) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Next higher string") }
            }
            val list = parseStrings(profile.toBuy)
            val colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.strings.gilt)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { go(Routes.editCare(harpId = profile.equipmentId, string = chosen.place)) }, colors = colors) { Text("Log a new ${chosen.code}") }
                if (chosen !in list) {
                    TextButton(onClick = { write { harps().setToBuy(profile.equipmentId, (list + chosen).asCodes()) } }, colors = colors) { Text("Add to strings to buy") }
                }
            }
        }
    }
}

@Composable
private fun OftenBroken(strings: List<HarpString>) {
    val one = strings.size == 1
    Panel {
        Text("${strings.describe()} ${if (one) "keeps" else "keep"} breaking", style = MaterialTheme.typography.titleMedium)
        Text(
            "Replaced at least three times in the past year. Something on the harp may be wearing ${if (one) "it" else "them"}, so mention it to your technician.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.ToBuyPanel(harp: Equipment, profile: HarpProfile) = Panel {
    val context = LocalContext.current
    val list = parseStrings(profile.toBuy)
    Text("Strings to buy", style = MaterialTheme.typography.titleMedium)
    Text(list.describe(), style = MaterialTheme.typography.bodyLarge)
    FlowRow(Modifier.offset(x = (-12).dp)) { // Lines the words up with the text above.
        TextButton(onClick = { context.shareText(shoppingList(harp.name, list), "Harp strings") }) { Text("Send this list") }
        TextButton(onClick = { write { harps().setToBuy(harp.id, "") } }) { Text("I've bought them") }
    }
}

/** Written out in full, because shops number octaves the same way but shorten them differently. */
internal fun shoppingList(harp: String, strings: List<HarpString>): String =
    (listOf(if (harp.isBlank()) "Harp strings" else "Strings for $harp") + strings.map { it.label }).joinToString("\n")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HarpyScope.JobPanel(status: JobStatus) = Panel {
    val job = status.job
    Column {
        Text(job.title, style = MaterialTheme.typography.titleMedium)
        Text(status.text(today), style = MaterialTheme.typography.bodyLarge, color = status.color())
        Text(
            everyText(job.everyMonths) + if (status.lastDone == null) "" else ", last done ${status.lastDone.ago(today)}",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    FlowRow(Modifier.offset(x = (-12).dp)) { // Lines the words up with the text above.
        TextButton(onClick = { go(Routes.editCare(harpId = job.equipmentId, jobId = job.id)) }) { Text("Log it as done") }
        TextButton(onClick = { go(Routes.editCareJob(job.id, job.equipmentId)) }) { Text(if (job.bookedFor == null) "Book or change" else "Change") }
    }
}

@Composable
private fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The label is on the icon as well, because this button hides its text from screen readers. */
@Composable
private fun AddButton(label: String, onClick: () -> Unit) =
    ExtendedFloatingActionButton(text = { Text(label) }, icon = { Icon(Icons.Outlined.Add, label) }, onClick = onClick)
