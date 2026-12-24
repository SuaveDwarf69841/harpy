package app.harpy.feature.contracts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Contract
import app.harpy.data.ContractKind
import app.harpy.data.ContractStatus
import app.harpy.domain.asLongDate
import app.harpy.domain.asShortDate
import app.harpy.feature.email.canEmail
import app.harpy.feature.email.paperEmailer
import app.harpy.feature.invoices.MoreMenu
import app.harpy.feature.invoices.asDates
import app.harpy.feature.paper.PaperScreen
import app.harpy.feature.paper.sendPaper
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.FirstFew
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.listPadding
import app.harpy.ui.strings
import kotlinx.coroutines.launch

@Composable
private fun ContractStatus.color(): Color = when (this) {
    ContractStatus.DRAFT -> MaterialTheme.strings.warning
    ContractStatus.SIGNED -> MaterialTheme.strings.good
    ContractStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Every contract, the ones still to be signed first, and the usual wording. */
@Composable
fun HarpyScope.ContractsScreen() = Screen(
    "Contracts", ::back,
    floatingAction = {
        if (data.contracts.isNotEmpty()) {
            ExtendedFloatingActionButton(text = { Text("New contract") }, icon = { Icon(Icons.Filled.Add, "New contract") }, onClick = { go(Routes.editContract()) })
        }
    },
) { padding ->
    val (waiting, others) = data.contracts.sortedByDescending { it.id }.partition { it.status == ContractStatus.DRAFT }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        if (data.contracts.isEmpty()) {
            item {
                EmptyState(
                    "No contracts yet", "Harpy writes the first draft from a booking. Your client can sign it on this phone, and you both keep a PDF.",
                    "New contract",
                ) { go(Routes.editContract()) }
            }
        }
        if (waiting.isNotEmpty()) item { SectionTitle("To sign") }
        items(waiting, key = { it.id }) { ContractRow(it) }
        if (others.isNotEmpty()) item { SectionTitle("Signed") }
        items(others, key = { it.id }) { ContractRow(it) }

        item { SectionTitle("Your usual wording") }
        items(ContractKind.entries) { kind ->
            ListRow(
                kind.label, detail = if (data.contractWordings.any { it.kind == kind }) "Your own wording" else "Harpy's starting wording",
                onClick = { go(Routes.wording(kind)) },
            )
        }
    }
}

@Composable
private fun HarpyScope.ContractRow(contract: Contract) {
    val event = data.booking(contract.bookingId)?.let { "${data.titleOf(it)}, ${it.date.asShortDate(today)}" }
    ListRow(
        data.client(contract.clientId)?.name.orEmpty(), detail = event ?: contract.kind.label,
        trailingDetail = when {
            contract.status == ContractStatus.CANCELLED -> contract.status.label
            contract.signedDate != null -> contract.signedDate.asShortDate(today)
            clausesOf(contract.clauses).blanks() > 0 -> "Not finished"
            else -> "Ready to sign"
        },
        string = contract.status.color(), onClick = { go(Routes.contract(contract.id)) },
    )
}

/** For the booking screen: its contract and whether it is signed, or the way to write one. Shows nothing where a contract is unlikely. */
@Composable
fun HarpyScope.BookingContractRow(booking: Booking) {
    val contract = data.contractFor(booking.id)
    if (contract == null) {
        val client = data.client(booking.clientId) ?: return
        if (booking.type == BookingType.LESSON || booking.date < today || booking.status == BookingStatus.CANCELLED) return
        ListRow("Contract", detail = "Write one for ${client.name} to sign", onClick = { go(Routes.editContract(bookingId = booking.id, clientId = booking.clientId)) })
    } else {
        ListRow(
            "Contract",
            detail = when {
                contract.bookingId == booking.id && data.missesDate(contract, today) -> "Doesn't mention ${booking.date.asLongDate()}"
                data.cancelledDates(contract, today).isNotEmpty() -> "Still gives a day that's cancelled"
                contract.status == ContractStatus.SIGNED -> contract.signedText()
                else -> "Ready to be signed"
            },
            trailing = contract.status.label, onClick = { go(Routes.contract(contract.id)) },
        )
    }
}

private enum class ContractAsk { NOTHING, PAPER, CANCEL, DELETE }

