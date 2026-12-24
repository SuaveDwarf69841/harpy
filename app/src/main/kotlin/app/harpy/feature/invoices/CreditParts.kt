package app.harpy.feature.invoices

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.harpy.data.DocumentStatus
import app.harpy.data.Invoice
import app.harpy.data.Payment
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes

/** On an invoice with something to pay, the client's credit. On one that was paid too much, where that could go. */
@Composable
internal fun HarpyScope.CreditOffers(invoice: Invoice) {
    // The two ids of a move being asked about.
    var moving by rememberSaveable { mutableStateOf<List<Long>?>(null) }
    data.creditsToUse(invoice).forEach { credit ->
        val number = credit.from.number
        Offer(
            "${credit.cents.asMoney()} ${if (credit.isOwed) "in credit from $number" else "was paid on $number"}",
            if (credit.isOwed) "They paid that much too much. You can put it towards this invoice." else "That invoice is void. If you aren't keeping the money, you can put it towards this one.",
            "Use it here",
        ) { moving = listOf(credit.from.id, invoice.id) }
    }
    val spare = data.creditOn(invoice)
    if (spare > 0) {
        val places = data.placesForCredit(invoice)
        val owed = invoice.status != DocumentStatus.VOID
        if (owed || places.isNotEmpty()) Panel {
            Text(if (owed) "${spare.asMoney()} in credit" else "They paid ${spare.asMoney()} on this", Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall)
            Text(
                if (places.isEmpty()) "Harpy offers it on their next invoice. If you give it back instead, record a refund."
                else if (owed) "You can put it towards another invoice, or give it back and record a refund." else "If you aren't keeping it, you can put it towards another invoice, or give it back and record a refund.",
                style = MaterialTheme.typography.bodyMedium,
            )
            places.forEach { place -> TextButton(onClick = { moving = listOf(invoice.id, place.id) }, Modifier.align(Alignment.End)) { Text("Put it towards ${place.number}") } }
        }
    }
    moving?.let { (fromId, toId) ->
        val from = data.invoice(fromId)
        val to = data.invoice(toId)
        val cents = if (from == null || to == null) 0 else data.creditToMove(from, to)
        if (cents > 0) ConfirmDialog(
            "Put ${cents.asMoney()} towards ${to!!.number}?",
            "It moves from ${from!!.number}, and isn't counted as income again." + if (to.status == DocumentStatus.SENT) " You've already sent ${to.number}, so send it again to show the new amount." else "",
            "Use the credit", onConfirm = { moving = null; write { useCredit(fromId, toId, today) } }, onDismiss = { moving = null },
        )
    }
}

@Composable
private fun Offer(title: String, detail: String, action: String, onAction: () -> Unit) = Panel {
    Text(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall)
    Text(detail, style = MaterialTheme.typography.bodyMedium)
    TextButton(onAction, Modifier.align(Alignment.End)) { Text(action) }
}

/** Credit isn't edited, because it is on two invoices at once. It can go back, and be moved again. */
@Composable
internal fun HarpyScope.CreditDialog(payment: Payment, onClose: () -> Unit) {
    val here = data.invoice(payment.invoiceId)?.number.orEmpty()
    val other = data.invoice(payment.creditInvoiceId)?.number.orEmpty()
    val (from, to) = if (payment.amountCents > 0) other to here else here to other
    val amount = kotlin.math.abs(payment.amountCents).asMoney()
    ConfirmDialog(
        "$amount of credit", "It went from $from to $to on ${payment.date.asShortDate(today)}. You can put it back on $from.", "Put it back",
        onConfirm = { onClose(); delete("Credit of $amount from $from to $to") { takeBackCredit(payment) } }, onDismiss = onClose, dismiss = "Keep it",
    )
}

/** What a client has in credit, on their own screen. */
@Composable
fun HarpyScope.CreditRows(clientId: Long) = data.creditsFor(clientId).forEach { credit ->
    val number = credit.from.number
    ListRow(
        if (credit.isOwed) "${credit.cents.asMoney()} in credit" else "${credit.cents.asMoney()} paid on a void invoice",
        detail = if (credit.isOwed) "From $number. Harpy offers it on their next invoice." else "$number. Harpy offers it on their next invoice, in case you aren't keeping it.",
        onClick = { go(Routes.invoice(credit.from.id)) },
    )
}
