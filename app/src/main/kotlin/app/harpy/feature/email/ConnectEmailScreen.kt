package app.harpy.feature.email

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.harpy.feature.reminders.ReminderPermissionCard
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.IntField
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.fieldColors
import app.harpy.ui.step
import app.harpy.ui.rememberDraft
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Connecting an account, and its settings afterwards. */
@Composable
fun HarpyScope.EmailSetupScreen() {
    val mail = mailbox()
    val state by mail.state.collectAsState()
    var again by rememberSaveable { mutableStateOf(false) }
    val signedIn = state.signIn as? SignIn.Done
    LaunchedEffect(signedIn) {
        if (signedIn == null) return@LaunchedEffect
        mail.signInSeen()
        again = false
    }
    // Followed here because the screen that asked for the sign-in is gone as soon as there is an account.
    var waiting by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.ready, state.account == null) {
        if (!state.ready) return@LaunchedEffect
        if (state.account == null) waiting = true else if (waiting) {
            waiting = false
            replaceWith(Routes.EMAIL)
        }
    }
    if (!state.ready || signedIn != null) return
    val account = state.account
    if (account == null || again || state.trouble?.problem?.needsSignIn == true) ConnectScreen(account, onConnected = { again = false }, onBack = { if (again) again = false else back() })
    else AccountScreen(account, onAgain = { again = true })
}

private enum class Step { ADDRESS, PASSWORD }

@Serializable
private data class Servers(val incoming: String = "", val incomingPort: Int = 993, val outgoing: String = "", val outgoingPort: Int = 465, val username: String = "")