/** One contract: read it, sign it, send it. */
@Composable
fun HarpyScope.ContractScreen(id: Long) {
    val contract = data.contract(id) ?: return
    val isDraft = contract.status == ContractStatus.DRAFT
    val clauses = clausesOf(contract.clauses)
    val blanks = clauses.blanks()
    var asking by rememberSaveable { mutableStateOf(ContractAsk.NOTHING) }
    val send = contractSender(contract)

    Screen(
        "Contract", ::back,
        actions = {
            if (isDraft) IconButton(onClick = { go(Routes.editContract(id)) }) { Icon(Icons.Outlined.Edit, "Edit contract") }
            MoreMenu(
                listOfNotNull(
                    if (isDraft) "Mark as signed on paper" to { asking = ContractAsk.PAPER } else null,
                    if (contract.status == ContractStatus.SIGNED) "Cancel contract" to { asking = ContractAsk.CANCEL } else null,
                    "Make a copy" to {
                        val copy = contract.copy(id = 0, status = ContractStatus.DRAFT, date = today, signerName = "", signature = "", signedDate = null, signedMinute = 0, harpistName = "", harpistSignature = "")
                        write(then = { new: Long -> go(Routes.contract(new)) }) { contracts().save(copy) }
                    },
                    if (isDraft) "Delete contract" to { asking = ContractAsk.DELETE } else null,
                ),
            )
        },
        bottomBar = {
            when {
                isDraft && blanks > 0 -> SaveBar("Fill in what's missing") { go(Routes.editContract(id)) }
                isDraft -> SaveBar("Sign now, on this phone") { go(Routes.signContract(id)) }
                contract.status == ContractStatus.SIGNED -> SaveBar("Send the signed copy", send)
            }
        },
    ) { padding ->
        ScrollBody(padding) {
            Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(contract.status.label, style = MaterialTheme.typography.titleSmall, color = contract.status.color())
                Text(data.client(contract.clientId)?.name.orEmpty(), style = MaterialTheme.typography.headlineMedium)
                val next = when {
                    contract.signedDate != null -> contract.signedText()
                    blanks > 0 -> if (blanks == 1) "One detail is missing" else "$blanks details are missing"
                    else -> "Ready to sign"
                }
                Text(contract.kind.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(next, style = MaterialTheme.typography.bodyLarge)
            }
            QuickActions(
                listOfNotNull(
                    QuickAction("Preview", Icons.Outlined.Visibility) { go(Routes.contractPaper(id)) },
                    if (isDraft) QuickAction("Send to read", Icons.AutoMirrored.Outlined.Send, send) else null,
                ),
            )
            val covered = data.bookingsUnder(contract)
            FirstFew(covered, "Show all ${covered.size}") {
                ListRow(
                    data.titleOf(it), detail = listOf(it.date.asShortDate(today), it.venue).filter(String::isNotBlank).joinToString(", "),
                    string = MaterialTheme.strings.of(it.type), onClick = { go(Routes.booking(it.id)) },
                )
            }
            data.booking(contract.bookingId)?.takeIf { data.missesDate(contract, today) }?.let {
                val missing = "This contract doesn't mention ${it.date.asLongDate()}, the day of the booking."
                ListRow(
                    "Check the date", detail = if (isDraft) missing else "$missing To sign a new one, make a copy of it and change the date.",
                    string = MaterialTheme.strings.warning, onClick = if (isDraft) ({ go(Routes.editContract(id)) }) else null,
                )
            }
            data.cancelledDates(contract, today).takeIf { it.isNotEmpty() }?.let { days ->
                ListRow(
                    if (days.size == 1) "Check the date and the fee" else "Check the dates and the fee",
                    detail = "This contract still gives ${days.asDates()}, which ${if (days.size == 1) "is" else "are"} cancelled.",
                    string = MaterialTheme.strings.warning, onClick = { go(Routes.editContract(id)) },
                )
            }
            ClauseText(clauses)
            if (isDraft) Text(NOT_LEGAL_ADVICE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    val close = { asking = ContractAsk.NOTHING }
    when (asking) {
        ContractAsk.NOTHING -> {}
        ContractAsk.PAPER -> PaperSigningDialog(contract, close)
        ContractAsk.CANCEL -> ConfirmDialog(
            "Cancel this contract?", "It stays in your records, marked as cancelled. The booking and any invoice don't change.",
            "Cancel contract", { close(); write<Long> { contracts().save(contract.copy(status = ContractStatus.CANCELLED)) } }, close, "Keep it",
        )
        ContractAsk.DELETE -> ConfirmDialog(
            "Delete this contract?", "Nobody has signed it yet. $DELETED_NOTE",
            "Delete", { close(); delete("Contract, ${data.client(contract.clientId)?.name.orEmpty()}", then = ::back) { contracts().delete(contract) } }, close,
        )
    }
}

/** The numbered agreement, as text that can be enlarged and read aloud. */
@Composable
fun ClauseText(clauses: List<Clause>) = Panel {
    clauses.forEachIndexed { i, clause ->
        Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${i + 1}. ${clause.heading}".trim(), style = MaterialTheme.typography.titleSmall)
            Text(marked(clause.text), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun HarpyScope.contractSender(contract: Contract): () -> Unit {
    val client = data.client(contract.clientId)
    val email = paperEmailer(client)
    if (canEmail(client)) return { email(data.paperFor(contract), data.coverMessage(contract)) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            context.sendPaper(data.paperFor(contract), data.branding.logoFile, data.client(contract.clientId)?.email.orEmpty(), data.coverMessage(contract))
        }
    }
}

@Composable
fun HarpyScope.ContractPaperScreen(id: Long) {
    val contract = data.contract(id) ?: return
    PaperScreen("Contract", data.paperFor(contract), "Send as PDF", contractSender(contract))
}

/** For a client who signed a printed copy or sent back a scan. */
@Composable
private fun HarpyScope.PaperSigningDialog(contract: Contract, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(data.client(contract.clientId)?.name.orEmpty()) }
    var day by rememberSaveable { mutableLongStateOf(today) }
    FormDialog(
        "Signed on paper", canSave = name.isNotBlank(), onClose = onClose,
        onSave = {
            write<Unit> { signContract(contract.copy(signerName = name.trim(), signedDate = day)) }
            onClose()
        },
    ) {
        Text("Keep the paper copy or scan somewhere safe. Harpy only records that it was signed.", style = MaterialTheme.typography.bodyMedium)
        Field("Who signed it", name, { name = it })
        DateField("Date signed", day, { day = it })
    }
}
