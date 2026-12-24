package app.harpy.feature.backup

import android.content.ActivityNotFoundException
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harpy.HarpyApp
import app.harpy.feature.reminders.Attention
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.strings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun backups(): Backups = (LocalContext.current.applicationContext as HarpyApp).backups

/** What Home should say about backups, or null when there is nothing to do. */
@Composable
fun HarpyScope.backupAttention(): Attention? {
    val state by backups().state.collectAsStateWithLifecycle()
    return state.attention(data.recordCount(), System.currentTimeMillis())
}

/** For the row in Settings. */
@Composable
fun backupSummary(): String {
    val state by backups().state.collectAsStateWithLifecycle()
    return when {
        state.place == null -> "Not set up"
        state.savedAt == 0L -> "Nothing backed up yet"
        else -> "Last backed up ${state.savedAt.asMoment()}"
    }
}

@Composable
fun HarpyScope.BackupScreen() = Screen("Backup and restore", ::back) { padding ->
    val state by backups().state.collectAsStateWithLifecycle()
    ScrollBody(padding) {
        val place = state.place
        if (place == null) SetUp() else {
            Status(state, place)
            if (place.onThisPhone) OnThisPhone(place)
            Options(state, place)
        }
        SectionTitle("Restore")
        ListRow("Restore from a backup", detail = "Bring your records onto this phone", onClick = { go(Routes.RESTORE) })
        if (state.replacedAt > 0) PutBack(state.replacedAt)
    }
}

/** Opens Android's own "save as" screen. [password] is null to keep the one already in use. */
@Composable
private fun rememberPlaceChooser(password: () -> String?): () -> Unit {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val backups = backups()
    var asking by rememberSaveable { mutableStateOf<Uri?>(null) }
    var unavailable by rememberSaveable { mutableStateOf(false) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ANY_FILE)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            // Android also lets people pick a file that is already there, which may be a backup they need.
            val size = withContext(Dispatchers.IO) { about(context, uri).second } ?: 0
            if (size > 0) asking = uri else backups.keepIn(uri, password())
        }
    }
    asking?.let { uri ->
        ConfirmDialog(
            "Replace that file?", "It already has something in it. If it's a Harpy backup with records you need, restore it first, or go back and use a different name.",
            confirm = "Replace it", onConfirm = { asking = null; backups.keepIn(uri, password()) }, onDismiss = { asking = null },
        )
    }
    if (unavailable) {
        ConfirmDialog("This phone can't choose a place", "The Files app is missing or turned off. Turn it on in the phone's settings, then try again.", "OK", { unavailable = false }, { unavailable = false }, dismiss = "Close")
    }
    return { try { chooser.launch(FILE_NAME) } catch (_: ActivityNotFoundException) { unavailable = true } }
}

/** A plain type, so that no app adds its own ending to the name. */
private const val ANY_FILE = "application/octet-stream"
private const val FILE_NAME = "Harpy backup.harpybackup"

