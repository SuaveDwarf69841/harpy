package app.harpy.feature.tax

import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.domain.FinancialYear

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
            ),
            // A dear harp from before Harpy, one bought this year, a mic sold on, and an old harp with a detail to fill in.
            equipment = listOf(
                Equipment(1, EquipmentKind.HARP, "Concert grand harp", "CG-47-0193", "Example Harps", today - 900, 3_850_000, lastValueCents = 2_290_000, lastValueYear = FinancialYear.of(today).endYear - 1),
                Equipment(2, EquipmentKind.HARP, "Celtic harp", "", "Example Harps", today - 60, 489_000, if (registered) 35_564 else 0, 80, receiptFile = "missing.jpg"),
                Equipment(3, EquipmentKind.SOUND, "Clip-on microphone", "", "Fremantle Music", today - 700, 42_000, soldDate = today - 20, soldCents = 15_000, soldGstCents = if (registered) 1_364 else 0),
                Equipment(4, EquipmentKind.HARP, "Student lever harp", "", "Example Harps", today - 2_000, 310_000),
            ),
            trips = listOf(
                Trip(1, today - 70, "Rehearsal", "Home", "Fremantle", 215, "Subaru Outback"),
                Trip(2, today - 12, "Event, Harbour View Events", "12 Sample Street, Fremantle WA 6160", "Harbour View Hotel, 1 Example Quay, Perth WA 6000", 384, "Subaru Outback", returnTrip = true),
                Trip(3, today - 30, "Regional tour", "Home", "Albany", 8_400, "Mazda CX-5", returnTrip = false),
            ),
        )
    }
}
