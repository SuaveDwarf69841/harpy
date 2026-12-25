package app.harpy.feature.tax

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.domain.gstIn
import app.harpy.domain.percentOf
import kotlin.random.Random

/** What the harpist typed for an "Other", the same way each time or not. */
private val OWN_WORDS = listOf("", "Harp hire", "harp hire ", "Recording")

private fun Random.chance(percent: Int) = nextInt(100) < percent
private fun <T> Random.some(most: Int, make: (Long) -> T): List<T> = List(nextInt(most + 1)) { make(it + 1L) }

/** A business with a bit of everything in [years], up to [today]. The same [seed] always gives the same one. */
fun madeUpBusiness(seed: Int, today: Long, years: List<FinancialYear>): HarpyData = with(Random(seed)) {
    fun day() = nextLong(years.first().firstDay, today + 1)
    val registered = chance(50)
    val invoices = some(12) { Invoice(it, number = "INV-$it", status = DocumentStatus.entries.random(this), incomeType = IncomeType.entries.random(this), clientId = 1, issueDate = day(), dueDate = today, includesGst = registered && chance(80)) }
    HarpyData(
        clients = listOf(Client(1, "Ana")), invoices = invoices, invoiceLines = invoices.map { InvoiceLine(it.id, it.id, "Harp", 1, nextLong(1, 400_000)) },
        payments = if (invoices.isEmpty()) emptyList() else some(25) { Payment(it, invoices.random(this).id, day(), if (chance(10)) -nextLong(1, 20_000) else nextLong(1, 300_000)) },
        otherIncome = some(8) { id -> nextLong(1, 90_000).let { OtherIncome(id, day(), OtherIncomeKind.entries.random(this), "", it, if (registered && chance(50)) gstIn(it) else 0, otherKind = OWN_WORDS.random(this)) } },
        expenses = some(30) { id ->
            val cents = nextLong(1, 90_000)
            val percent = if (chance(60)) 100 else nextInt(1, 100)
            Expense(id, day(), if (chance(80)) "Shop $id" else "", (ExpenseCategory.entries - ExpenseCategory.EQUIPMENT).random(this), cents, if (registered && chance(70)) gstIn(percentOf(cents, percent)) else 0, percent, if (chance(50)) "$id.jpg" else null, otherCategory = OWN_WORDS.random(this))
        },
        equipment = some(6) { id ->
            val cents = if (chance(30)) nextLong(2_000_000, 6_000_000) else nextLong(1_000, 1_900_000)
            val percent = if (chance(70)) 100 else nextInt(1, 100)
            val bought = day()
            val sold = if (chance(30)) nextLong(bought, today + 1) else null
            val price = if (sold == null || chance(20)) 0 else nextLong(1, cents)
            Equipment(
                id, name = "Harp $id", boughtDate = bought, amountCents = cents, gstCents = if (registered) gstIn(percentOf(cents, percent)) else 0, businessPercent = percent, lifeYears = nextInt(3, 26),
                soldDate = sold, soldCents = price, soldGstCents = if (registered && chance(60)) gstIn(price) else 0,
            )
        },
        trips = some(20) { Trip(it, day(), "Job", kmTenths = nextLong(1, 9_000), car = listOf("Wagon", "wagon ", "Van", "").random(this)) },
        kmRates = if (chance(20)) listOf(KmRate(2026, 80)) else emptyList(),
        homeHours = some(20) { HomeHours(it, day(), nextInt(0, 600)) },
        taxYearDetails = years.mapNotNull { if (chance(40)) TaxYearDetails(it.endYear, nextLong(0, 9_000_000), claimHomeHours = chance(60), homeRateCents = if (chance(30)) 75 else null) else null },
        settings = Settings(gstRegistered = registered, depreciation = DepreciationRules.entries.random(this)),
    ).let { data ->
        // Credit that moved between two of them is on both, for the same day.
        val moves = if (invoices.size < 2) emptyList() else some(3) { id ->
            val (from, to) = invoices.shuffled(this)
            val cents = nextLong(1, 50_000)
            val on = day()
            listOf(Payment(100 + 2 * id, from.id, on, -cents, "Credit", to.id), Payment(101 + 2 * id, to.id, on, cents, "Credit", from.id))
        }
        data.copy(payments = data.payments + moves.flatten())
    }
}