@Composable
private fun SetUp() {
    var password by rememberSaveable { mutableStateOf("") }
    var tooShort by rememberSaveable { mutableStateOf(false) }
    val choose = rememberPlaceChooser { password }
    Quiet("A backup is one file with everything in Harpy, including photos and other files you've added. If this phone is lost or broken, the backup brings it all back.")
    SectionTitle("Password")
    Quiet("The backup has your clients' details and your income in it, so a password is a good idea. Write it down somewhere safe. If you lose it, nobody can open the backup.")
    PasswordField("Password (optional)", password, tooShort) { password = it; tooShort = false }
    SectionTitle("Where to keep it")
    Quiet("Google Drive is a good choice, because the backup stays safe if the phone doesn't. Harpy updates the same file every night.")
    Button(onClick = { if (isTooShort(password)) tooShort = true else choose() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Choose where to keep it") }
}

private fun isTooShort(password: String) = password.isNotBlank() && password.trim().length < BackupKey.SHORTEST_PASSWORD

/** Shows what is typed, because a slip nobody noticed would lock the backup for good. */
@Composable
internal fun PasswordField(label: String, value: String, tooShort: Boolean, error: String = "", help: String = "At least ${BackupKey.SHORTEST_PASSWORD} characters", onChange: (String) -> Unit) =
    Field(label, value, onChange, keyboard = KeyboardType.Password, help = help, error = if (tooShort) "Use at least ${BackupKey.SHORTEST_PASSWORD} characters" else error)

@Composable
private fun Status(state: BackupState, place: BackupPlace) = Panel {
    val backups = backups()
    val context = LocalContext.current
    val saving by backups.saving.collectAsStateWithLifecycle()
    val problem = state.problem.takeUnless { saving }
    Text(
        if (state.savedAt == 0L) "Nothing backed up yet" else "Last backed up ${state.savedAt.asMoment()}",
        style = MaterialTheme.typography.titleMedium,
    )
    if (state.savedAt > 0) {
        val size = Formatter.formatShortFileSize(context, state.bytes)
        Quiet("${place.fileName}, $size, ${place.where}. ${if (state.key == null) "No password." else "Protected by your password."}")
        if (problem == null && state.matchedAt > state.savedAt) Quiet("Checked ${state.matchedAt.asMoment()}, and nothing had changed.")
    } else {
        Quiet("${place.fileName}, ${place.where}.")
    }
    if (problem != null) Text(problem.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    Button(onClick = { backups.saveNow(replaceAnyway = false) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !saving) {
        if (saving) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        Text(if (saving) "Backing up" else "Back up now")
    }
    if (problem == SaveProblem.FAR_FEWER) {
        TextButton(onClick = { backups.saveNow(replaceAnyway = true) }) { Text("Replace the old backup") }
    }
}

@Composable
private fun OnThisPhone(place: BackupPlace) = Panel {
    val choose = rememberPlaceChooser { null }
    Text("This backup won't survive losing the phone", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.strings.warning)
    Quiet("It's kept ${place.where}. Google Drive or another online place is safer.")
    TextButton(onClick = choose) { Text("Choose another place") }
}

@Composable
private fun Options(state: BackupState, place: BackupPlace) {
    val backups = backups()
    val choose = rememberPlaceChooser { null }
    var editing by rememberSaveable { mutableStateOf(false) }
    SwitchRow(
        "Back up every night", state.nightly, backups::setNightly,
        help = if (place.onThisPhone) "When something has changed" else "When something has changed and the phone is on Wi-Fi",
    )
    ListRow("Where it's kept", detail = place.where.replaceFirstChar(Char::uppercase), trailing = "Change", onClick = choose)
    if (!editing) {
        ListRow("Password", detail = if (state.key == null) "None. Anyone who gets the file can read it." else "On. You'll need it to restore.", trailing = if (state.key == null) "Add" else "Change", onClick = { editing = true })
    } else {
        ChangePassword(state.key != null) { editing = false }
    }
}

@Composable
private fun ChangePassword(hasOne: Boolean, onClose: () -> Unit) = Panel {
    val backups = backups()
    var password by rememberSaveable { mutableStateOf("") }
    var tooShort by rememberSaveable { mutableStateOf(false) }
    PasswordField("New password", password, tooShort) { password = it; tooShort = false }
    Quiet("Harpy makes a new backup with it straight away. Write it down somewhere safe. If you lose it, nobody can open the backup.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { if (password.isBlank() || isTooShort(password)) tooShort = true else { backups.setPassword(password); onClose() } }) { Text("Save password") }
        if (hasOne) TextButton(onClick = { backups.setPassword(""); onClose() }) { Text("Remove password") }
        TextButton(onClick = onClose) { Text("Cancel") }
    }
}

@Composable
private fun HarpyScope.PutBack(replacedAt: Long) {
    val backups = backups()
    var asking by rememberSaveable { mutableStateOf(false) }
    ListRow("Undo the last restore", detail = "Puts back what was on this phone ${replacedAt.asMoment()}. Kept for 30 days.", onClick = { asking = true })
    if (asking) {
        ConfirmDialog(
            "Put back your earlier records?", "They replace what's in Harpy now. You can swap back again if you change your mind.",
            confirm = "Put them back", onConfirm = { asking = false; backups.undoRestore(); go(Routes.RESTORE) }, onDismiss = { asking = false },
        )
    }
}

@Composable
internal fun Quiet(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
