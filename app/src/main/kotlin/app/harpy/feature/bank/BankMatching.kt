package app.harpy.feature.bank

import app.harpy.data.BankLine
import app.harpy.data.BankLineAnswer
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.categoryName
import app.harpy.data.kindName
import app.harpy.domain.FinancialYear
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asMoney
import app.harpy.domain.unpaidInvoices
import app.harpy.feature.clients.peopleFor
import app.harpy.feature.expenses.categoryOf
import app.harpy.feature.expenses.suppliers
import app.harpy.feature.invoices.keptFrom
import app.harpy.feature.invoices.missingFrom
import app.harpy.feature.tax.purchases
import app.harpy.ui.Routes
import kotlin.math.abs

/*
 * Compares a bank statement with the records, to find what was never written down. A line and a
 * record are the same thing when the amount is exactly equal and the dates are no more than a week
 * apart. Each can only be used once, and the closest dates go first. Nothing here changes a figure:
 * the statement is only ever used to point at something.
 */

/** How long a payment can take to show up, or a receipt to be written down. */
private const val DAYS_APART = 7

/** Something in Harpy that should be on a statement. [cents] is negative for money going out. */
data class MoneyRecord(val date: Long, val cents: Long, val title: String, val route: String, val inCash: Boolean = false)

fun HarpyData.moneyRecords(): List<MoneyRecord> {
    // What an agency or a card reader kept never got to the bank, so a payment is only what was left of it.
    val kept = payments.associate { it.id to keptFrom(it) }.filterValues { it.isNotEmpty() }
    val neverPaid = kept.values.flatten().map { it.id }.toSet()
    // Nor did credit that moved between two invoices.
    return payments.filter { it.creditInvoiceId == null }.map { payment ->
        val invoice = invoice(payment.invoiceId)
        val who = client(invoice?.clientId)?.name.orEmpty()
        MoneyRecord(payment.date, payment.amountCents - kept[payment.id].orEmpty().sumOf { it.amountCents }, "$who, ${invoice?.number}", Routes.invoice(payment.invoiceId), payment.method == "Cash")
    } +
        otherIncome.map { MoneyRecord(it.date, it.amountCents, it.payer.ifBlank { it.kindName }, Routes.editOtherIncome(it.id)) } +
        expenses.filter { it.id !in neverPaid }.map { MoneyRecord(it.date, -it.amountCents, it.supplier.ifBlank { it.categoryName }, Routes.editExpense(it.id)) } +
        purchases().map { MoneyRecord(it.boughtDate!!, -it.amountCents, it.name.ifBlank { it.kindName }, Routes.editEquipment(it.id)) } +
        equipment.filter { it.soldDate != null && it.soldCents > 0 }.map { MoneyRecord(it.soldDate!!, it.soldCents, "${it.name.ifBlank { it.kindName }}, sold", Routes.editEquipment(it.id)) }
}

/** Lines from the same place and in the same direction, such as every visit to one supermarket. */
data class LineGroup(val key: String, val name: String, val lines: List<BankLine>) {
    val cents: Long get() = lines.sumOf { it.amountCents }
}

/**
 * @property lines everything on the statements for the year
 * @property matched how many are in Harpy already
 * @property toCheck the lines nobody has explained, newest first
 * @property answered the lines the harpist has answered for
 * @property notOnStatement what is in Harpy from the days the statements cover, but not on them. Cash is left out.
 */
data class BankCheck(
    val lines: List<BankLine>, val matched: Int, val toCheck: List<BankLine>, val answered: List<BankLine>, val notOnStatement: List<MoneyRecord>,
) {
    val firstDay: Long? get() = lines.minOfOrNull { it.date }
    val lastDay: Long? get() = lines.maxOfOrNull { it.date }
}

fun HarpyData.bankCheck(year: FinancialYear): BankCheck {
    val open = bankLines.filter { it.answer == BankLineAnswer.NONE }
    val records = moneyRecords()
    // Worked out for every year at once, so that a payment around 30 June isn't used by both sides of it.
    val matches = match(open, records)
    val lines = bankLines.filter { it.date in year }
    val covered = if (lines.isEmpty()) LongRange.EMPTY else lines.minOf { it.date }..lines.maxOf { it.date }
    val used = matches.values.toSet()
    return BankCheck(
        lines,
        matched = lines.count { it.id in matches },
        toCheck = lines.filter { it.answer == BankLineAnswer.NONE && it.id !in matches },
        answered = lines.filter { it.answer != BankLineAnswer.NONE },
        notOnStatement = records.withIndex().filter { (i, record) -> i !in used && record.date in covered && !record.inCash }.map { it.value }.sortedByDescending { it.date },
    )
}

/** Line id to the position of its record. */
internal fun match(lines: List<BankLine>, records: List<MoneyRecord>): Map<Long, Int> {
    val byAmount = records.withIndex().groupBy { it.value.cents }
    val pairs = lines.flatMap { line ->
        byAmount[line.amountCents].orEmpty().map { (i, record) -> Triple(line.id, i, abs(line.date - record.date)) }.filter { it.third <= DAYS_APART }
    }.sortedWith(compareBy({ it.third }, { it.first }, { it.second }))
    val matches = mutableMapOf<Long, Int>()
    val used = mutableSetOf<Int>()
    pairs.forEach { (line, record, _) -> if (line !in matches && used.add(record)) matches[line] = record }
    return matches
}

/** Biggest groups of lines first, with the ones that stand alone after them by date. */
fun List<BankLine>.byPlace(): List<LineGroup> =
    groupBy { (if (it.amountCents > 0) "in " else "out ") + placeKey(it.description) }.map { (key, lines) -> LineGroup(key, placeName(lines.first().description), lines) }
        .sortedWith(compareByDescending<LineGroup> { it.lines.size }.thenByDescending { it.lines.first().date })

