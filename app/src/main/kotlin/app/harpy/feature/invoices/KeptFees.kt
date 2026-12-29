package app.harpy.feature.invoices

import androidx.room.withTransaction
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.Invoice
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

private fun noteFor(invoice: Invoice) = "Kept from the payment for ${invoice.number}"

/** The expense that goes with [payment] when [by] kept [cents] of it. GST on it needs their tax invoice, so it is left for the harpist to add. */
fun HarpyData.keptExpense(payment: Payment, cents: Long, kind: KeptFee, by: String): Expense = Expense(
    date = payment.date, supplier = by.trim(), category = kind.category, amountCents = cents,
    notes = invoice(payment.invoiceId)?.let(::noteFor).orEmpty(), supplierAbn = abnOf(by),
)

/** What was kept from [payment]. An expense with another date, or with that note taken off, stands on its own. */
fun HarpyData.keptFrom(payment: Payment): List<Expense> {
    if (payment.amountCents <= 0 || payment.creditInvoiceId != null) return emptyList()
    val that = expensesOn(payment.date).filter { it.notes.startsWith("Kept") }.ifEmpty { return emptyList() }
    // Two payments on one day can't both have it.
    if (paymentsOf(payment.invoiceId).last { it.date == payment.date && it.amountCents > 0 }.id != payment.id) return emptyList()
    val note = noteFor(invoice(payment.invoiceId) ?: return emptyList())
    return that.filter { it.notes.firstLine() == note }
}

/** "$150.00 kept by Willow Events", or nothing when all of it arrived. */
fun HarpyData.keptText(payment: Payment): String = keptFrom(payment).joinToString { it.amountCents.asMoney() + " kept" + if (it.supplier.isBlank()) "" else " by ${it.supplier.trim()}" }

/** [kept] is new, or already there and then keeps to the day of its payment. */
suspend fun HarpyDb.savePayment(payment: Payment, kept: List<Expense>): Long = withTransaction {
    kept.forEach { expenses().save(it.copy(date = payment.date)) }
    invoices().save(payment)
}
