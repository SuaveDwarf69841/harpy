package app.harpy.feature.gigs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harpy.HarpyApp
import app.harpy.data.CountSource
import app.harpy.data.Gig
import app.harpy.domain.asShortDate
import app.harpy.feature.email.PasswordField
import app.harpy.feature.email.Step
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import kotlinx.coroutines.launch

@Composable
internal fun gigLinks(): GigLinks = (LocalContext.current.applicationContext as HarpyApp).gigLinks

/** For the row in Settings. */
@Composable
fun gigLinksSummary(): String {
    val state by gigLinks().state.collectAsState()
    val on = listOfNotNull(if (state.humanitix) "Humanitix" else null, state.instagram?.let { "@$it" })
    return if (on.isEmpty()) "Bring in ticket sales and likes by themselves" else "Connected to ${on.joinToString(" and ")}"
}

/** Where the harpist gives Harpy a key to each website, or takes it back. */
@Composable
fun HarpyScope.GigLinksScreen() {
    val state by gigLinks().state.collectAsState()
    Screen("Humanitix and Instagram", ::back) { padding ->
        ScrollBody(padding) {
            if (!state.ready) return@ScrollBody
            Text("Harpy can keep the numbers for your gigs up to date by itself. Each website gives you a key for that.", style = MaterialTheme.typography.bodyLarge)
            SectionTitle("Humanitix")
            if (state.humanitix) Connected(CountSource.HUMANITIX, "Harpy reads your ticket sales twice a day. Choose the event for each gig under Tickets and engagement.", state.trouble[CountSource.HUMANITIX])
            else Connect(CountSource.HUMANITIX, "API key") { HumanitixSteps() }
            SectionTitle("Instagram")
            val name = state.instagram
            if (name != null) Connected(CountSource.INSTAGRAM, "Connected to @$name. Harpy reads the numbers on your posts twice a day. Choose the post for each gig under Tickets and engagement.", state.trouble[CountSource.INSTAGRAM])
            else Connect(CountSource.INSTAGRAM, "Access token") { InstagramSteps() }
            SectionTitle("Facebook")
            Quiet("Facebook doesn't let an app like Harpy read who is going to your events, so you add those numbers yourself.")
        }
    }
}

@Composable
private fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** From help.humanitix.com and developer.humanitix.com, checked in December 2026. */
@Composable
private fun HumanitixSteps() {
    Panel {
        Step(1, "Open the API keys page in your Humanitix account. Only the account's owner can see it.", "https://console.humanitix.com/console/account/advanced/api-key", "Open API keys")
        Step(2, "Make a key called Harpy. Let it read events and tickets, and nothing else.")
        Step(3, "Copy it straight away, because Humanitix only shows it once. Then paste it below.")
    }
    Quiet("The key stays on this phone and isn't in Harpy's backups. Harpy keeps how many tickets sold, for how much, and how many people came in. It doesn't keep anybody's name.")
}

/** From Meta's "Get started" page for the Instagram API with Instagram Login, checked in December 2026. */
@Composable
private fun InstagramSteps() {
    Panel {
        Step(1, "Your Instagram account has to be a Business or Creator one.")
        Step(2, "Sign in to Meta for Developers and create an app. Choose Business as its type. It's only for your own account, so Meta doesn't need to review it.", "https://developers.facebook.com/apps/", "Open Meta for Developers")
        Step(3, "In the app's menu, open Instagram, then “API setup with Instagram business login”.")
        Step(4, "Press “Generate token” beside your account and sign in to Instagram. Let it see your profile, posts and insights.")
        Step(5, "Copy the token and paste it below.")
    }
    Quiet("The token stays on this phone and isn't in Harpy's backups. It lasts 60 days, and Harpy renews it before then. Harpy only reads, and never posts.")
}

