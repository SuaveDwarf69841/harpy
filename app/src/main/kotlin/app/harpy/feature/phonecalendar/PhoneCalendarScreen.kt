package app.harpy.feature.phonecalendar

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.harpy.domain.upcoming
import app.harpy.feature.bookings.asFullDate
import app.harpy.domain.blockTime
import app.harpy.ui.ChoiceField
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.Panel
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One line for Settings: what the link is doing now, or what is stopping it. */
@Composable
fun calendarLinkSummary(): String {
    val copy = calendarCopy()
    val link by copy.store.link.collectAsState()
    val state by copy.state.collectAsState()
    return when {
        link.copying && state in PROBLEMS -> PROBLEMS.getValue(state)
        link.copying && link.reading -> "Bookings are copied to it, and its events show in Harpy"
        link.copying -> "Bookings are copied to it"
        link.reading -> "Its events show in Harpy"
        else -> "Copy bookings to it, and see your other events here"
    }
}

private val PROBLEMS = mapOf(
    CopyState.NOT_ALLOWED to "Harpy isn't allowed to use your calendar",
    CopyState.CALENDAR_GONE to "The calendar you chose isn't on this phone any more",
    CopyState.FAILED to "Some bookings couldn't be copied",
)

/** Links Harpy with whatever calendars are on the phone. Nothing changes until it is saved. */
@Composable
fun HarpyScope.PhoneCalendarScreen() {
    val copy = calendarCopy()
    val saved by copy.store.link.collectAsState()
    val state by copy.state.collectAsState()
    val original by rememberDraft { saved }
    var draft by rememberDraft { saved }
    var stopping by rememberSaveable { mutableStateOf(false) }
    var refused by rememberSaveable { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    // Permission and calendars can both change while the harpist is in another app.
    var looks by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        looks++
        onPauseOrDispose { }
    }
    val allowed = remember(looks) { copy.calendars.canWrite }
    val calendars by produceState<List<PhoneCalendar>?>(null, looks) { value = withContext(Dispatchers.IO) { runCatching { copy.calendars.all() }.getOrDefault(emptyList()) } }

    var wanted by remember { mutableStateOf<CalendarLink?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        refused = answers.values.any { !it }
        if (!refused) wanted?.let { draft = it }
        looks++
        copy.again()
    }
    fun needingAccess(change: CalendarLink) {
        if (allowed) draft = change else {
            wanted = change
            ask.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        }
    }

    fun save(keepCopies: Boolean = false) {
        val edited = draft
        copy.store.update { it.changedTo(edited.copy(leaving = it.leaving), keepCopies) }
        back()
    }
    val unchosen = draft.copying && draft.target == null && !draft.ownCalendar

    Screen(
        "Phone calendar", rememberDiscardGuard(draft != original, ::back),
        bottomBar = { SaveBar { tried = true; if (saved.copying && !draft.copying) stopping = true else if (!unchosen) save() } },
    ) { padding ->
        ScrollBody(padding) {
            Quiet("Works with Google Calendar, Samsung Calendar and any other calendar app on this phone.")
            if ((refused || draft.copying || draft.reading) && !allowed) AccessPanel()
            if (saved.copying && allowed && state in PROBLEMS) Text(PROBLEMS.getValue(state), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)

            SwitchRow(
                "Copy bookings to my calendar", draft.copying, { on -> if (on) needingAccess(draft.startCopying(first = saved.target == null && !saved.ownCalendar)) else draft = draft.copy(copying = false) },
                help = "Changes and cancellations are copied too. Harpy never touches your other events.",
            )
            if (draft.copying && allowed) CopyChoices(draft, calendars, tried && unchosen) { draft = it }

            SwitchRow(
                "Show my other events in Harpy", draft.reading, { on -> if (on) needingAccess(draft.copy(reading = true)) else draft = draft.copy(reading = false) },
                help = "They appear in the calendar here, and Harpy warns you when a booking overlaps one.",
            )
            if (draft.reading && allowed) {
                calendars.orEmpty().filter { it.visible && !it.ref.isOwnCalendar }.forEach { calendar ->
                    SwitchRow(calendar.name, calendar.id !in draft.hidden, { on -> draft = draft.copy(hidden = if (on) draft.hidden - calendar.id else draft.hidden + calendar.id) }, help = calendar.where)
                }
            }
        }
    }
    if (stopping) {
        AlertDialog(
            onDismissRequest = { stopping = false },
            title = { Text("Stop copying bookings?") },
            text = { Text("The bookings Harpy already copied can be taken out of your calendar, or left there as they are.") },
            confirmButton = { TextButton(onClick = { stopping = false; save() }) { Text("Take them out") } },
            dismissButton = { TextButton(onClick = { stopping = false; save(keepCopies = true) }) { Text("Leave them") } },
        )
    }
}

