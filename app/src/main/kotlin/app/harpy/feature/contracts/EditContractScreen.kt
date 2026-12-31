package app.harpy.feature.contracts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.Contract
import app.harpy.data.ContractKind
import app.harpy.data.ContractStatus
import app.harpy.data.ContractWording
import app.harpy.domain.asShortDate
import app.harpy.feature.clients.nameAndBusiness
import app.harpy.feature.invoices.bookingsToChoose
import app.harpy.feature.invoices.goesToAnother
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings

/** [id] 0 is a new contract, written from the booking when there is one. */
@Composable
fun HarpyScope.EditContractScreen(id: Long, bookingId: Long?, clientId: Long?) {
    val stored = data.contract(id)
    if (id != 0L && stored?.status != ContractStatus.DRAFT) return

    val original by rememberDraft { stored ?: data.newContract(bookingId, clientId, today) }
    var draft by rememberDraft { original }
    // The wording Harpy last filled in. While nobody has changed it, it can follow the choices above it.
    var filled by rememberSaveable { mutableStateOf(if (stored == null) original.clauses else data.draftClauses(original)) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    fun choose(changed: Contract) {
        val fresh = data.draftClauses(changed)
        draft = if (draft.clauses == filled) changed.copy(clauses = fresh) else changed
        filled = fresh
    }

    fun save() {
        tried = true
        if (draft.clientId == 0L || saving) return
        saving = true
        val contract = catchUp(original, draft, stored).let { it.copy(clauses = clausesOf(it.clauses).stored()) }
        write(then = { saved: Long -> if (id == 0L) replaceWith(Routes.contract(saved)) else back() }) { contracts().save(contract) }
    }

    Screen(
        if (id == 0L) "New contract" else "Edit contract", rememberDiscardGuard(draft != original && !saving, ::back),
        bottomBar = { SaveBar { save() } },
    ) { padding ->
        ScrollBody(padding) {
            ChoiceChips(draft.kind, ContractKind.entries, { it.label }, { choose(draft.copy(kind = it)) })
            if (data.clients.isEmpty()) {
                ListRow("Add a client first", detail = "A contract needs someone to sign it.", string = MaterialTheme.strings.warning, onClick = { go(Routes.editClient()) })
            } else {
                ChoiceField(
                    "Client", draft.clientId, data.clients.map { it.id }, { data.client(it)?.nameAndBusiness.orEmpty() },
                    { chosen -> choose(draft.copy(clientId = chosen)) },
                    error = if (tried && draft.clientId == 0L) "Choose a client" else "",
                )
            }
            val bookings = data.bookingsToChoose(draft.clientId, draft.bookingId)
            if (bookings.isNotEmpty()) {
                ChoiceField(
                    "Booking", data.booking(draft.bookingId), listOf<Booking?>(null) + bookings,
                    { if (it == null) "Not for a booking" else "${data.titleOf(it)}, ${it.date.asShortDate(today)}" },
                    { choose(draft.copy(bookingId = it?.id, clientId = if (draft.clientId == 0L) it?.contactId ?: 0 else draft.clientId, kind = if (it == null) draft.kind else kindFor(it))) },
                )
            }
            val another = data.goesToAnother(listOfNotNull(data.booking(draft.bookingId)), draft.clientId, "contract")
            if (another.isNotEmpty()) Text(another, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionTitle("Wording") {
                if (draft.clauses != filled) TextButton(onClick = { draft = draft.copy(clauses = filled) }) { Text("Start again") }
            }
            val blanks = clausesOf(draft.clauses).blanks()
            Text(
                if (blanks > 0) "Tap a part to change it. Fill in the blanks shown as $BLANK before anyone signs." else "Tap a part to change it.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ClauseEditor(clausesOf(draft.clauses)) { draft = draft.copy(clauses = it.kept()) }
            Text(NOT_LEGAL_ADVICE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The usual wording that every new contract of this [kind] starts from. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HarpyScope.WordingScreen(kind: ContractKind) {
    val original by rememberDraft { data.wordingFor(kind) }
    var draft by rememberDraft { original }
    var resetting by rememberSaveable { mutableStateOf(false) }

    Screen(
        "Usual wording", rememberDiscardGuard(draft != original, ::back),
        bottomBar = { SaveBar { write(then = { _: Unit -> back() }) { contracts().save(ContractWording(kind, draft.stored())) } } },
    ) { padding ->
        ScrollBody(padding) {
            Text(kind.label, style = MaterialTheme.typography.headlineSmall)
            Text("New contracts start with this. Contracts you've already written won't change.", style = MaterialTheme.typography.bodyMedium)
            Text(NOT_LEGAL_ADVICE, style = MaterialTheme.typography.bodyMedium)
            Panel {
                Text("Words in [brackets] are filled in from the booking. You can use:", style = MaterialTheme.typography.bodyMedium)
                Text(Detail.entries.joinToString("   ") { it.token }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            ClauseEditor(draft, offerDetails = true) { draft = it }
            if (data.contractWordings.any { it.kind == kind }) {
                TextButton(onClick = { resetting = true }) { Text("Go back to Harpy's starting wording") }
            }
        }
    }
    if (resetting) {
        ConfirmDialog(
            "Go back to the starting wording?", "Your own wording for this kind of contract will be removed.",
            "Go back", { resetting = false; write(then = { _: Unit -> back() }) { contracts().forgetWording(kind) } }, { resetting = false },
        )
    }
}

/** Keeps empty parts while they are being typed; [stored] drops them when it is time to save. */
private fun List<Clause>.kept(): String = kotlinx.serialization.json.Json.encodeToString(this)

/** Shows each part as it reads, and opens one at a time for editing. */
@Composable
private fun ClauseEditor(clauses: List<Clause>, offerDetails: Boolean = false, onChange: (List<Clause>) -> Unit) {
    var open by rememberSaveable { mutableIntStateOf(-1) }
    clauses.forEachIndexed { i, clause ->
        fun change(new: Clause) = onChange(clauses.toMutableList().also { it[i] = new })
        Panel(if (i == open) Modifier else Modifier.clickable(onClickLabel = "Change", role = Role.Button) { open = i }) {
            if (i != open) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}. ${clause.heading}".trim(), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Text(marked(clause.text), style = MaterialTheme.typography.bodyMedium)
            } else {
                Field("Heading", clause.heading, { change(clause.copy(heading = it)) })
                Field("Wording", clause.text, { change(clause.copy(text = it)) }, lines = 4)
                if (offerDetails) DetailChips { change(clause.copy(text = "${clause.text.trimEnd()} $it".trim())) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { open = -1; onChange(clauses.filterIndexed { n, _ -> n != i }) }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { open = -1 }) { Text("Done") }
                }
            }
        }
    }
    FilledTonalButton({ onChange(clauses + Clause()); open = clauses.size }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("+ Add a part") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailChips(onPick: (String) -> Unit) = Column {
    Text("Add a detail to the end", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Detail.entries.forEach { detail -> SuggestionChip(onClick = { onPick(detail.token) }, label = { Text(detail.label) }) }
    }
}

/** Picks out the blanks and the words in brackets. */
@Composable
internal fun marked(text: String) = buildAnnotatedString {
    val missing = SpanStyle(MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
    val detail = SpanStyle(MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    var from = 0
    Regex("_{4,}|\\[[^\\[\\]]+]").findAll(text).forEach { match ->
        append(text.substring(from, match.range.first))
        withStyle(if (match.value.startsWith("_")) missing else detail) { append(match.value) }
        from = match.range.last + 1
    }
    append(text.substring(from))
}