/** Words that say how something was paid rather than who was paid. */
private val NOISE = setOf(
    "card", "visa", "mastercard", "debit", "credit", "eftpos", "purchase", "payment", "pmt", "value", "date", "direct", "transfer", "from", "to", "the", "aus", "au", "aud",
    "nsw", "vic", "qld", "wa", "sa", "tas", "act", "nt", "pty", "ltd", "internet", "online", "banking", "fast", "osko", "payid", "receipt", "ref", "tap", "and", "pay", "sq", "sp", "paypal", "deposit",
    "jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec",
)

private fun words(description: String): List<String> =
    Regex("[\\p{L}'&]+").findAll(description.replace(Regex("\\S*\\d\\S*"), " ")).map { it.value }.filter { it.length > 1 && it.lowercase() !in NOISE }.toList()

/** The same for every visit to one place. Suburbs and card numbers come after the name, so only the start counts. */
internal fun placeKey(description: String): String = words(description).take(2).joinToString(" ").lowercase().ifEmpty { description.lowercase().trim() }

/** "WOOLWORTHS 1234 PERTH AUS Card xx12" becomes "Woolworths Perth". */
internal fun placeName(description: String): String =
    words(description).take(3).joinToString(" ") { word -> if (word.any { it.isLowerCase() }) word else word.lowercase().replaceFirstChar(Char::uppercase) }
        .ifEmpty { description.trim() }.ifEmpty { "No description" }

/**
 * Which of [read] are new. Files often overlap, but two equal lines in one file really are two
 * payments, so equal lines are counted rather than dropped. A place that has only ever been marked
 * as not business stays that way.
 */
fun HarpyData.newLines(read: List<FileLine>, loadedAt: Long): List<BankLine> {
    val have = bankLines.groupingBy { FileLine(it.date, it.description, it.amountCents) }.eachCount().toMutableMap()
    val notBusiness = bankLines.groupBy { placeKey(it.description) }.filterValues { lines -> lines.all { it.answer == BankLineAnswer.NOT_BUSINESS } }.keys
    val records = moneyRecords()
    return read.filter { line ->
        val left = have[line] ?: 0
        if (left > 0) have[line] = left - 1
        left == 0
    }.map { line ->
        val known = placeKey(line.description) in notBusiness && records.none { it.cents == line.amountCents && abs(it.date - line.date) <= DAYS_APART }
        BankLine(date = line.date, description = line.description, amountCents = line.amountCents, loadedAt = loadedAt, answer = if (known) BankLineAnswer.NOT_BUSINESS else BankLineAnswer.NONE)
    }
}

/** Words in so many businesses' names that they say nothing about whose it is. */
private val IN_ANY_NAME = setOf("pty", "ltd", "limited", "the", "and")

/** Whether a statement line has the client, their business, one of their other contacts or the invoice in it. */
private fun HarpyData.names(line: BankLine, summary: InvoiceSummary): Boolean {
    val text = line.description.lowercase()
    val names = client(summary.invoice.clientId)?.let { client -> (listOf(client.name, client.businessName) + peopleFor(client.id).map { it.name }).joinToString(" ") }.orEmpty().lowercase().split(' ').filter { it.length > 2 && it !in IN_ANY_NAME }
    // A number from another system can be as short as "14", which is also in dates and amounts.
    return names.any { it in text } || Regex("(?<![\\w/.-])${Regex.escape(summary.invoice.number.lowercase())}(?![\\w/.-])").containsMatchIn(text)
}

/** Unpaid invoices that the line names, when less came in than was asked for. It may be part of the money, or somebody kept a fee. */
fun HarpyData.invoicesPartPaidBy(line: BankLine, today: Long): List<InvoiceSummary> =
    unpaidInvoices(today).filter { it.invoice.issueDate <= line.date + DAYS_APART && it.missingFrom(line.amountCents) > 0 && names(line, it) }.take(3)

/** Unpaid invoices this money could be for: the exact amount owing, or the deposit. One that names the client or the invoice comes first. */
fun HarpyData.invoicesPaidBy(line: BankLine, today: Long): List<InvoiceSummary> {
    if (line.amountCents <= 0) return emptyList()
    return unpaidInvoices(today).filter { it.invoice.issueDate <= line.date + DAYS_APART && (it.owingCents == line.amountCents || it.nextDue?.cents == line.amountCents) }
        .sortedByDescending { names(line, it) }.take(3)
}

/** Who to write down for a new record: a supplier Harpy already knows, or the start of the bank's wording. */
fun HarpyData.supplierOn(line: BankLine): String {
    val text = line.description.lowercase()
    return suppliers().map { it.supplier }.firstOrNull { it.length > 2 && it.lowercase() in text } ?: placeName(line.description)
}

/** What a cost on the statement was probably for: the same as last time, or what the bank's wording says. */
fun HarpyData.categoryOn(line: BankLine): ExpenseCategory {
    val supplier = supplierOn(line)
    return suppliers().firstOrNull { it.supplier.equals(supplier, ignoreCase = true) }?.category ?: categoryOf(listOf(line.description)) ?: ExpenseCategory.OTHER
}

/** "61 lines match your records and 13 need a look." */
fun BankCheck.summary(): String {
    val open = toCheck.size
    return when {
        lines.isEmpty() -> "No statement added yet"
        open == 0 -> "Everything on it is accounted for"
        open == 1 -> "1 line isn't in Harpy yet, for ${abs(toCheck.single().amountCents).asMoney()}"
        else -> "$open lines aren't in Harpy yet"
    }
}
