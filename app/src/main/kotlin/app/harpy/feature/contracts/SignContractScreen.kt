package app.harpy.feature.contracts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.harpy.data.ContractStatus
import app.harpy.feature.paper.Signature
import app.harpy.feature.paper.SignaturePad
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings
import java.time.LocalTime

private enum class Turn { HARPIST, CLIENT, DONE }

/**
 * The harpist signs, then hands the phone to the client, who reads the agreement and signs it.
 * An electronic signature should show who signed, that they meant to, and that they agreed to sign
 * this way (Electronic Transactions Act 1999, section 10), so the client gives their name, ticks a
 * plain statement and draws a signature, and the date and time are kept.
 */
@Composable
fun HarpyScope.SignContractScreen(id: Long) {
    val contract = data.contract(id) ?: return
    val clauses = clausesOf(contract.clauses)
    var turn by rememberSaveable { mutableStateOf(Turn.HARPIST) }
    // Signed from another way in, or unfinished: there is nothing to sign here.
    if (turn != Turn.DONE && (contract.status != ContractStatus.DRAFT || clauses.blanks() > 0)) return

    var harpistName by rememberSaveable { mutableStateOf(contract.harpistName.ifBlank { data.settings.businessName }) }
    var harpistInk by rememberSaveable { mutableStateOf(data.branding.signature) }

    when (turn) {
        Turn.HARPIST -> HarpistTurn(harpistName, { harpistName = it }, harpistInk, { harpistInk = it }) {
            if (harpistInk != data.branding.signature) write<Unit> { contracts().saveSignature(harpistInk) }
            turn = Turn.CLIENT
        }
        Turn.CLIENT -> ClientTurn(clauses, data.client(contract.clientId)?.name.orEmpty(), { turn = Turn.HARPIST }) { name, ink ->
            val now = LocalTime.now()
            val signed = contract.copy(
                signerName = name.trim(), signature = ink, signedDate = today, signedMinute = now.hour * 60 + now.minute,
                harpistName = harpistName.trim(), harpistSignature = harpistInk,
            )
            write(then = { _: Unit -> turn = Turn.DONE }) { signContract(signed) }
        }
        Turn.DONE -> Done(contract.signerName)
    }
}

@Composable
private fun HarpyScope.HarpistTurn(name: String, onName: (String) -> Unit, ink: String, onInk: (String) -> Unit, onNext: () -> Unit) {
    var tried by rememberSaveable { mutableStateOf(false) }
    val signature = Signature.decode(ink)
    Screen("You sign first", ::back, bottomBar = {
        SaveBar("Next: your client signs") {
            tried = true
            if (name.isNotBlank() && signature.isReal) onNext()
        }
    }) { padding ->
        ScrollBody(padding) {
            Text("Harpy remembers your signature for next time. Your client signs on the next screen.", style = MaterialTheme.typography.bodyLarge)
            Field("Your name", name, onName, capitals = KeyboardCapitalization.Words, error = if (tried && name.isBlank()) "Enter your name" else "")
            SignaturePad(signature, { onInk(it.encode()) }, if (tried && !signature.isReal) "Sign in the box" else "")
        }
    }
}

@Composable
private fun ClientTurn(clauses: List<Clause>, clientName: String, onBack: () -> Unit, onSigned: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(clientName) }
    var ink by rememberSaveable { mutableStateOf("") }
    var agreed by rememberSaveable { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var signing by rememberSaveable { mutableStateOf(false) }
    val signature = Signature.decode(ink)
    val leave = { if (signature.isEmpty) onBack() else leaving = true }
    BackHandler(onBack = leave)

    Screen("Please read and sign", leave, bottomBar = {
        SaveBar("Sign the agreement") {
            tried = true
            if (name.isNotBlank() && agreed && signature.isReal && !signing) {
                signing = true
                onSigned(name, ink)
            }
        }
    }) { padding ->
        ScrollBody(padding) {
            ClauseText(clauses)
            SectionTitle("Your signature")
            Field("Your full name", name, { name = it }, capitals = KeyboardCapitalization.Words, error = if (tried && name.isBlank()) "Enter your name" else "")
            Row(
                Modifier.fillMaxWidth().toggleable(agreed, role = Role.Checkbox) { agreed = it }.heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(agreed, onCheckedChange = null)
                Text("I've read this agreement, I agree to it, and I'm happy to sign it on this screen.", style = MaterialTheme.typography.bodyLarge)
            }
            if (tried && !agreed) Text("Tick this if you agree", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            SignaturePad(signature, { ink = it.encode() }, if (tried && !signature.isReal) "Sign in the box" else "")
        }
    }
    if (leaving) {
        ConfirmDialog("Stop signing?", "This signature won't be kept.", "Stop", { leaving = false; onBack() }, { leaving = false }, "Keep signing")
    }
}

@Composable
private fun HarpyScope.Done(name: String) = Screen("Signed", ::back, bottomBar = { SaveBar("Done", ::back) }) { padding ->
    Column(
        Modifier.fillMaxSize().padding(padding).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(72.dp), tint = MaterialTheme.strings.good)
        Text("Thank you${name.substringBefore(' ').let { if (it.isBlank()) "" else ", $it" }}", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text("Please hand the phone back. Your copy can be sent to you now.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}
