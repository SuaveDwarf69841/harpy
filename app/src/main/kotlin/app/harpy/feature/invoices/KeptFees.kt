package app.harpy.feature.invoices

import androidx.room.withTransaction
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.Invoice
import app.harpy.data.InvoiceLine
import app.harpy.data.Payment
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asMoney
import app.harpy.feature.expenses.abnOf

/*
 * Money that was taken out before a payment reached the harpist: an agency's commission, or the fee on a
 * card payment. The whole payment is income and what was kept is an expense, which is how both go on a tax
 * return. The bank only ever sees the difference.
 */

enum class KeptFee(val label: String, val category: ExpenseCategory) {
    COMMISSION("Commission", ExpenseCategory.MUSICIANS), FEE("Card or app fee", ExpenseCategory.ADMIN)
}

/** How much is missing from a payment of [cents], when little enough of it is for someone to have kept the rest. */
fun InvoiceSummary.missingFrom(cents: Long): Long {
    val due = nextDue?.cents ?: return 0
    return (if (cents <= due) due - cents else owingCents - cents).takeIf { it in 1..cents } ?: 0
}

/** Names the payment by its amount too, so that two on one day can be told apart. */
private fun noteFor(cents: Long, number: String) = "Kept from the payment of ${cents.asMoney()} for $number"

/** The first line of the notes on what was kept from a payment of [cents] towards invoice [number]. Harpy 1.19 left the amount out. */
internal fun keptNotes(cents: Long, number: String) = listOf(noteFor(cents, number), "Kept from the payment for $number")

/** These notes once the payment is for [cents] or the invoice is [number]. What the harpist wrote underneath stays. */
internal fun String.keptAs(cents: Long, number: String) = listOf(noteFor(cents, number), substringAfter('\n', "")).filter { it.isNotEmpty() }.joinToString("\n")

/** The expense that goes with [payment] when [by] kept [cents] of it. GST on it needs their tax invoice, so it is left for the harpist to add. */
fun HarpyData.keptExpense(payment: Payment, cents: Long, kind: KeptFee, by: String): Expense = Expense(
    date = payment.date, supplier = by.trim(), category = kind.category, amountCents = cents,
    notes = noteFor(payment.amountCents, invoice(payment.invoiceId)?.number.orEmpty()), supplierAbn = abnOf(by),
)

/** What was kept from [payment]. An expense with another date, or with that note taken off, stands on its own. */
fun HarpyData.keptFrom(payment: Payment): List<Expense> {
    if (payment.amountCents <= 0 || payment.creditInvoiceId != null) return emptyList()
    val that = expensesOn(payment.date).filter { it.notes.startsWith("Kept") }.ifEmpty { return emptyList() }
    val number = invoice(payment.invoiceId)?.number ?: return emptyList()
    val sameDay = paymentsOf(payment.invoiceId).filter { it.date == payment.date && it.amountCents > 0 && it.creditInvoiceId == null }
    // Two payments on one day can't both have it.
    return that.filter { kept -> sameDay.lastOrNull { kept.notes.firstLine() in keptNotes(it.amountCents, number) }?.id == payment.id }
}

/** What was kept from the payments of [invoice], where its number is no longer the one that was stored. */
fun HarpyData.keptUnderNewNumber(invoice: Invoice): List<Expense> =
    if (invoice.number == invoice(invoice.id)?.number) emptyList()
    else paymentsOf(invoice.id).flatMap { payment -> keptFrom(payment).map { it.copy(notes = it.notes.keptAs(payment.amountCents, invoice.number)) } }

/** "$150.00 kept by Willow Events", or nothing when all of it arrived. */
fun HarpyData.keptText(payment: Payment): String = keptFrom(payment).joinToString { it.amountCents.asMoney() + " kept" + if (it.supplier.isBlank()) "" else " by ${it.supplier.trim()}" }

/** [kept] is new, or already there and then keeps to the day and the amount of its payment towards invoice [number]. */
suspend fun HarpyDb.savePayment(payment: Payment, number: String, kept: List<Expense>): Long = withTransaction {
    kept.forEach { expenses().save(it.copy(date = payment.date, notes = it.notes.keptAs(payment.amountCents, number))) }
    invoices().save(payment)
}

/** [kept] is from [keptUnderNewNumber]. */
suspend fun HarpyDb.saveInvoice(invoice: Invoice, lines: List<InvoiceLine>, covers: List<Long>, kept: List<Expense>): Long = withTransaction {
    kept.forEach { expenses().save(it) }
    invoices().save(invoice, lines, covers)
}
