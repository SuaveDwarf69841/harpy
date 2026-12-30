package app.harpy.feature.tax

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.HarpyData
import app.harpy.data.kindName
import app.harpy.domain.FinancialYear
import app.harpy.domain.asDuration
import app.harpy.domain.asKm
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.unpaidInvoices
import app.harpy.feature.bank.bankCheck
import app.harpy.feature.bank.summary
import app.harpy.feature.expenses.PurchaseGap
import app.harpy.feature.expenses.bookingsWithoutTrip
import app.harpy.feature.expenses.extraDrives
import app.harpy.feature.expenses.purchasesWith
import app.harpy.feature.homehours.lessonsToCount
import app.harpy.feature.homehours.minutes
import app.harpy.feature.invoices.lessonsToBill
import app.harpy.feature.invoices.lessonsWithoutClient
import app.harpy.feature.invoices.needsInvoice
import app.harpy.ui.Routes

/* Everything worth tidying up before a year goes to the accountant, worked out from the records. */

enum class CheckState { DONE, TO_DO, NOTE }

/** One line of the checklist. [route] is where to look at it or fix it. */
data class Check(val state: CheckState, val title: String, val detail: String, val route: String)

private const val SHORT_GAP_DAYS = 31

/**
 * @param minute the time now, in minutes after midnight
 * @param backedUpOn the day of the last backup, or null if there has never been one
 */
fun HarpyData.yearChecks(year: FinancialYear, today: Long, minute: Int, backedUpOn: Long?): List<Check> {
    val tax = taxYear(year)
    return incomeChecks(year, today) + purchaseChecks(tax) + carChecks(tax, today) + homeChecks(tax, today, minute) + bankChecks(year, today) + listOfNotNull(returnNote(tax), backupCheck(year, today, backedUpOn))
}

fun List<Check>.toDo(): Int = count { it.state == CheckState.TO_DO }

private fun HarpyData.incomeChecks(year: FinancialYear, today: Long): List<Check> {
    val played = neverInvoiced(year, today)
    val unpaid = unpaidInvoices(today).filter { it.invoice.issueDate in year }
    val start = startsOn(year.firstDay, today)?.takeIf { it <= year.lastDay }
    val lessons = (lessonsToBill(today).flatMap { it.lessons } + lessonsWithoutClient(today)).count { it.date in year }
    return listOfNotNull(
        if (start == null) null else Check(
            CheckState.NOTE, "Part of the year may be missing", "${firstSaleText(start)} If you earned anything from 1 July until then, add it here. One total for each month is enough.",
            Routes.inYear(Routes.OTHER_INCOME, year.endYear),
        ),
        when (played.size) {
            0 -> if (invoices.any { it.issueDate in year }) Check(CheckState.DONE, "Every job has an invoice", "That's everything you've played. Lessons are counted apart.", Routes.MONEY) else null
            1 -> Check(CheckState.TO_DO, "1 job has no invoice", titleOf(played.single()), Routes.booking(played.single().id))
            else -> Check(CheckState.TO_DO, "${played.size} jobs have no invoice", played.take(3).joinToString("; ") { titleOf(it) } + if (played.size > 3) " and more" else "", Routes.booking(played.first().id))
        },
        if (lessons == 0) null else Check(CheckState.TO_DO, count(lessons, "lesson has no invoice", "lessons have no invoice"), "From the last 6 months. Send one, or say that they don't need it.", Routes.LESSONS_TO_BILL),
        if (unpaid.isEmpty()) null else Check(
            CheckState.NOTE, count(unpaid.size, "invoice isn't paid yet", "invoices aren't paid yet"),
            "${unpaid.sumOf { it.owingCents }.asMoney()} altogether. It counts in the year you're paid.", Routes.MONEY,
        ),
    )
}

/** Jobs in [year] that were played and never invoiced, oldest first. */
private fun HarpyData.neverInvoiced(year: FinancialYear, today: Long): List<Booking> = bookings
    .filter { it.date in year && it.date < today && (it.status == BookingStatus.CONFIRMED || it.status == BookingStatus.COMPLETED) }
    .filter { booking -> needsInvoice(booking) }
    .sortedBy { it.date }

private fun HarpyData.purchaseChecks(tax: TaxYear): List<Check> {
    val bought = tax.expenses.size + tax.bought.size
    val expenses = Routes.inYear(Routes.EXPENSES, tax.year.endYear)
    if (bought == 0) return listOf(Check(CheckState.NOTE, "Nothing bought", "Add strings, repairs, insurance and anything else you paid for.", expenses))
    val gaps = PurchaseGap.entries.mapNotNull { gap ->
        val items = purchasesWith(gap, tax.year)
        if (items.isEmpty()) return@mapNotNull null
        val (title, detail) = when (gap) {
            PurchaseGap.RECEIPT -> count(items.size, "purchase has no receipt photo", "purchases have no receipt photo") to "The ATO wants proof of each one for 5 years."
            PurchaseGap.SUPPLIER -> count(items.size, "purchase doesn't say who sold it", "purchases don't say who sold it") to "A record needs the supplier's name."
            PurchaseGap.ABN -> count(items.size, "purchase needs the supplier's ABN", "purchases need the supplier's ABN") to "You've claimed GST on more than $82.50, which needs a tax invoice."
        }
        Check(CheckState.TO_DO, title, detail, items.first().route(gap))
    }.ifEmpty { listOf(Check(CheckState.DONE, "Every purchase has its receipt", count(bought, "purchase", "purchases"), expenses)) }
    val unfinished = tax.depreciation.toFillIn
    return gaps + listOfNotNull(
        if (unfinished.isEmpty()) null else Check(
            CheckState.TO_DO, count(unfinished.size, "harp or other item needs more detail", "harps and other items need more detail"),
            "${unfinished.first().item.name.ifBlank { unfinished.first().item.kindName }} can't be claimed until it's filled in.", Routes.editEquipment(unfinished.first().item.id),
        ),
    )
}

