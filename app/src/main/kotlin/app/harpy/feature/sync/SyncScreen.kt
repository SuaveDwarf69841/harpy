package app.harpy.feature.sync

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harpy.HarpyApp
import app.harpy.feature.backup.Quiet
import app.harpy.feature.backup.asMoment
import app.harpy.feature.reminders.Attention
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import kotlinx.coroutines.launch

@Composable
internal fun sync(): Sync = (LocalContext.current.applicationContext as HarpyApp).sync

/** For the row in Settings. */
@Composable
fun syncSummary(): String = sync().state.collectAsStateWithLifecycle().value.summary()

internal fun SyncState.summary(): String = when {
    !on -> "Use Harpy on your computer too"
    question != null -> "Waiting for your answer"
    trouble?.stops == true -> "Stopped"
    trouble != null && trouble != SyncTrouble.OFFLINE -> "Not working"
    syncedAt == 0L -> "Connecting"
    else -> "Last synced ${syncedAt.asMoment()}"
}

/** What Home should say about syncing, or null when there is nothing to do. */
@Composable
fun syncAttention(): Attention? = sync().state.collectAsStateWithLifecycle().value.attention(System.currentTimeMillis())

internal fun SyncState.attention(now: Long): Attention? {
    val days = (now - syncedAt) / 86_400_000L
    return when {
        !on -> null
        question != null -> Attention("Choose which records to keep", question.title, Routes.SYNC, urgent = true)
        trouble?.stops == true -> Attention("Syncing has stopped", trouble.text, Routes.SYNC, urgent = true)
        lockedYear != null -> Attention("A locked year has changed", "Something from the website changed your figures for ${lockedYear.label}.", Routes.SYNC, urgent = true)
        trouble != null && trouble != SyncTrouble.OFFLINE -> Attention("Syncing isn't working", trouble.text, Routes.SYNC)
        syncedAt > 0 && days >= 3 -> Attention("Not synced for $days days", "Changes made here aren't on the website yet.", Routes.SYNC)
        else -> null
    }
}

