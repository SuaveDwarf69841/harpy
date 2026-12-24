package app.harpy.feature.expenses

import app.harpy.data.Equipment
import app.harpy.data.Expense
import app.harpy.data.HarpyData
import app.harpy.domain.FinancialYear
import app.harpy.feature.settings.isValidAbn
import app.harpy.feature.tax.purchases
import app.harpy.ui.Routes

/*
 * What the ATO expects a record of a purchase to have, and which ones are missing it. The year-end
 * checklist counts them, and the forms can then go from one to the next until they are done.
 */

enum class PurchaseGap { RECEIPT, SUPPLIER, ABN }

/** A purchase over this needs a tax invoice before the GST can be claimed back, and that shows the seller's ABN. Checked December 2026. */
const val TAX_INVOICE_OVER_CENTS = 8_250L

/** One purchase with something missing, and the form to fix it on. */
data class GapItem(val date: Long, val isEquipment: Boolean, val id: Long) {
    fun route(gap: PurchaseGap): String = if (isEquipment) Routes.editEquipment(id, fix = gap.name) else Routes.editExpense(id, fix = gap.name)
}

/** Whether the GST on a purchase can only be claimed with the seller's ABN on record. */
fun needsAbn(amountCents: Long, gstCents: Long): Boolean = gstCents > 0 && amountCents > TAX_INVOICE_OVER_CENTS

private fun Expense.has(gap: PurchaseGap): Boolean = has(gap, receiptFile, supplier, supplierAbn, amountCents, gstCents)
private fun Equipment.has(gap: PurchaseGap): Boolean = has(gap, receiptFile, supplier, supplierAbn, amountCents, gstCents)

private fun has(gap: PurchaseGap, receipt: String?, supplier: String, abn: String, amountCents: Long, gstCents: Long): Boolean = when (gap) {
    PurchaseGap.RECEIPT -> receipt == null
    PurchaseGap.SUPPLIER -> supplier.isBlank()
    PurchaseGap.ABN -> needsAbn(amountCents, gstCents) && !isValidAbn(abn)
}

/** Everything bought in [year] with this gap, oldest first. */
fun HarpyData.purchasesWith(gap: PurchaseGap, year: FinancialYear): List<GapItem> =
    (expenses.filter { it.date in year && it.has(gap) }.map { GapItem(it.date, false, it.id) } +
        purchases().filter { it.boughtDate!! in year && it.has(gap) }.map { GapItem(it.boughtDate!!, true, it.id) })
        .sortedWith(GAP_ORDER)

private val GAP_ORDER = compareBy<GapItem>({ it.date }, { it.isEquipment }, { it.id })

/** The ones that come after [item]. Going only forward means one that can't be fixed doesn't come round again. */
fun HarpyData.gapsAfter(item: GapItem, gap: PurchaseGap): List<GapItem> =
    purchasesWith(gap, FinancialYear.of(item.date)).filter { GAP_ORDER.compare(it, item) > 0 }

/** The ABN used for [supplier] before, or an empty text. */
fun HarpyData.abnOf(supplier: String): String {
    if (supplier.isBlank()) return ""
    return (expenses.map { it.supplier to it.supplierAbn } + equipment.map { it.supplier to it.supplierAbn })
        .firstOrNull { (name, abn) -> abn.isNotBlank() && name.trim().equals(supplier.trim(), ignoreCase = true) }?.second.orEmpty()
}

private val ABN_ON_RECEIPT = Regex("""\ba\.?\s?b\.?\s?n\b\D{0,12}((?:\d\s?){11})(?!\d)""", RegexOption.IGNORE_CASE)

/** The seller's ABN from the text on a receipt. [own] is the harpist's, which is on it too when it was made out to the business. */
fun abnOn(rows: List<ReceiptRow>, own: String): String? =
    rows.flatMap { row -> ABN_ON_RECEIPT.findAll(row.text).map { it.groupValues[1].filter(Char::isDigit) } }
        .firstOrNull { isValidAbn(it) && it != own.filter(Char::isDigit) }