@Composable
private fun HarpyScope.ConnectScreen(account: MailAccount?, onConnected: () -> Unit, onBack: () -> Unit) {
    val mail = mailbox()
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableStateOf(if (account == null) Step.ADDRESS else Step.PASSWORD) }
    var address by rememberSaveable { mutableStateOf(account?.address ?: data.settings.email.addresses().firstOrNull().orEmpty()) }
    var provider by rememberSaveable { mutableStateOf(account?.provider ?: MailProvider.OTHER) }
    // Kept out of saved state, which Android writes to the phone's storage.
    var password by remember { mutableStateOf("") }
    var servers by rememberDraft { Servers() }
    var serversShown by rememberSaveable { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<MailTrouble?>(null) }
    val state by mail.state.collectAsState()
    val context = LocalContext.current
    val signingIn = state.signIn == SignIn.Working

    fun next() {
        tried = true
        if (busy || !isAddress(address)) return
        busy = true
        scope.launch {
            provider = mail.identify(address)
            step = Step.PASSWORD
            tried = false
            busy = false
        }
    }

    fun openMicrosoft() {
        if (busy || signingIn) return
        busy = true
        scope.launch {
            mail.startSignIn(address, account?.name ?: data.settings.businessName)?.let(context::openSignInPage)
            busy = false
        }
    }

    fun connect() {
        tried = true
        if (busy || password.isBlank() || serversShown && (servers.incoming.isBlank() || servers.outgoing.isBlank())) return
        busy = true
        trouble = null
        scope.launch {
            // Google shows an app password in four groups, and the spaces aren't part of it.
            val given = if (provider.needsAppPassword) password.filterNot { it.isWhitespace() } else password
            val own = servers.takeIf { serversShown }
            trouble = mail.connect(
                address, given, provider, account?.name ?: data.settings.businessName, own?.let { MailHost(it.incoming.trim(), it.incomingPort) }, own?.let { MailHost(it.outgoing.trim(), it.outgoingPort) }, own?.username.orEmpty(),
            )
            busy = false
            if (trouble == null) onConnected() else if (provider == MailProvider.OTHER && trouble?.problem == MailProblem.NO_SERVER) serversShown = true
        }
    }

    Screen(
        if (account == null) "Connect your email" else "Sign in again",
        { if (step == Step.PASSWORD && account == null && !busy) { step = Step.ADDRESS; trouble = null; serversShown = false; mail.signInSeen() } else onBack() },
        bottomBar = {
            when {
                step == Step.ADDRESS -> SaveBar(if (busy) "Looking up your provider" else "Continue") { next() }
                provider == MailProvider.MICROSOFT -> if (mail.offers(provider)) SaveBar(if (signingIn) "Connecting" else "Sign in with Microsoft") { openMicrosoft() }
                else -> SaveBar(if (busy) "Connecting" else "Connect") { connect() }
            }
        },
    ) { padding ->
        ScrollBody(padding) {
            if (step == Step.ADDRESS) {
                Text("Read and answer clients in Harpy, with each conversation beside its booking. Use the email address you already have.", style = MaterialTheme.typography.bodyLarge)
                Field("Email address", address, { address = it }, keyboard = KeyboardType.Email, error = if (tried && !isAddress(address)) "Type your whole email address." else "")
                Quiet("Harpy talks straight to your email provider. The password and the email stay on this phone, and aren't in Harpy's backups.")
            } else {
                Text(address, style = MaterialTheme.typography.titleMedium)
                (trouble ?: (state.signIn as? SignIn.Failed)?.trouble)?.let { Trouble(it, provider) }
                when {
                    !mail.offers(provider) -> NotYet()
                    provider == MailProvider.MICROSOFT -> MicrosoftSteps(MailProvider.of(address) == MailProvider.MICROSOFT)
                    provider == MailProvider.GOOGLE -> GoogleSteps(MailProvider.of(address) == MailProvider.GOOGLE)
                    provider.needsAppPassword -> OtherAppPassword(provider)
                    else -> Text("Use the password you use for this address.", style = MaterialTheme.typography.bodyLarge)
                }
                if (provider != MailProvider.MICROSOFT) {
                    PasswordField(if (provider.needsAppPassword) "App password" else "Password", password, { password = it }, error = if (tried && password.isBlank()) "Add the password." else "")
                    if (provider == MailProvider.OTHER) {
                        if (serversShown) ServerFields(servers, tried) { servers = it }
                        else TextButton(onClick = { serversShown = true }) { Text("Fill in the server names myself") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Trouble(trouble: MailTrouble, provider: MailProvider) = Panel {
    Text("That didn't work", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
    val words = when {
        trouble.problem == MailProblem.WRONG_PASSWORD && provider.needsAppPassword -> "${provider.label} didn't accept that. Check that you pasted an app password, not your usual password, and that it was made for this address."
        trouble.problem == MailProblem.NO_SERVER -> "Harpy couldn't find the servers for this address. Check that you're online. If you are, whoever set up your website can tell you the IMAP and SMTP server names to fill in below."
        else -> trouble.problem.text
    }
    Text(words, style = MaterialTheme.typography.bodyLarge)
    if (trouble.detail.isNotBlank()) Quiet("${if (provider == MailProvider.MICROSOFT) "Microsoft" else "The provider"} said: ${trouble.detail}")
}

/** One step of getting a key from a website, with the page to do it on. */
@Composable
internal fun Step(number: Int, text: String, link: String? = null, linkText: String = "") {
    val context = LocalContext.current
    Column {
        Text("$number. $text", style = MaterialTheme.typography.bodyLarge)
        if (link != null) TextButton(onClick = { context.openWebLink(link) }) { Text(linkText) }
    }
}

/** From support.google.com/accounts/answer/185833, checked in December 2026. */
@Composable
private fun GoogleSteps(personal: Boolean) {
    Text(if (personal) "Google asks for an app password, which is a separate password only for Harpy." else "Google runs the email for this address. It asks for an app password, which is a separate password only for Harpy.", style = MaterialTheme.typography.bodyLarge)
    Panel {
        Step(1, "Turn on 2-Step Verification for your Google account, if it isn't on already.", "https://myaccount.google.com/signinoptions/two-step-verification", "Open 2-Step Verification")
        Step(2, "Make an app password and call it Harpy. Google shows you 16 letters.", "https://myaccount.google.com/apppasswords", "Open app passwords")
        Step(3, "Copy the 16 letters and paste them below.")
    }
    Quiet(
        "Harpy never sees your Google password. If you change that password, Google cancels this one and you'll need to make another." +
            if (personal) "" else " If Google says app passwords aren't available, whoever manages this account has to allow them.",
    )
}

@Composable
private fun OtherAppPassword(provider: MailProvider) {
    val page = if (provider == MailProvider.APPLE) "https://support.apple.com/en-au/102654" else "https://help.yahoo.com/kb/SLN15241.html"
    val context = LocalContext.current
    Text("${provider.label} asks for an app password, which is a separate password only for Harpy. Make one in your account's security settings, then paste it below.", style = MaterialTheme.typography.bodyLarge)
    TextButton(onClick = { context.openWebLink(page) }) { Text("How to make one") }
}

@Composable
private fun MicrosoftSteps(personal: Boolean) {
    Text(
        (if (personal) "" else "Microsoft runs the email for this address. ") + "You sign in on Microsoft's own page, which opens in your browser. Harpy never sees your password.",
        style = MaterialTheme.typography.bodyLarge,
    )
    Text("Microsoft will ask whether Harpy may read and change your mail, and send mail as you. Harpy needs both, but only sends when you press Send.", style = MaterialTheme.typography.bodyLarge)
    Quiet(
        "Microsoft may call Harpy unverified, because it's a private app and not a company's." +
            if (personal) "" else " If it says you need approval, whoever manages this account has to allow Harpy.",
    )
}

@Composable
private fun NotYet() = Panel {
    Text("Outlook isn't ready yet", style = MaterialTheme.typography.titleSmall)
    Text(
        "Microsoft runs the email for this address, and it only lets apps in after they've been registered with it. Harpy hasn't been. You can still email clients from your usual app, using the Email button on each client.",
        style = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
internal fun PasswordField(label: String, value: String, onChange: (String) -> Unit, error: String, what: String = "password") {
    var visible by remember { mutableStateOf(false) }
    val step = step()
    TextField(
        value, onChange, Modifier.fillMaxWidth().then(step.modifier), label = { Text(label) }, singleLine = true, colors = fieldColors(), isError = error.isNotEmpty(),
        supportingText = if (error.isEmpty()) null else ({ Text(error) }),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None, imeAction = step.button), keyboardActions = step.actions,
        trailingIcon = { IconButton(onClick = { visible = !visible }) { Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (visible) "Hide $what" else "Show $what") } },
    )
}

@Composable
private fun ServerFields(servers: Servers, tried: Boolean, onChange: (Servers) -> Unit) {
    SectionTitle("Servers")
    Field("Incoming (IMAP) server", servers.incoming, { onChange(servers.copy(incoming = it)) }, keyboard = KeyboardType.Uri, error = if (tried && servers.incoming.isBlank()) "Add the server name." else "")
    IntField("Incoming port", servers.incomingPort, { onChange(servers.copy(incomingPort = it)) }, range = 1..65535, help = "Nearly always 993")
    Field("Outgoing (SMTP) server", servers.outgoing, { onChange(servers.copy(outgoing = it)) }, keyboard = KeyboardType.Uri, error = if (tried && servers.outgoing.isBlank()) "Add the server name." else "")
    IntField("Outgoing port", servers.outgoingPort, { onChange(servers.copy(outgoingPort = it)) }, range = 1..65535, help = "465 or 587")
    Field("Username", servers.username, { onChange(servers.copy(username = it)) }, keyboard = KeyboardType.Email, help = "Leave empty if it's your email address")
}

/** What the harpist can change once an account is connected. Each change is kept straight away. */
@Composable
private fun HarpyScope.AccountScreen(account: MailAccount, onAgain: () -> Unit) {
    val mail = mailbox()
    val scope = rememberCoroutineScope()
    var disconnecting by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(account.name) }
    var signing by rememberSaveable { mutableStateOf(false) }
    if (signing) SignatureDialog(onClose = { signing = false })
    Screen("Email settings", ::back) { padding ->
        ScrollBody(padding) {
            Panel {
                Text(account.address, style = MaterialTheme.typography.titleMedium)
                Quiet("Connected through ${account.provider.label.replaceFirstChar { if (account.provider == MailProvider.OTHER) it.lowercase() else it.toString() }}")
            }
            Field("Your name", name, { name = it; mail.change { account -> account.copy(name = it.trim()) } }, capitals = KeyboardCapitalization.Words, help = "What people see beside your address")
            ListRow("Signature", detail = data.settings.emailSignature.ifBlank { "None yet. The one in your email app isn't added to emails you send from Harpy." }, onClick = { signing = true })
            ChoiceField("Tell me about", account.alerts, MailAlerts.entries, { it.label }, { choice -> mail.change { it.copy(alerts = choice) } })
            if (account.alerts != MailAlerts.NEVER) {
                Quiet("Harpy checks about every half hour, a little less often when the phone is saving power.")
                ReminderPermissionCard()
            } else Quiet("Harpy looks for new email when you open it.")

            SectionTitle("What Harpy keeps")
            Text(
                "Harpy brings in the last two months and any older email you look for. It never deletes email from ${account.provider.label.replaceFirstChar { if (account.provider == MailProvider.OTHER) it.lowercase() else it.toString() }}.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text("Email isn't in Harpy's backups. On a new phone, sign in again and it comes back, except for drafts you haven't sent.", style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = onAgain) { Text("Sign in again") }
            TextButton(onClick = { disconnecting = true }) { Text("Disconnect email", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (disconnecting) {
        val drafts = mail.state.collectAsState().value.waiting.size
        ConfirmDialog(
            "Disconnect ${account.address}?",
            "Its email will be taken off this phone. Nothing is deleted from your provider." + if (drafts > 0) " ${if (drafts == 1) "One email that hasn't been sent" else "$drafts emails that haven't been sent"} will be lost." else "",
            "Disconnect", { disconnecting = false; scope.launch { back(); mail.disconnect() } }, { disconnecting = false },
        )
    }
}

@Composable
private fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