private fun HarpyData.carChecks(tax: TaxYear, today: Long): List<Check> {
    val missing = bookingsWithoutTrip(today).filter { it.date in tax.year }
    val trips = Routes.inYear(Routes.TRIPS, tax.year.endYear)
    return listOfNotNull(
        when {
            missing.isNotEmpty() -> Check(CheckState.TO_DO, count(missing.size, "booking has no trip", "bookings have no trip"), "Log the drive, or say you didn't drive there.", trips)
            tax.trips.isNotEmpty() -> Check(CheckState.DONE, "Trips are logged", tax.trips.sumOf { it.kmTenths }.asKm(), trips)
            else -> Check(CheckState.NOTE, "No trips", "If you drove to anything, each trip adds to what you can claim.", trips)
        },
        extraDrives(tax.trips).takeIf { it > 0 }?.let {
            Check(CheckState.NOTE, count(it, "drive may be counted twice", "drives may be counted twice"), "More than one is logged for the same visit, such as two lessons in a row at one place. Delete any you didn't make.", trips)
        },
        if (tax.cars.isEmpty() || tax.carRate.confirmed) null
        else Check(CheckState.TO_DO, "Check the ATO's car rate", "Harpy doesn't have the ${tax.year.label} rate yet. You can type it in on the Tax tab.", Routes.TAX),
    )
}

private fun HarpyData.homeChecks(tax: TaxYear, today: Long, minute: Int): List<Check> {
    val lessons = if (tax.home.isClaimed) lessonsToCount(tax.year, today, minute) else emptyList()
    val hours = Routes.inYear(Routes.HOME_HOURS, tax.year.endYear)
    return listOfNotNull(
        when {
            lessons.isNotEmpty() -> Check(CheckState.TO_DO, count(lessons.size, "lesson at home isn't counted", "lessons at home aren't counted"), "${lessons.sumOf { it.minutes }.asDuration()} of teaching you may be able to claim for.", hours)
            tax.home.minutes > 0 -> Check(CheckState.DONE, "Hours at home are written down", tax.home.minutes.asDuration(), hours)
            else -> Check(CheckState.NOTE, "No hours at home", "If you teach, practise or do paperwork at home, you can claim a rate for each hour.", hours)
        },
        if (tax.homeCents == 0L || tax.home.rate.confirmed) null
        else Check(CheckState.TO_DO, "Check the ATO's rate for working at home", "Harpy doesn't have the ${tax.year.label} rate yet. You can type it in on the Tax tab.", Routes.TAX),
    )
}

private fun HarpyData.bankChecks(year: FinancialYear, today: Long): List<Check> {
    val check = bankCheck(year)
    val route = Routes.bankCheck(year.endYear)
    val until = minOf(year.lastDay, today)
    return listOf(
        when {
            check.lines.isEmpty() -> Check(CheckState.TO_DO, "Check your bank statement", "It finds payments and costs that you forgot to write down.", route)
            check.toCheck.isNotEmpty() -> Check(CheckState.TO_DO, "Look at your bank statement", "${check.summary()}.", route)
            check.lastDay!! < until - SHORT_GAP_DAYS -> Check(CheckState.TO_DO, "Add the rest of your bank statement", "It's checked up to ${check.lastDay!!.asLongDate()}.", route)
            else -> Check(CheckState.DONE, "Your bank statement is checked", "Up to ${check.lastDay!!.asLongDate()}.", route)
        },
    )
}

/** What the ATO counts a year of performing from. */
private const val AVERAGING_FROM_CENTS = 250_000L

/** Two rules for performers that are easy to miss on the return. Harpy only points them out, because it doesn't know enough about the harpist's other income. */
private fun returnNote(tax: TaxYear): Check? = when {
    tax.profitCents > AVERAGING_FROM_CENTS -> Check(
        CheckState.NOTE, "Ask about income averaging",
        "Performers can pay less tax on a good year that follows quieter ones. The return has to show your “taxable professional income” under Other income, or it isn't worked out. Ask if your teaching counts.", Routes.TAX,
    )
    tax.profitCents < 0 -> Check(
        CheckState.NOTE, "This year made a loss",
        "A performer can take it off their other income, if that comes to less than $40,000. If it's more, ask your accountant, because the loss may have to wait for a later year.", Routes.TAX,
    )
    else -> null
}

/** Only once the year is over, because a copy made before then leaves some of it out. */
private fun backupCheck(year: FinancialYear, today: Long, backedUpOn: Long?): Check? = when {
    today <= year.lastDay -> null
    backedUpOn != null && backedUpOn > year.lastDay -> Check(CheckState.DONE, "Backed up", "Last on ${backedUpOn.asLongDate()}.", Routes.BACKUP)
    else -> Check(CheckState.TO_DO, "Make a backup", "The ATO wants these records kept for 5 years, so don't leave them only on this phone.", Routes.BACKUP)
}
