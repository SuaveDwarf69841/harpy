package app.harpy.feature.invoices

import androidx.room.withTransaction
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.Invoice
import app.harpy.data.Payment
import app.harpy.domain.summarise
import java.time.LocalDate

/*
 * Money a client has already paid that their invoice no longer asks for, such as for a lesson that
 * was called off. The harpist can put it towards another of their invoices. That is stored as two
 * payments on the same day, one taking it off and one putting it on, so what was received in the year
 * stays the same, and the GST on each invoice follows what was paid for it.
 */

const val CREDIT_METHOD = "Credit"

/** @property cents what could go to another invoice */
data class Credit(val from: Invoice, val cents: Long) {
    /** Money on a void invoice may be a deposit that the harpist is keeping, so only they know if it is owed. */
    val isOwed: Boolean get() = from.status != DocumentStatus.VOID
}

/** What this invoice has been paid beyond what it asks for. A void one asks for nothing. */
fun HarpyData.creditOn(invoice: Invoice): Long {
    if (invoice.kind != DocumentKind.INVOICE) return 0
    val summary = summarise(invoice, 0)
    return maxOf(0, if (invoice.status == DocumentStatus.VOID) summary.paidCents else -summary.owingCents)
}

/** More credit has been taken from this invoice than there was on it. */
fun HarpyData.isOverdrawn(invoice: Invoice): Boolean = summarise(invoice, 0).run { if (invoice.status == DocumentStatus.VOID) paidCents < 0 else owingCents > 0 }

/** Everything a client could have put towards something else. What they are owed comes first, then the oldest. */
fun HarpyData.creditsFor(clientId: Long): List<Credit> = invoices.filter { it.clientId == clientId }
    .map { Credit(it, creditOn(it)) }.filter { it.cents > 0 }
    .sortedWith(compareBy({ !it.isOwed }, { it.from.issueDate }, { it.from.id }))

/** Credit that could go on this invoice, if there is anything left to pay on it. */
fun HarpyData.creditsToUse(invoice: Invoice): List<Credit> =
    if (!canTakeCredit(invoice)) emptyList() else creditsFor(invoice.clientId).filter { it.from.id != invoice.id }

/** The client's other invoices with something to pay, for the credit on [invoice] to go to. */
fun HarpyData.placesForCredit(invoice: Invoice): List<Invoice> =
    if (creditOn(invoice) == 0L) emptyList() else invoices.filter { it.clientId == invoice.clientId && it.id != invoice.id && canTakeCredit(it) }.sortedBy { it.dueDate }

private fun HarpyData.canTakeCredit(invoice: Invoice): Boolean =
    invoice.kind == DocumentKind.INVOICE && (invoice.status == DocumentStatus.DRAFT || invoice.status == DocumentStatus.SENT) && summarise(invoice, 0).owingCents > 0

/** How much would move: all of the credit, or as much as there is left to pay. */
fun HarpyData.creditToMove(from: Invoice, to: Invoice): Long = if (canTakeCredit(to)) minOf(creditOn(from), summarise(to, 0).owingCents) else 0

/** Moves what it can from one invoice to the other, and returns how much that was. */
suspend fun HarpyDb.useCredit(fromId: Long, toId: Long, today: Long = LocalDate.now().toEpochDay()): Long = withTransaction {
    // Worked out again here, so that two quick taps can't use the same money twice.
    val now = load()
    val from = now.invoice(fromId) ?: return@withTransaction 0
    val to = now.invoice(toId) ?: return@withTransaction 0
    val cents = if (from.id == to.id || from.clientId != to.clientId) 0 else now.creditToMove(from, to)
    if (cents > 0) {
        invoices().save(Payment(invoiceId = from.id, date = today, amountCents = -cents, method = CREDIT_METHOD, creditInvoiceId = to.id))
        invoices().save(Payment(invoiceId = to.id, date = today, amountCents = cents, method = CREDIT_METHOD, creditInvoiceId = from.id))
    }
    cents
}

/** The other half of a payment that moved credit. */
fun HarpyData.otherHalf(payment: Payment): Payment? = payment.creditInvoiceId?.let { other ->
    paymentsOf(other).firstOrNull { it.creditInvoiceId == payment.invoiceId && it.amountCents == -payment.amountCents && it.date == payment.date }
}

/** Puts the money back on the invoice it came from. */
suspend fun HarpyDb.takeBackCredit(payment: Payment) = withTransaction {
    load().otherHalf(payment)?.let { invoices().delete(it) }
    invoices().delete(payment)
}

/** "Credit from INV-0003" or "Moved to INV-0007". Null for money that really came in or went out. */
fun HarpyData.creditLabel(payment: Payment): String? = payment.creditInvoiceId?.let { id ->
    val number = invoice(id)?.number.orEmpty()
    if (payment.amountCents > 0) "Credit from $number" else "Moved to $number"
}
