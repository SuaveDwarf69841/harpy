package app.harpy.feature.reminders

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.harpy.ui.Panel

/**
 * Asks to allow notifications. Shows nothing once they are allowed, so callers only check that
 * reminders are on. [onTurnOff] adds a way to say no to reminders altogether.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReminderPermissionCard(onTurnOff: (() -> Unit)? = null) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var allowed by remember { mutableStateOf(ReminderNotifications.canPost(context)) }
    // The person may have changed it in the phone's settings.
    LifecycleResumeEffect(Unit) {
        allowed = ReminderNotifications.canPost(context)
        onPauseOrDispose { }
    }

    fun openPhoneSettings() = context.startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    fun mayAskAgain() = Build.VERSION.SDK_INT >= 33 && activity != null &&
        ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)

    var couldAskBefore by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = ReminderNotifications.canPost(context)
        // After two refusals Android stops showing its question, and only the phone's settings can change it.
        if (!granted && !couldAskBefore && !mayAskAgain()) openPhoneSettings()
    }

    if (allowed) return
    Panel {
        Text("Reminders can't reach you yet", style = MaterialTheme.typography.titleSmall)
        Text(
            "Allow notifications and Harpy will tell you about tomorrow's bookings, packing and late payments.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    couldAskBefore = mayAskAgain()
                    if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else openPhoneSettings()
                },
            ) { Text("Allow notifications") }
            if (onTurnOff != null) TextButton(onClick = onTurnOff) { Text("Turn reminders off") }
        }
    }
}
