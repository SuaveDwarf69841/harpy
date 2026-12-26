package app.harpy.domain

import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.data.InvoiceLine

/** GST inside a GST-inclusive amount: one eleventh, to the nearest cent. */
fun gstIn(cents: Long): Long = Math.floorDiv(cents * 2 + 11, 22L)

fun List<InvoiceLine>.totalCents(): Long = sumOf { it.quantity * it.unitCents }

enum class InvoiceState(val label: String) {
    DRAFT("Draft"), SENT("Sent"), ACCEPTED("Accepted"), DECLINED("Declined"), EXPIRED("Expired"),
    UNPAID("Unpaid"), PART_PAID("Part paid"), OVERDUE("Overdue"), PAID("Paid"), VOID("Void"),
}

/** The next amount a client has to pay, and by when. */
data class AmountDue(val cents: Long, val date: Long, val isDeposit: Boolean)

/** Everything worked out from an invoice, its lines and its payments. Use this and never repeat the sums. */
data class InvoiceSummary(
    val invoice: Invoice,
    val totalCents: Long,
    val gstCents: Long,
    val paidCents: Long,
    val state: InvoiceState,
    val nextDue: AmountDue?,
) {
    val owingCents: Long get() = totalCents - paidCents
}

/** What has to be paid next on an invoice for [total], once [paid] is in. */
fun Invoice.amountDue(total: Long, paid: Long, today: Long): AmountDue? {
    val owing = total - paid
    val depositDate = depositDueDate ?: dueDate
    return when {
        owing <= 0 -> null
        // Once the final date passes, everything is owed, not just a deposit that was never paid. The same goes for a deposit as big as the total, which can happen when some of the bookings are called off.
        paid < depositCents && depositCents < total && depositDate < dueDate && today <= dueDate -> AmountDue(depositCents - paid, depositDate, isDeposit = true)
        else -> AmountDue(owing, dueDate, isDeposit = false)
    }
}

fun HarpyData.summarise(invoice: Invoice, today: Long): InvoiceSummary {
    val total = linesOf(invoice.id).totalCents()
    val paid = paymentsOf(invoice.id).sumOf { it.amountCents }
    val owing = total - paid
    val collectable = invoice.kind == DocumentKind.INVOICE && invoice.status == DocumentStatus.SENT
    val nextDue = if (collectable) invoice.amountDue(total, paid, today) else null
    val state = when (invoice.status) {
        DocumentStatus.DRAFT -> InvoiceState.DRAFT
        DocumentStatus.ACCEPTED -> InvoiceState.ACCEPTED
        DocumentStatus.DECLINED -> InvoiceState.DECLINED
        DocumentStatus.VOID -> InvoiceState.VOID
        DocumentStatus.SENT -> when {
            invoice.kind == DocumentKind.QUOTE -> if (invoice.dueDate < today) InvoiceState.EXPIRED else InvoiceState.SENT
            owing <= 0 -> InvoiceState.PAID
            nextDue != null && nextDue.date < today -> InvoiceState.OVERDUE
            paid > 0 -> InvoiceState.PART_PAID
            else -> InvoiceState.UNPAID
        }
    }
    return InvoiceSummary(invoice, total, if (invoice.includesGst) gstIn(total) else 0, paid, state, nextDue)
}

/** Sent invoices with money still to come, soonest due first. */
fun HarpyData.unpaidInvoices(today: Long): List<InvoiceSummary> =
    invoices.map { summarise(it, today) }.filter { it.nextDue != null }.sortedBy { it.nextDue!!.date }