/** [link] is "address/code", from the button on the website. */
@Composable
fun HarpyScope.SyncScreen(link: String? = null) = Screen("Website and sync", ::back) { padding ->
    val sync = sync()
    val state by sync.state.collectAsStateWithLifecycle()
    // Once connected the link has done its work, and mustn't offer itself again after stopping.
    var used by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.on) { if (state.on) used = true }
    ScrollBody(padding) {
        if (!state.ready) return@ScrollBody
        val address = link?.substringBefore('/')?.let(::readAddress)
        val code = link?.substringAfter('/')?.let(::readCode)
        if (!state.on) {
            if (address != null && code != null && !used) ConnectTo(address, code) else Connect()
            return@ScrollBody
        }
        if (address != null && code != null && (address != state.host || showCode(code) != sync.code)) Panel {
            Text("This phone is already connected", style = MaterialTheme.typography.titleMedium)
            Quiet("To change to ${address.inPieces()}, stop syncing with ${state.host.orEmpty().inPieces()} first. Then use the button on the website again.")
        }
        state.question?.let { Ask(it, state) }
        state.lockedYear?.let { year ->
            Panel {
                Text("Something from the website changed ${year.label}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                Quiet("You locked that year. Check its figures against your tax return.")
                Button(onClick = { go(Routes.yearChecklist(year.endYear)) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Look at ${year.label}") }
                TextButton(onClick = { sync.lockedYearSeen() }) { Text("I've checked it") }
            }
        }
        if (state.question == null) Status(state)
        AnotherDevice(state.host.orEmpty())
        Stop()
    }
}

/** Lets a long address or code go on to the next line after a dot or a dash, rather than in the middle of a word. */
internal fun String.inPieces() = replace(Regex("[.-]"), "$0\u200B")

@Composable
private fun Working(busy: Boolean, text: String, doing: String) {
    if (busy) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
    Text(if (busy) doing else text)
}

/** Runs something slow, and keeps the words for what went wrong. */
private class Trying(private val run: (suspend () -> SyncTrouble?) -> Unit, val busy: Boolean, val problem: String) {
    operator fun invoke(work: suspend () -> SyncTrouble?) = run(work)
}

@Composable
private fun rememberTrying(): Trying {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf("") }
    return Trying({ work ->
        busy = true
        problem = ""
        scope.launch { problem = work()?.let { if (it == SyncTrouble.OFFLINE) CANT_REACH else it.text }.orEmpty(); busy = false }
    }, busy, problem)
}

private const val CANT_REACH = "Harpy can't reach that website. Check its address, and that this phone is online."

@Composable
private fun Problem(text: String) {
    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun Connect() {
    val sync = sync()
    val trying = rememberTrying()
    var website by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    var tried by rememberSaveable { mutableStateOf(false) }
    val address = readAddress(website)
    val code = readCode(typed) ?: readCode(website)
    Quiet("Your own Harpy website shows the same bookings, invoices and records on a computer. Whatever you change on one shows on the other.")
    Quiet("The easy way is to open the website on your computer, choose Set up sync, and point this phone's camera at the square it shows. If it's already set up, the square is in its settings, under Website and sync. You can also type what's under the square here.")
    Field("Website", website, { website = it }, keyboard = KeyboardType.Uri, help = "It ends in workers.dev, unless you chose your own", error = if (tried && address == null) "Type the website's address, such as harpy.example.com" else "")
    Field("Sync code", typed, { typed = it }, capitals = KeyboardCapitalization.Characters, help = "24 letters and numbers. The dashes don't matter.", error = if (tried && code == null) "That isn't a whole sync code. Check it and try again." else "")
    Problem(trying.problem)
    Button(
        onClick = { tried = true; if (address != null && code != null) trying { sync.connect(address, code) } },
        Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !trying.busy,
    ) { Working(trying.busy, "Connect", "Connecting") }
    WhatIsCopied()
}

/** Any app or web page can open this, so it never connects by itself, and says where the records would go. */
@Composable
private fun ConnectTo(address: String, code: String) {
    val sync = sync()
    val trying = rememberTrying()
    Panel {
        Text("Connect this phone to your website?", style = MaterialTheme.typography.titleMedium)
        LabelledText("Website", address.inPieces())
        Quiet("Only go on if this is your own Harpy website, and you've just opened it yourself.")
        Problem(trying.problem)
        Button(onClick = { trying { sync.connect(address, code) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !trying.busy) { Working(trying.busy, "Connect", "Connecting") }
    }
    WhatIsCopied()
}

@Composable
private fun WhatIsCopied() {
    SectionTitle("What is copied")
    Quiet("Everything in Harpy except your email, your PIN and pencil marks on sheet music. It's locked with the sync code before it leaves this phone, so only your own devices can read it.")
    Quiet("Photos and sheet music are copied too, so the first time is best on Wi-Fi.")
}

@Composable
private fun Status(state: SyncState) = Panel {
    val sync = sync()
    val trouble = state.trouble.takeUnless { state.busy }
    val left = state.filesLeft
    Text(
        when {
            trouble?.stops == true -> "Syncing has stopped"
            state.syncedAt == 0L -> if (state.busy) "Copying your records" else "Not synced yet"
            else -> "Last synced ${state.syncedAt.asMoment()}"
        },
        style = MaterialTheme.typography.titleMedium,
    )
    Quiet("With ${state.host.orEmpty().inPieces()}")
    if (left > 0) Quiet(if (left == 1) "1 photo or PDF still to copy" else "$left photos and PDFs still to copy")
    if (trouble != null) Problem(trouble.text)
    Button(onClick = { sync.again() }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.busy) { Working(state.busy, "Sync now", "Syncing") }
}

@Composable
private fun Ask(question: SyncQuestion, state: SyncState) = Panel {
    val sync = sync()
    var asking by rememberSaveable { mutableStateOf<Keep?>(null) }
    Text(question.title, style = MaterialTheme.typography.titleMedium)
    Quiet(question.text)
    if (state.trouble != null && !state.busy) Problem(state.trouble.text)
    Button(onClick = { asking = Keep.WEBSITE }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.busy) { Working(state.busy, "Use the website's records", "Working on it") }
    OutlinedButton(onClick = { asking = Keep.PHONE }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.busy) { Text("Use this phone's records") }
    when (asking) {
        null -> {}
        Keep.WEBSITE -> ConfirmDialog(
            "Use the website's records?", "They replace what's in Harpy on this phone. You can go back to this phone's records for 30 days, under Backup and restore.",
            confirm = "Use the website's", onConfirm = { asking = null; sync.answer(Keep.WEBSITE) }, onDismiss = { asking = null },
        )
        Keep.PHONE -> ConfirmDialog(
            "Use this phone's records?", "Whatever is only on the website is deleted, there and on your other devices.",
            confirm = "Use this phone's", onConfirm = { asking = null; sync.answer(Keep.PHONE) }, onDismiss = { asking = null },
        )
    }
}

@Composable
private fun AnotherDevice(host: String) {
    val sync = sync()
    var shown by rememberSaveable { mutableStateOf(false) }
    SectionTitle("Another computer or phone")
    if (!shown) {
        ListRow("Show the sync code", detail = "To see the same records on another device", onClick = { shown = true })
        return
    }
    Panel {
        Quiet("Open ${host.inPieces()} there, choose I have a code, and type this:")
        SelectionContainer { Text(sync.code.orEmpty().inPieces(), style = MaterialTheme.typography.titleLarge) }
        Quiet("Anyone with this code can see all of your records, so only share it with someone who helps run the business. Write it down somewhere safe too. If you lose this phone, it brings everything back on a new one.")
    }
}

@Composable
private fun Stop() {
    val sync = sync()
    val trying = rememberTrying()
    var asking by rememberSaveable { mutableStateOf("") }
    SectionTitle("Stop syncing")
    Problem(trying.problem)
    ListRow("Stop on this phone", detail = "Your records stay here and on the website", onClick = { if (!trying.busy) asking = "here" })
    ListRow("Stop everywhere", detail = "Your records stay here, and the online copy is deleted", onClick = { if (!trying.busy) asking = "everywhere" })
    when (asking) {
        "here" -> ConfirmDialog(
            "Stop syncing on this phone?", "Changes you make here won't show on the website, or the other way round. You can connect again with the same code.",
            confirm = "Stop syncing", onConfirm = { asking = ""; trying { sync.disconnect(everywhere = false) } }, onDismiss = { asking = "" },
        )
        "everywhere" -> ConfirmDialog(
            "Delete the online copy?", "Syncing stops on every device. Each one keeps the records it has now.",
            confirm = "Delete it", onConfirm = { asking = ""; trying { sync.disconnect(everywhere = true) } }, onDismiss = { asking = "" },
        )
    }
}
