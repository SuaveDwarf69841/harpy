package app.harpy.feature.tax

import app.harpy.SampleData
import app.harpy.data.*

/** The sample business with a fuller year behind it, close to the GST threshold. */
object TaxSample {
    fun create(today: Long, registered: Boolean = false): HarpyData {
        val base = SampleData.create(today)
        val extra = List(9) { i ->
            Invoice(
                100L + i, DocumentKind.INVOICE, "INV-01%02d".format(i), DocumentStatus.SENT, if (i % 3 == 2) IncomeType.LESSONS else IncomeType.EVENTS,
                (i % 3) + 1L, null, today - 10 * i - 4, today - 10 * i, includesGst = registered,
            )
        }
        return base.copy(
            settings = base.settings.copy(gstRegistered = registered),
            invoices = base.invoices + extra,
            invoiceLines = base.invoiceLines + extra.mapIndexed { i, it -> InvoiceLine(100L + i, it.id, "Performance", 1, 700_000L + 1_230 * i) },
            payments = base.payments + extra.mapIndexed { i, it -> Payment(100L + i, it.id, it.issueDate + 3, 700_000L + 1_230 * i) },
            expenses = listOf(
                Expense(1, today - 80, "Harp Strings Direct", ExpenseCategory.STRINGS, 18_450, if (registered) 1_677 else 0, receiptFile = "strings.jpg"),
                Expense(2, today - 25, "Musicians' Insurance", ExpenseCategory.INSURANCE, 42_000, if (registered) 3_818 else 0, receiptFile = "insurance.jpg"),
                Expense(3, today - 40, "Phone plan", ExpenseCategory.PHONE, 5_500, if (registered) 200 else 0, 40, notes = "=November & December"),
                Expense(4, today - 60, "Example Harps", ExpenseCategory.EQUIPMENT, 489_000, if (registered) 44_455 else 0, receiptFile = "missing.jpg"),
            ),
            trips = listOf(
                Trip(1, today - 70, "Rehearsal", "Home", "Fremantle", 215, "Subaru Outback"),
                Trip(2, today - 12, "Event, Harbour View Events", "Home", "Harbour View Hotel", 384, "Subaru Outback"),
                Trip(3, today - 30, "Regional tour", "Home", "Albany", 8_400, "Mazda CX-5"),
            ),
        )
    }
}
