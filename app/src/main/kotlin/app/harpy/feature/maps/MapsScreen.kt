package app.harpy.feature.maps

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harpy.data.HarpyData
import app.harpy.feature.email.PasswordField
import app.harpy.feature.email.Step
import app.harpy.feature.email.openWebLink
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** For the row in Settings. */
fun HarpyData.mapsSummary(): String = when {
    settings.mapsKey.isEmpty() -> "Fill in a venue's address and the travel by themselves"
    driveStart().isEmpty() -> "Connected. Add where you set off from."
    else -> "Connected, setting off from ${driveStart()}"
}

/** Where the harpist gives Harpy a key to Google Maps, or takes it back. */
@Composable
fun HarpyScope.MapsScreen() {
    var again by rememberSaveable { mutableStateOf(false) }
    val connected = data.settings.mapsKey.isNotEmpty()
    Screen("Google Maps", ::back) { padding ->
        ScrollBody(padding) {
            if (connected && !again) Connected(onAgain = { again = true }) else Connect { again = false }
            if (connected && again) TextButton(onClick = { again = false }) { Text("Keep the key I have") }
            Quiet("Google gets the venues and addresses you type, where you set off from, and when you need to be there. It doesn't get your clients' names or what you charge. The key syncs to your website, and isn't in Harpy's backups.")
        }
    }
}

/** From developers.google.com/maps/demo-key, checked in December 2026. */
@Composable
private fun HarpyScope.Connect(onConnected: () -> Unit) {
    val maps = googleMaps()
    val scope = rememberCoroutineScope()
    // Kept out of saved state, which Android writes to the phone's storage.
    var key by remember { mutableStateOf("") }
    var tried by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var troubles by remember { mutableStateOf(emptyList<MapsTrouble>()) }

    Text("Harpy can fill in a venue's address and work out the drive there by itself. It asks Google Maps, and Google wants you to have a key of your own for that.", style = MaterialTheme.typography.bodyLarge)
    Panel {
        Step(1, "Open Google's page and press “Get a Demo Key”. Sign in with your own Google account. You don't need a card.", MapsPages.DEMO, "Open Google's page")
        Step(2, "Agree to Google's terms and copy the key, which is a long line of letters and numbers.")
        Step(3, "Paste it below.")
    }
    if (troubles.isNotEmpty()) Panel {
        Text("That didn't work", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
        PutRight(troubles)
    }
    PasswordField("Google Maps key", key, { key = it }, error = if (tried && key.isBlank()) "Paste the key here." else "", what = "key")
    Button(
        onClick = {
            tried = true
            if (key.isBlank() || busy) return@Button
            busy = true
            troubles = emptyList()
            val given = key.filterNot { it.isWhitespace() }
            scope.launch {
                troubles = withContext(Dispatchers.IO) { maps.check(given) }
                busy = false
                if (troubles.isEmpty()) write(then = { _: Unit -> onConnected() }) { settings().setMapsKey(given) }
            }
        },
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(if (busy) "Checking the key" else "Connect Google Maps") }
    Quiet("It's free, with up to 100 look-ups of each kind a day, and Google means it for trying things out. Once it's connected, Harpy shows you how to keep it.")
}

/** From developers.google.com/maps/billing-and-pricing, checked in December 2026. */
@Composable
private fun HarpyScope.Connected(onAgain: () -> Unit) {
    val maps = googleMaps()
    val key = data.settings.mapsKey
    val start = data.driveStart()
    var asking by rememberSaveable { mutableStateOf(false) }
    var disconnecting by rememberSaveable { mutableStateOf(false) }
    var checks by remember { mutableIntStateOf(0) }
    var troubles by remember { mutableStateOf<List<MapsTrouble>?>(null) }
    LaunchedEffect(key, checks) {
        troubles = null
        troubles = withContext(Dispatchers.IO) { maps.check(key) }
    }

    Panel {
        val found = troubles
        when {
            found == null -> Text("Checking your key", style = MaterialTheme.typography.titleSmall)
            found.isEmpty() -> Text("Connected and working", style = MaterialTheme.typography.titleSmall)
            else -> {
                Text("Google Maps isn't working", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                PutRight(found)
                TextButton(onClick = { checks++ }) { Text("Check again") }
            }
        }
        Text("On a new booking, type the venue and choose it from the list. Harpy fills in the address, the travel and the return trip.", style = MaterialTheme.typography.bodyLarge)
    }
    ListRow("Where you set off from", detail = start.ifEmpty { "Harpy needs this to work out the drive" }, onClick = { asking = true })

    SectionTitle("Keep it for good")
    Text(
        "Google's demo key is for trying things out. To use it for work, Google wants a billing account with a card. Harpy's look-ups are free until you make more than 5,000 in a month, and with a limit it can't come to that.",
        style = MaterialTheme.typography.bodyLarge,
    )
    Panel {
        Step(1, "Add a billing account to your key. Choose “Pay as you go”, which has no monthly fee. You don't need a subscription.", MapsPages.KEEP, "Add a billing account")
        Step(2, "Set a limit of 100 requests a day on ${MapsPart.PLACES.label}, ${MapsPart.ADDRESSES.label} and ${MapsPart.DRIVES.label}.", MapsPages.LIMITS, "Open your limits")
        Step(3, "Restrict the key to those three, so that it's no use to anyone else. Application restrictions stay on None.", MapsPages.KEYS, "Open your keys")
    }
    TextButton(onClick = onAgain) { Text("Use another key") }
    TextButton(onClick = { disconnecting = true }) { Text("Disconnect Google Maps", color = MaterialTheme.colorScheme.error) }

    if (asking) StartDialog { asking = false }
    if (disconnecting) ConfirmDialog(
        "Disconnect Google Maps?", "Harpy forgets the key, here and on your website. The addresses and travel you have stay. To be sure nobody else can use the key, delete it on Google's page too.", "Disconnect",
        onConfirm = { disconnecting = false; write { settings().setMapsKey("") } }, onDismiss = { disconnecting = false },
    )
}

/** What is wrong, each with Google's page for putting it right. */
@Composable
private fun PutRight(troubles: List<MapsTrouble>) {
    val context = LocalContext.current
    troubles.forEach { trouble ->
        Text(trouble.text, style = MaterialTheme.typography.bodyLarge)
        trouble.page?.let { (page, label) -> TextButton(onClick = { context.openWebLink(page) }) { Text(label) } }
    }
}
