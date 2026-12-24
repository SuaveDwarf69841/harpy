package app.harpy.feature.lock

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harpy.ui.ChoiceField
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SwitchRow
import app.harpy.ui.fieldColors
import app.harpy.ui.step
import kotlinx.coroutines.launch

private enum class Asking { NOTHING, SET, CHANGE, REMOVE }

/** Setting up the PIN. Everything here belongs to this phone and is kept straight away. */
@Composable
fun HarpyScope.AppLockScreen() {
    val context = LocalContext.current
    val lock = appLock()
    val settings by lock.settings.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf(Asking.NOTHING) }

    Screen("App lock", ::back) { padding ->
        ScrollBody(padding) {
            Text("Harpy can ask for a PIN before it opens, in case someone else picks up your phone.", style = MaterialTheme.typography.bodyLarge)
            val now = settings
            if (now == null) {
                Button(onClick = { asking = Asking.SET }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Set a PIN") }
            } else {
                ChoiceField("Lock when I leave Harpy", now.afterMinutes, (LOCK_AFTER + now.afterMinutes).distinct().sorted(), ::afterText, lock::setAfterMinutes)
                if (canUseFingerprint(context) || now.fingerprint) {
                    SwitchRow("Open with your fingerprint or face", now.fingerprint, lock::setFingerprint, help = "Uses what this phone already knows. The PIN still works.")
                }
                ListRow("Change the PIN", onClick = { asking = Asking.CHANGE })
                ListRow("Turn the lock off", onClick = { asking = Asking.REMOVE })
            }
            Text(
                "If you forget the PIN, tap \"Forgot your PIN?\" where it's asked for. Your phone's own PIN, pattern or password can take it off. Reminders and the home screen widget still show what's coming up. " +
                    "The lock belongs to this phone, so it isn't in your backups. To keep a backup private, give it a password.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    when (asking) {
        Asking.NOTHING -> {}
        Asking.REMOVE -> CurrentPinDialog(lock, "Turn the lock off", "Turn off", onRight = { lock.remove(); asking = Asking.NOTHING }) { asking = Asking.NOTHING }
        Asking.SET -> NewPinDialog(lock) { asking = Asking.NOTHING }
        Asking.CHANGE -> CurrentPinDialog(lock, "Change the PIN", "Next", onRight = { asking = Asking.SET }) { asking = Asking.NOTHING }
    }
}

private fun afterText(minutes: Int): String = when (minutes) {
    0 -> "Straight away"
    1 -> "After 1 minute"
    60 -> "After 1 hour"
    else -> "After $minutes minutes"
}

/** For the Settings screen. */
@Composable
fun appLockSummary(): String {
    val settings by appLock().settings.collectAsStateWithLifecycle()
    return if (settings == null) "Off" else "On"
}

@Composable
private fun CurrentPinDialog(lock: AppLock, title: String, next: String, onRight: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    FormDialog(
        title, save = next, canSave = pin.isNotEmpty() && !checking, onClose = onClose,
        onSave = {
            checking = true
            scope.launch {
                when (val result = lock.enter(pin)) {
                    PinResult.Right -> onRight()
                    PinResult.Wrong -> problem = "That's not your PIN"
                    is PinResult.Wait -> problem = "Too many tries. Wait ${waitText(result.seconds)}."
                }
                pin = ""
                checking = false
            }
        },
    ) {
        PinField("Your PIN now", pin, problem) { pin = it; problem = "" }
        val askPhone = rememberPhoneLock { lock.remove(); onClose() }
        var noPhoneLock by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { noPhoneLock = !askPhone() }) { Text("Forgot your PIN?") }
        if (noPhoneLock) Text(NO_PHONE_LOCK, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun NewPinDialog(lock: AppLock, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val pinProblem = if (AppLock.isUsable(pin)) "" else "Use ${PIN_LENGTH.first} to ${PIN_LENGTH.last} digits"
    val againProblem = if (pin == again) "" else "These don't match"
    FormDialog(
        "Choose a PIN", canSave = !saving, onClose = onClose,
        onSave = {
            tried = true
            if (pinProblem.isEmpty() && againProblem.isEmpty()) {
                saving = true
                scope.launch { lock.setPin(pin); onClose() }
            }
        },
    ) {
        PinField("New PIN", pin, if (tried) pinProblem else "", help = if (AppLock.isUsable(pin) && AppLock.isEasyToGuess(pin)) "That one is easy to guess" else "${PIN_LENGTH.first} to ${PIN_LENGTH.last} digits") { pin = it }
        PinField("The same PIN again", again, if (tried && pinProblem.isEmpty()) againProblem else "") { again = it }
    }
}

@Composable
private fun PinField(label: String, value: String, error: String, help: String = "", onChange: (String) -> Unit) {
    val under = error.ifEmpty { help }
    val step = step()
    TextField(
        value, { text -> onChange(text.filter { it in '0'..'9' }.take(PIN_LENGTH.last)) }, Modifier.fillMaxWidth().then(step.modifier), label = { Text(label) }, singleLine = true, colors = fieldColors(),
        isError = error.isNotEmpty(), supportingText = if (under.isEmpty()) null else ({ Text(under) }),
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = step.button), keyboardActions = step.actions,
    )
}