@Composable
private fun HarpyScope.CopyChoices(draft: CalendarLink, calendars: List<PhoneCalendar>?, missing: Boolean, onChange: (CalendarLink) -> Unit) {
    val own = calendars.orEmpty().firstOrNull { it.ref.isOwnCalendar }
    val options = calendars.orEmpty().filter { it.writable && !it.ref.isOwnCalendar }
    val chosen = options.firstOrNull { it.ref == draft.target }
    ChoiceField(
        "Calendar", when { draft.ownCalendar -> OWN_CHOICE; else -> chosen?.ref?.id }, listOf(OWN_CHOICE) + options.map { it.id },
        text = { id ->
            when (id) {
                null -> "Choose a calendar"
                OWN_CHOICE -> "A separate Harpy calendar, on this phone only"
                else -> options.first { it.id == id }.let { if (it.name == it.where) it.name else "${it.name}, ${it.where.replaceFirstChar { c -> if (it.isLocal) c.lowercase() else c.toString() }}" }
            }
        },
        onChange = { id -> onChange(if (id == OWN_CHOICE) draft.copy(ownCalendar = true, target = own?.ref) else draft.copy(ownCalendar = false, target = options.first { it.id == id }.ref)) },
        error = if (missing && calendars != null) "Choose where your bookings should go." else "",
    )
    Quiet(
        if (draft.ownCalendar) "You'll see it in your calendar app as Harpy. It isn't sent to any account, so it won't show on a computer or another phone."
        else "Google calendars show in Samsung Calendar too. If yours isn't listed, open Google Calendar, then Settings, then General, and turn on “Share Google Calendar data with other apps”.",
    )

    SectionTitle("What to copy") {
        if (!draft.copiesAll) TextButton(onClick = { onChange(draft.copyingAll()) }) { Text("Copy every detail") }
    }
    SwitchRow("Travel and setup time", draft.wholeBlock, { onChange(draft.copy(wholeBlock = it)) }, help = "The event runs from leaving until you're home")
    SwitchRow("Names", draft.names, { onChange(draft.copy(names = it)) }, help = "The client, student or booking name. Without it, the event only says “Wedding”.")
    SwitchRow("Venue and address", draft.venue, { onChange(draft.copy(venue = it)) })
    SwitchRow("Client's phone number", draft.phone, { onChange(draft.copy(phone = it)) }, help = "With the numbers of their other contacts")
    SwitchRow("Client's email", draft.email, { onChange(draft.copy(email = it)) }, help = "With the emails of their other contacts")
    SwitchRow("Details and notes", draft.notes, { onChange(draft.copy(notes = it)) }, help = "With the dress code, and getting the harp in")
    SwitchRow("Set list", draft.music, { onChange(draft.copy(music = it)) })
    SwitchRow("Fee", draft.fee, { onChange(draft.copy(fee = it)) }, help = "Anyone who can see this calendar sees it too")
    SwitchRow("Time off", draft.timeOff, { onChange(draft.copy(timeOff = it)) }, help = "Such as school holidays, as whole days. Other calendars won't show you as busy.")
    if (!draft.ownCalendar) Quiet("If this calendar belongs to an online account, these details go there too, and anyone you share it with can see them.")

    val next = data.bookings.upcoming(today).firstOrNull() ?: return
    val event = data.eventFor(next, draft)
    Panel {
        LabelledText("How your next booking will look", event.title)
        Text("${Math.floorDiv(event.start, 24 * 60L).asFullDate(today)}, ${event.start.blockTime()} to ${event.end.blockTime()}", style = MaterialTheme.typography.bodyMedium)
        if (event.location.isNotBlank()) Text(event.location, style = MaterialTheme.typography.bodyMedium)
        // The last line is only Harpy's own mark.
        Text(event.description.substringBeforeLast("\n"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val OWN_CHOICE = -1L

/** The harpist's own notes and music are ticked for them the [first] time. Contact details and the fee are left for them to choose. */
private fun CalendarLink.startCopying(first: Boolean) = copy(copying = true, notes = notes || first, music = music || first)

@Composable
private fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** After two refusals Android stops asking, so this always offers the phone's own settings. */
@Composable
private fun AccessPanel() {
    val context = LocalContext.current
    Panel {
        Text("Harpy isn't allowed to use your calendar", style = MaterialTheme.typography.titleSmall)
        Quiet("Open this app's settings on your phone, choose Permissions, then allow Calendar.")
        Button(
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
        ) { Text("Open phone settings") }
    }
}
