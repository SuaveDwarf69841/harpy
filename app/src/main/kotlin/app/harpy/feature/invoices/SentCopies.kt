package app.harpy.feature.invoices

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.ui.HarpyScope

/*
 * Notices when an invoice or quote has changed since its client got it: edited, given some credit,
 * or with a lesson moved or taken off. Only what changes while Harpy is open is noticed, so this is
 * an offer to send it again and not a record of what was sent.
 */

/** Everything on the client's copy that the harpist can change. Payments don't make a copy out of date, but credit does. */
private fun HarpyData.contentsOf(invoice: Invoice): Int = listOf(
    invoice.copy(status = DocumentStatus.SENT, incomeType = IncomeType.EVENTS, bookingId = null, quoteId = null),
    occasionFor(booking(invoice.bookingId), invoice.clientId),
    linesOf(invoice.id).map { listOf(it.description, it.quantity, it.unitCents) },
    paymentsOf(invoice.id).filter { it.creditInvoiceId != null }.map { it.amountCents },
).toString().hashCode()

/** What each client has. One that has only just been sent, or not been seen before, is taken to be up to date. */
fun HarpyData.sentCopies(known: Map<Long, Int>): Map<Long, Int> =
    invoices.filter { it.status == DocumentStatus.SENT }.associate { it.id to (known[it.id] ?: contentsOf(it)) }

fun HarpyData.isOutOfDate(invoice: Invoice, copies: Map<Long, Int>): Boolean =
    invoice.status == DocumentStatus.SENT && copies[invoice.id]?.let { it != contentsOf(invoice) } == true

@Composable
internal fun HarpyScope.isOutOfDate(invoice: Invoice): Boolean {
    val copies by sentCopies.collectAsState()
    return data.isOutOfDate(invoice, copies)
}