@Composable
private fun Connect(source: CountSource, label: String, steps: @Composable () -> Unit) {
    val links = gigLinks()
    val scope = rememberCoroutineScope()
    // Kept out of saved state, which Android writes to the phone's storage.
    var key by remember { mutableStateOf("") }
    var shown by rememberSaveable { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<OnlineTrouble?>(null) }
    if (!shown) {
        Quiet(if (source == CountSource.HUMANITIX) "Tickets sold, ticket money and check-ins." else "Likes, comments, shares and reach.")
        Button(onClick = { shown = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Connect ${source.label}") }
        return
    }
    steps()
    trouble?.let { TroubleText(source, it) }
    PasswordField(label, key, { key = it }, error = if (tried && key.isBlank()) "Paste the ${label.replaceFirstChar { if (label.startsWith("API")) it else it.lowercaseChar() }} here." else "", what = "key")
    Button(
        onClick = {
            tried = true
            if (key.isBlank() || busy) return@Button
            busy = true
            trouble = null
            scope.launch {
                trouble = links.connect(source, key)
                busy = false
            }
        },
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(if (busy) "Connecting" else "Connect ${source.label}") }
}

/** What went wrong with a website, in one paragraph. */
@Composable
internal fun TroubleText(source: CountSource, trouble: OnlineTrouble) = Text(
    listOf("${source.label}: ${trouble.problem.text}", trouble.detail).filter { it.isNotBlank() }.joinToString("\n"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
)

@Composable
private fun Connected(source: CountSource, words: String, trouble: OnlineTrouble?) {
    val links = gigLinks()
    val scope = rememberCoroutineScope()
    var asking by rememberSaveable { mutableStateOf(false) }
    Text(words, style = MaterialTheme.typography.bodyLarge)
    if (trouble != null) TroubleText(source, trouble)
    TextButton(onClick = { asking = true }) { Text(if (trouble?.problem?.needsKey == true) "Use another key" else "Disconnect ${source.label}") }
    if (asking) ConfirmDialog(
        "Disconnect ${source.label}?", "Harpy forgets the key and stops reading your numbers. The ones it has stay. To be sure nobody else can use the key, delete it on the website too.", "Disconnect",
        onConfirm = { asking = false; scope.launch { links.disconnect(source) } }, onDismiss = { asking = false },
    )
}

/** Something on a website that a gig can be matched with. */
private class Choice(val title: String, val detail: String, val day: Long?, val choose: (Gig) -> Gig)

/** Chooses which event or post is about [gig], from the ones on the website. [onChosen] comes once it is saved. */
@Composable
internal fun HarpyScope.ChooseDialog(gig: Gig, source: CountSource, onClose: () -> Unit, onChosen: () -> Unit) {
    val links = gigLinks()
    val found by produceState<Result<List<Choice>>?>(null, source) {
        value = if (source == CountSource.HUMANITIX) links.events().map { events ->
            events.map { event ->
                Choice(event.name, "", event.day) { it.copy(humanitixEvent = event.id, humanitixLink = event.link.ifEmpty { it.humanitixLink }, tickets = if (it.tickets == 0) event.capacity else it.tickets) }
            }
        } else links.posts().map { posts ->
            posts.map { post ->
                val counts = listOfNotNull(post.likes?.let { "$it ${if (it == 1) "like" else "likes"}" }, post.comments?.let { "$it ${if (it == 1) "comment" else "comments"}" })
                Choice(post.words.lineSequence().firstOrNull { it.isNotBlank() }?.take(MOST_WORDS) ?: "Post without words", counts.joinToString(", "), post.day) { it.copy(instagramLink = post.link) }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (source == CountSource.HUMANITIX) "Which event is it?" else "Which post is about it?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                val choices = found
                val trouble = choices?.exceptionOrNull() as? OnlineTrouble
                when {
                    choices == null -> { Quiet("Looking on ${source.label}"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    trouble != null -> TroubleText(source, trouble)
                    choices.getOrThrow().isEmpty() -> Text("There is nothing there yet. Make it on ${source.label} first.", style = MaterialTheme.typography.bodyLarge)
                    else -> choices.getOrThrow().forEach { choice ->
                        ListRow(choice.title, detail = listOf(choice.day?.asShortDate(today).orEmpty(), choice.detail).filter { it.isNotEmpty() }.joinToString("\n"), onClick = {
                            write<Long>(then = { onChosen() }) { gigs().save(choice.choose(gig)) }
                        })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

private const val MOST_WORDS = 90
