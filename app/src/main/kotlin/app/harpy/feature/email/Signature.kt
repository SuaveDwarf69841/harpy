package app.harpy.feature.email

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.harpy.data.Settings
import app.harpy.ui.Field
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope

/**
 * What goes under every email that Harpy sends by itself. Outlook and other email apps add their own
 * signature only to what is written in them, and don't let Harpy read it. [onSaved] is given the new one.
 */
@Composable
fun HarpyScope.SignatureDialog(onClose: () -> Unit, onSaved: (String) -> Unit = {}) {
    var typed by rememberSaveable { mutableStateOf(data.settings.emailSignature) }
    FormDialog(
        "Your signature", onClose = onClose,
        onSave = {
            val signature = typed.trim()
            write(then = { _: Unit -> onClose(); onSaved(signature) }) { settings().update((settings().get() ?: Settings()).copy(emailSignature = signature)) }
        },
    ) {
        Text("This goes under emails you send from Harpy. Type it the way it looks in your email app, or copy it from an email you've sent.", style = MaterialTheme.typography.bodyMedium)
        Field("Signature", typed, { typed = it }, lines = 4, help = "Words only, without pictures")
    }
}

/** For while there is none, wherever an email that Harpy sends can be seen. */
@Composable
fun HarpyScope.SignatureOffer(onSaved: (String) -> Unit = {}) {
    var open by rememberSaveable { mutableStateOf(false) }
    Text("The signature in your email app isn't added to emails you send from Harpy.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = { open = true }) { Text("Add a signature") }
    if (open) SignatureDialog(onClose = { open = false }, onSaved = onSaved)
}
