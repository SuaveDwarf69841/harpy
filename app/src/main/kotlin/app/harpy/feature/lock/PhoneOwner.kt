package app.harpy.feature.lock

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/* Asks Android whether the person holding the phone is its owner. */

/** Whether a fingerprint or face is set up on this phone. */
@Suppress("DEPRECATION")
internal fun canUseFingerprint(context: Context): Boolean = when {
    Build.VERSION.SDK_INT >= 30 -> context.getSystemService(BiometricManager::class.java)?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
    Build.VERSION.SDK_INT >= 29 -> context.getSystemService(BiometricManager::class.java)?.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
    // Android 9 can only say that there is a sensor. If no finger is set up, its question closes and the PIN is there.
    else -> context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
}

/** Shows Android's own fingerprint or face question. Nothing happens if the person would rather use the PIN. */
internal fun askForFingerprint(context: Context, onOwner: () -> Unit): CancellationSignal {
    val cancel = CancellationSignal()
    val executor = context.mainExecutor
    BiometricPrompt.Builder(context)
        .setTitle("Open Harpy")
        .setNegativeButton("Use PIN", executor) { _, _ -> }
        .build()
        .authenticate(
            cancel, executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOwner()
            },
        )
    return cancel
}

/**
 * For a forgotten PIN: asks for the phone's own PIN, pattern or password, then calls [onOwner].
 * What it returns gives false when the phone has none to ask for.
 */
@Composable
internal fun rememberPhoneLock(onOwner: () -> Unit): () -> Boolean {
    val context = LocalContext.current
    val question = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (it.resultCode == Activity.RESULT_OK) onOwner() }
    return {
        try {
            phoneLockQuestion(context)?.let { question.launch(it); true } ?: false
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}

internal const val NO_PHONE_LOCK = "This phone has no screen lock of its own to check with. Add one in the phone's settings, then tap here again. Nothing in Harpy is lost."

/** Android's own screen for the phone's PIN, pattern or password. Null when the phone doesn't have one. */
@Suppress("DEPRECATION")
private fun phoneLockQuestion(context: Context): Intent? =
    context.getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent("Forgot your Harpy PIN?", "Unlock with your phone's own PIN, pattern or password to take the Harpy PIN off.")
