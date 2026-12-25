package app.harpy.feature.tax

import app.harpy.data.Settings
import app.harpy.data.categoryName
import app.harpy.data.kindName
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import java.io.File

/*
 * One quarter's activity statement for the accountant, with everything received and paid for behind
 * its three figures. The lists add up to G1, 1A and 1B before the cents are left off.
 */

/** The same as [writeAccountantExport], for the quarter that [bas] covers. [tax] is the year it is in. */
fun writeQuarterExport(
    target: File, tax: TaxYear, bas: Bas, settings: Settings, today: Long, receiptFile: (String) -> File, makePdf: (TaxPack) -> TaxPdf?,
) {
    val quarter = QuarterRecords(tax, bas)
    writeExport(target, "BAS ${bas.quarter.label}", quarter.expenses.map(::purchaseOf) + quarter.bought.map(::purchaseOf), receiptFile, makePdf) { receipts ->
        quarter.document(settings, today, receipts) to listOf(quarter.received(), quarter.paid(receipts))
    }
}

internal class QuarterRecords(private val tax: TaxYear, private val bas: Bas) {
    private val income = tax.income.filter { it.date in bas.quarter }
    private val sold = tax.sold.filter { it.soldDate!! in bas.quarter }
    val expenses = tax.expenses.filter { it.date in bas.quarter }
    val bought = tax.bought.filter { it.boughtDate!! in bas.quarter }

    fun document(settings: Settings, today: Long, receipts: FiledReceipts? = null): SummaryDocument {
        val quarter = bas.quarter
        // In the order that the year's summary has them.
        val received = tax.sources.map { it.source }.distinctBy { it.lowercase() }.associateWith { source -> income.filter { it.source.equals(source, ignoreCase = true) } }.filterValues { it.isNotEmpty() }
        val withoutReceipt = expenses.count { it.receiptFile == null } + bought.count { it.receiptFile == null }
        return SummaryDocument(
            "BAS ${quarter.label}",
            listOf(settings.describe(), "${quarter.firstDay.asLongDate()} to ${quarter.lastDay.asLongDate()}", "Due ${quarter.dueDay.asLongDate()}").filter { it.isNotBlank() },
            listOf(
                SummarySection(
                    "Activity statement",
                    listOf(
                        SummaryLine("G1  Total sales, including GST", bas.g1 * 100), SummaryLine("1A  GST on sales", bas.a1 * 100), SummaryLine("1B  GST on purchases", bas.b1 * 100),
                        SummaryLine(if (bas.toPay < 0) "Refund" else "To pay", kotlin.math.abs(bas.toPayCents), total = true),
                    ),
                    "On a cash basis, in whole dollars with the cents left off, the way the form asks for them. A PAYG instalment on the same statement isn't included.",
                ),
                SummarySection(
                    "Money received, including GST",
                    received.map { (source, entries) -> SummaryLine(source, entries.sumOf { it.amountCents }) } +
                        listOfNotNull(SummaryLine("Equipment sold", sold.sumOf { it.soldCents }).takeIf { sold.isNotEmpty() }) + SummaryLine("Total received", bas.salesCents, total = true),
                    "GST of ${bas.gstOnSalesCents.asMoney()} is inside this.",
                ),
                SummarySection(
                    "Money paid, including GST",
                    expenses.byCategory().map { list -> SummaryLine(list.first().categoryName, list.sumOf { it.amountCents }) } +
                        listOfNotNull(SummaryLine("Harps and equipment", bought.sumOf { it.amountCents }).takeIf { bought.isNotEmpty() }) +
                        SummaryLine("Total paid", expenses.sumOf { it.amountCents } + bought.sumOf { it.amountCents }, total = true),
                    "GST of ${bas.gstOnPurchasesCents.asMoney()} can be claimed back. Private use is left out of that, but not out of the amounts above.",
                ),
            ),
            buildList {
                if (today in quarter) add("The quarter isn't over. These are the records up to ${today.asLongDate()}.")
                if (withoutReceipt > 0) add("${count(withoutReceipt, "purchase has", "purchases have")} no receipt photo. The lists show which.")
                receipts?.let { addAll(it.notes) }
                add("Prepared with Harpy on ${today.asLongDate()} from the business's own records. It is not tax advice.")
            },
        )
    }

    fun received(): Sheet {
        val rows = income.map { entry ->
            entry.date to listOf(
                Cell.Date(entry.date), Cell.Text(entry.invoice?.number.orEmpty()), Cell.Text(entry.payer), Cell.Text(entry.source), Cell.Text(entry.method),
                Cell.Money(entry.amountCents), Cell.Money(entry.gstCents), Cell.Text(entry.other?.notes.orEmpty()),
            )
        } + sold.map { item ->
            item.soldDate!! to listOf(
                Cell.Date(item.soldDate), Cell.Empty, Cell.Empty, Cell.Text("Equipment sold"), Cell.Empty,
                Cell.Money(item.soldCents), Cell.Money(item.soldGstCents), Cell.Text(item.name.ifBlank { item.kindName }),
            )
        }
        return listSheet(
            "Money received", listOf(14, 12, 28, 24, 16, 16, 12, 40), listOf("Received", "Invoice", "From", "Type", "Method", "Amount received", "GST", "Notes"), rows.sortedBy { it.first }.map { it.second },
            listOf(Cell.Text("Total", bold = true), Cell.Empty, Cell.Empty, Cell.Empty, Cell.Empty, total(bas.salesCents), total(bas.gstOnSalesCents)),
        )
    }

    fun paid(receipts: FiledReceipts): Sheet {
        val rows = expenses.map {
            it.date to listOf(
                Cell.Date(it.date), Cell.Text(it.supplier), Cell.Text(it.categoryName), Cell.Money(it.amountCents), Cell.Percent(it.businessPercent), Cell.Money(it.gstCents),
                Cell.Text(receipts.nameOf(purchaseOf(it))), Cell.Text(it.notes), Cell.Text(it.supplierAbn),
            )
        } + bought.map {
            it.boughtDate!! to listOf(
                Cell.Date(it.boughtDate), Cell.Text(it.supplier), Cell.Text(it.name.ifBlank { it.kindName }), Cell.Money(it.amountCents), Cell.Percent(it.businessPercent), Cell.Money(it.gstCents),
                Cell.Text(receipts.nameOf(purchaseOf(it))), Cell.Text("Harps and equipment"), Cell.Text(it.supplierAbn),
            )
        }
        return listSheet(
            "Money paid", listOf(14, 28, 24, 14, 14, 14, 44, 40, 18), listOf("Date", "Supplier", "For", "Amount paid", "Business use", "GST claimed", "Receipt", "Notes", "Supplier ABN"),
            rows.sortedBy { it.first }.map { it.second },
            listOf(Cell.Text("Total", bold = true), Cell.Empty, Cell.Empty, total(expenses.sumOf { it.amountCents } + bought.sumOf { it.amountCents }), Cell.Empty, total(bas.gstOnPurchasesCents)),
        )
    }
}
