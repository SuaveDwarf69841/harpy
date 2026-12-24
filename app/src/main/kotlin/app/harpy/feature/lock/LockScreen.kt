package app.harpy.feature.lock

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import app.harpy.HarpyApp
import app.harpy.ui.LightStatusBarIcons
import app.harpy.ui.LimitTextSize
import app.harpy.ui.strings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun appLock(): AppLock = (LocalContext.current.applicationContext as HarpyApp).lock

/**
 * Shows [content] unless Harpy is waiting for its PIN. Once shown, the content stays underneath, so
 * a half-filled form or a photo being taken isn't lost. The PIN goes in a window of its own,
 * because a dialog that was already open would otherwise stay on top of it.
 */
@Composable
fun Locked(content: @Composable () -> Unit) {
    val lock = appLock()
    val locked by lock.locked.collectAsStateWithLifecycle()
    var shown by rememberSaveable { mutableStateOf(!locked) }
    if (!locked) shown = true
    if (shown) {
        Box(if (locked) Modifier.clearAndSetSemantics {} else Modifier) {
            content()
            // The window with the PIN can come a moment later than this one.
            if (locked) Box(Modifier.matchParentSize().background(MaterialTheme.strings.hero))
        }
    }
    if (!locked) return
    val activity = LocalActivity.current
    if (shown) {
        Dialog(
            onDismissRequest = { activity?.moveTaskToBack(true) },
            DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { LockScreen(lock) }
    } else {
        BackHandler { activity?.moveTaskToBack(true) }
        LockScreen(lock)
    }
}

@Composable
internal fun LockScreen(lock: AppLock) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val settings by lock.settings.collectAsStateWithLifecycle()
    val length = settings?.digits ?: return
    var typed by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    var wait by remember { mutableLongStateOf(0) }
    var forgot by rememberSaveable { mutableStateOf(false) }
    val fingerprint = settings?.fingerprint == true && remember { canUseFingerprint(context) }

    fun check() {
        checking = true
        scope.launch {
            when (val result = lock.enter(typed)) {
                PinResult.Right -> {}
                PinResult.Wrong -> message = "That's not it. Try again."
                is PinResult.Wait -> { wait = result.seconds; message = "" }
            }
            typed = ""
            checking = false
        }
    }
    LaunchedEffect(wait) {
        if (wait > 0) { delay(1_000); wait-- }
    }
    val owner = LocalLifecycleOwner.current
    var asks by remember { mutableStateOf(0) }
    if (fingerprint && activity != null) {
        // Android closes its question when Harpy goes out of sight, so it is asked again each time.
        // Not each time it resumes: on some phones the question itself pauses Harpy, and it would never stop asking.
        LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { owner.lifecycle.withResumed { asks++ } } }
        DisposableEffect(asks) {
            val question = if (asks > 0) askForFingerprint(activity, lock::opened) else null
            onDispose { question?.cancel() }
        }
    }
    val phoneLock = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (it.resultCode == Activity.RESULT_OK) lock.remove() }

    // The clock and battery sit on dark green, in this window or in the dialog's own.
    val dialog = (LocalView.current.parent as? DialogWindowProvider)?.window
    if (dialog == null) LightStatusBarIcons() else SideEffect { WindowCompat.getInsetsController(dialog, dialog.decorView).isAppearanceLightStatusBars = false }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.strings.onHero) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.strings.hero).safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).widthIn(max = 360.dp).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Harpy is locked", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Text(
                    when {
                        wait > 0 -> "Too many tries. Wait ${waitText(wait)}."
                        message.isNotEmpty() -> message
                        else -> "Enter your PIN"
                    },
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                )
                Dots(typed.length, length)
                Keypad(
                    enabled = !checking && wait == 0L,
                    onDigit = { if (typed.length < length) { message = ""; typed += it; if (typed.length == length) check() } },
                    onBack = { typed = typed.dropLast(1) },
                    onFingerprint = if (fingerprint && activity != null) ({ asks++ }) else null,
                )
                TextButton(
                    onClick = { phoneLockQuestion(context)?.let(phoneLock::launch) ?: run { forgot = true } },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.strings.onHero),
                ) { Text("Forgot your PIN?") }
                if (forgot) {
                    Text(
                        "This phone has no screen lock of its own to check with. Add one in the phone's settings, then tap here again. Nothing in Harpy is lost.",
                        style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

internal fun waitText(seconds: Long): String = when {
    seconds >= 120 -> "${(seconds + 59) / 60} minutes"
    seconds > 60 -> "2 minutes"
    seconds == 60L -> "1 minute"
    else -> "$seconds ${if (seconds == 1L) "second" else "seconds"}"
}

@Composable
private fun Dots(filled: Int, length: Int) {
    val ink = LocalContentColor.current
    Row(
        Modifier.padding(vertical = 8.dp).clearAndSetSemantics { contentDescription = "$filled of $length digits" },
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        repeat(length) { i -> Box(Modifier.size(14.dp).background(ink.copy(alpha = if (i < filled) 1f else 0.28f), CircleShape)) }
    }
}

@Composable
private fun Keypad(enabled: Boolean, onDigit: (Char) -> Unit, onBack: () -> Unit, onFingerprint: (() -> Unit)?) = LimitTextSize(1.3f) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("123", "456", "789").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { digit -> Digit(digit, enabled, Modifier.weight(1f)) { onDigit(digit) } } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key(enabled = true, Modifier.weight(1f), onFingerprint) { if (onFingerprint != null) Icon(Icons.Outlined.Fingerprint, "Use your fingerprint or face", Modifier.size(30.dp)) }
            Digit('0', enabled, Modifier.weight(1f)) { onDigit('0') }
            Key(enabled, Modifier.weight(1f), onBack) { Icon(Icons.AutoMirrored.Outlined.Backspace, "Delete the last digit", Modifier.size(26.dp)) }
        }
    }
}

@Composable
private fun Digit(digit: Char, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Key(enabled, modifier.background(LocalContentColor.current.copy(alpha = if (enabled) 0.10f else 0.04f), MaterialTheme.shapes.large), onClick) {
        Text("$digit", style = MaterialTheme.typography.headlineMedium, color = LocalContentColor.current.copy(alpha = if (enabled) 1f else 0.4f))
    }

@Composable
private fun Key(enabled: Boolean, modifier: Modifier, onClick: (() -> Unit)?, content: @Composable () -> Unit) = Box(
    modifier.clip(MaterialTheme.shapes.large).then(if (onClick != null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick) else Modifier).heightIn(min = 60.dp),
    contentAlignment = Alignment.Center,
) { content() }
