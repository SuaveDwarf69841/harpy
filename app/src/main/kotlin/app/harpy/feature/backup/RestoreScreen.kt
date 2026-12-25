package app.harpy.feature.backup

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harpy.data.DocumentKind
import app.harpy.feature.sync.sync
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.FactRow
import app.harpy.ui.HarpyScope
import app.harpy.ui.LARGE_TEXT
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.strings

/** From choosing the file to having everything back. The steps themselves are in [Backups]. */
@Composable
fun HarpyScope.RestoreScreen() {
    val backups = backups()
    val step by backups.restore.collectAsStateWithLifecycle()
    // Screens opened before the restore may still hold old records, so never go back to them.
    fun home() { backups.leaveRestore(); closeAll() }
    fun leave() { if (step is RestoreStep.Done) home() else { backups.leaveRestore(); back() } }
    val canLeave = (step as? RestoreStep.Working)?.canLeave != false
    BackHandler { if (canLeave) leave() }

    var cantChoose by rememberSaveable { mutableStateOf(false) }
    // Kept here so that a slip can be corrected instead of typed all over again.
    var password by rememberSaveable { mutableStateOf("") }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) backups.openBackup(uri) }
    fun choose() { cantChoose = try { chooser.launch(arrayOf("*/*")); false } catch (_: ActivityNotFoundException) { true } }

    Screen("Restore from a backup", if (canLeave) ::leave else null) { padding ->
        ScrollBody(padding) {
            when (val now = step) {
                RestoreStep.Choose -> {
                    Quiet("Find your backup file. Harpy calls it “Harpy backup” unless you changed the name, and it's in the place you chose, such as Google Drive.")
                    Quiet("You'll see what's in it before anything on this phone changes.")
                    if (cantChoose) Quiet("The Files app is missing or turned off. Turn it on in the phone's settings, then try again.", MaterialTheme.colorScheme.error)
                    WideButton("Choose backup file", ::choose)
                }
                is RestoreStep.Working -> Working(now.text)
                is RestoreStep.AskPassword -> AskPassword(password, now.wrong, { password = it }, backups::tryPassword)
                is RestoreStep.Failed -> {
                    Text("That didn't work", style = MaterialTheme.typography.titleMedium)
                    Quiet(now.text)
                    WideButton("Choose another file", ::choose)
                }
                is RestoreStep.Compare -> Compare(now, backups::restoreOpened)
                is RestoreStep.Done -> Done(
                    now, ::home, onChoose = { home(); go(Routes.SYNC) },
                    onContinue = {
                        // Only possible when the app holding the file allows it. Otherwise set backups up the usual way.
                        if (backups.mayWriteToSource()) backups.continueThere()
                        home()
                        go(Routes.BACKUP)
                    },
                )
            }
        }
    }
}

@Composable
private fun WideButton(text: String, onClick: () -> Unit) = Button(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(text) }

@Composable
private fun Working(text: String) = Column(
    Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    CircularProgressIndicator()
    Text(text, style = MaterialTheme.typography.titleMedium)
    Quiet("Keep Harpy open until this finishes.")
}

@Composable
private fun AskPassword(password: String, wrong: Boolean, onChange: (String) -> Unit, onTry: (String) -> Unit) {
    Text("This backup has a password", style = MaterialTheme.typography.titleMedium)
    Quiet("It's the one you chose when you set up backups.")
    PasswordField("Password", password, tooShort = false, error = if (wrong) "That password doesn't open this backup" else "", help = "", onChange = onChange)
    WideButton("Open backup") { if (password.isNotBlank()) onTry(password) }
}

@Composable
private fun Compare(step: RestoreStep.Compare, onRestore: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Text("Backup from ${step.info.madeAt.asMoment()}", style = MaterialTheme.typography.titleLarge)
    if (step.info.phone.isNotBlank()) Quiet("Made on ${step.info.phone}")

    val rows = step.lines.filter { it.here > 0 || it.there > 0 }
    Panel {
        CompareRow("", "This phone", "Backup", MaterialTheme.typography.labelMedium)
        rows.forEach { CompareRow(it.label, "${it.here}", "${it.there}") }
        if (step.filesHere > 0 || step.filesThere > 0) CompareRow("Photos and other files", "${step.filesHere}", "${step.filesThere}")
    }

    if (step.losesNothing) {
        Quiet(if (step.phoneIsEmpty) "There are no records on this phone yet, so nothing will be replaced." else "Everything on this phone is also in the backup.")
        WideButton("Restore this backup", onRestore)
        return
    }
    Panel {
        Text("This phone has things the backup doesn't", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.strings.warning)
        Quiet("These were added or changed on this phone, and restoring takes them away:")
        step.onlyHere.forEach { FactRow(it.label, "${it.onlyHere}") }
        if (step.filesOnlyHere > 0) FactRow("Photos and other files", "${step.filesOnlyHere}")
    }
    Quiet("Harpy doesn't mix the two. The backup replaces everything on this phone, and what was here is kept for 30 days so that you can put it back.")
    if (sync().state.collectAsStateWithLifecycle().value.on) Quiet("Your website isn't touched yet. Harpy asks you afterwards which records to keep on both.")
    WideButton("Replace what's on this phone") { asking = true }
    if (asking) {
        ConfirmDialog(
            "Replace what's on this phone?", "Harpy will go back to how it was ${step.info.madeAt.asMoment()}. You can undo this for 30 days.",
            confirm = "Replace", onConfirm = { asking = false; onRestore() }, onDismiss = { asking = false },
        )
    }
}

/** What it is, then how many are here and in the backup. With large text the counts go on their own line, so that words stay whole. */
@Composable
private fun CompareRow(label: String, here: String, there: String, style: TextStyle = MaterialTheme.typography.bodyLarge) {
    val large = LocalDensity.current.fontScale > LARGE_TEXT
    if (large && label.isNotEmpty()) Text(label, style = style)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!large) Text(label, Modifier.weight(1f), style = style)
        listOf(here, there).forEach { Text(it, if (large) Modifier.weight(1f) else Modifier.width(88.dp), style = style, textAlign = TextAlign.End) }
    }
}

@Composable
private fun HarpyScope.Done(step: RestoreStep.Done, onHome: () -> Unit, onChoose: () -> Unit, onContinue: () -> Unit) {
    val sync by sync().state.collectAsStateWithLifecycle()
    Text("Your records are back", style = MaterialTheme.typography.titleLarge)
    Quiet("Harpy is as it was ${step.info.madeAt.asMoment()}.")
    if (data.invoices.isNotEmpty()) {
        Quiet("If you sent any invoices after that, add them again before making new ones, so that no number is used twice. The next invoice will be ${DocumentKind.INVOICE.number(data.settings.nextInvoiceNumber)}, which you can change in Settings.")
    }
    if (step.canUndo) Quiet("What was on this phone before is kept for 30 days. To put it back, open Backup and restore.")
    if (sync.question != null) {
        Quiet("Your website still has the records from before, and nothing goes there until you choose which ones to keep on both.")
        WideButton("Choose which records to keep", onChoose)
        OutlinedButton(onHome, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Not now") }
    } else if (step.canContinueThere) {
        Quiet("This phone isn't being backed up yet. Harpy can keep the same file up to date from now on.")
        WideButton("Keep this backup up to date", onContinue)
        OutlinedButton(onHome, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Not now") }
    } else {
        WideButton("Go to Home", onHome)
    }
}
