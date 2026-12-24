package app.harpy.feature.expenses

import app.harpy.data.ExpenseCategory
import app.harpy.domain.gstIn
import app.harpy.platform.TextPiece
import java.time.DateTimeException
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.min

/** What could be made out on a receipt. Anything that wasn't clear is null. */
data class ReceiptFacts(
    val amountCents: Long? = null,
    val day: Long? = null,
    val supplier: String? = null,
    /** GST printed on the receipt, or 0 when it says there is none. */
    val gstCents: Long? = null,
    val category: ExpenseCategory? = null,
    /** The seller's, from [abnOn]. */
    val abn: String? = null,
) {
    /** Leaves out whatever the person has filled in, so a receipt never changes their own entry. [typedCents] is null until they enter an amount. */
    fun toFill(typedCents: Long?, supplierTouched: Boolean, dayTouched: Boolean, gstTouched: Boolean, categoryTouched: Boolean) = ReceiptFacts(
        amountCents = amountCents.takeIf { typedCents == null },
        day = day.takeUnless { dayTouched },
        supplier = supplier.takeUnless { supplierTouched },
        gstCents = gstCents.takeIf { !gstTouched && (typedCents == null || typedCents == amountCents) },
        category = category.takeUnless { categoryTouched },
    )

    /** What to tell the person to check. */
    val names: List<String>
        get() = listOfNotNull(
            "amount".takeIf { amountCents != null }, "date".takeIf { day != null }, "shop".takeIf { supplier != null },
            "GST".takeIf { gstCents != null }, "category".takeIf { category != null },
            "ABN".takeIf { abn != null },
        )
}

/** One line across the receipt. A shop's name is often the tallest. */
data class ReceiptRow(val text: String, val height: Float = 1f)

/** Puts a label and its amount back on the same line, because the text reader sees them as two columns. */
fun rowsOf(pieces: List<TextPiece>): List<ReceiptRow> {
    val rows = mutableListOf<MutableList<TextPiece>>()
    pieces.sortedBy { it.middle }.forEach { piece ->
        val row = rows.lastOrNull()?.takeIf { row -> row.any { abs(it.middle - piece.middle) < min(it.height, piece.height) / 2 } }
        if (row != null) row += piece else rows += mutableListOf(piece)
    }
    return rows.map { row -> ReceiptRow(row.sortedBy { it.left }.joinToString("  ") { it.text.trim() }, row.maxOf { it.height }) }
}

/** [knownSuppliers] are names used before. Finding one of those is surer than guessing from the heading. */
fun readReceipt(rows: List<ReceiptRow>, today: Long, knownSuppliers: List<String> = emptyList()): ReceiptFacts {
    val amount = totalOn(rows.map { it.text })
    return ReceiptFacts(
        amountCents = amount,
        day = dayOn(rows.map { it.text }, today),
        supplier = knownSuppliers.firstOrNull { name -> rows.any { it.text.mentions(name) } } ?: headingOn(rows),
        gstCents = amount?.let { gstOn(rows.map { row -> row.text }, it) },
        category = categoryOf(rows.map { it.text }),
    )
}

// Amounts

/** Not part of a longer number, a date or a percentage, and not taken off with a minus sign. */
private val AMOUNT = Regex("""(?<![\d.,/:-])(?<!-\$)(\d{1,3}(?:,\d{3})+|\d{1,7})\s?[.,]\s?(\d{2})(?!\s?%|[.,/:-]?\d|-)""")
private val TOTAL = Regex("""\bt[o0]ta[l1i]\b|\bamount (due|paid|payable)\b|\bbalance due\b""")
private val NOT_THE_TOTAL = Regex("""\bsub[ -]?t[o0]ta[l1i]\b|\b(before|excl?|excluding|excludes|saved|savings?|discounts?|points|previous|last|opening|usage|tax|gst t[o0]tal)\b""")
private val INCLUDES_GST = Regex("""\bincl?(\b|udes|uding|usive).*\b(gst|tax)\b|\b(gst|tax) inc""")
private val PAID_BY = Regex("""\b(eftpos|visa|mastercard|amex|debit|credit card|purchase|paypal|paid)\b""")
private val NOT_THE_PRICE = Regex("""\b(cash|change|tendered|saved|savings?|discounts?|points|previous|opening|limit|available)\b""")

private fun amountsIn(row: String): List<Long> =
    AMOUNT.findAll(row).map { it.groupValues[1].replace(",", "").toLong() * 100 + it.groupValues[2].toLong() }.filter { it > 0 }.toList()

/** The largest total. If nothing is called a total, what the card was charged, and then the largest price. */
private fun totalOn(rows: List<String>): Long? {
    val lower = rows.map { it.lowercase() }
    val totals = lower.flatMapIndexed { i, row ->
        if (!TOTAL.containsMatchIn(row) || (NOT_THE_TOTAL.containsMatchIn(row) && !INCLUDES_GST.containsMatchIn(row)) || row.contains(Regex("sub[ -]?t[o0]ta"))) return@flatMapIndexed emptyList()
        // Invoices often print the amount under the word instead of beside it.
        amountsIn(row).ifEmpty { if (row.any(Char::isDigit)) emptyList() else lower.getOrNull(i + 1)?.takeIf { it.none(Char::isLetter) }?.let(::amountsIn).orEmpty() }
    }
    return totals.maxOrNull()
        ?: lower.filter { PAID_BY.containsMatchIn(it) && !NOT_THE_PRICE.containsMatchIn(it) }.flatMap(::amountsIn).maxOrNull()
        ?: lower.filterNot { NOT_THE_PRICE.containsMatchIn(it) }.flatMap(::amountsIn).maxOrNull()
}

/** GST is never more than an eleventh of the total, which rules out the prices printed beside it. */
private fun gstOn(rows: List<String>, totalCents: Long): Long? {
    val mentions = rows.map { it.lowercase() }.filter { Regex("""\bgst\b""").containsMatchIn(it) }
    val most = gstIn(totalCents)
    // A cent or two either way comes from rounding each item.
    val found = mentions.flatMap(::amountsIn).filter { it <= most + 2 }.maxOrNull()
    return when {
        found != null -> min(found, most)
        mentions.any { Regex("""\b0[.,]00\b""").containsMatchIn(it) || Regex("""\bno gst\b""").containsMatchIn(it) } -> 0
        else -> null
    }
}

// Dates

private const val MONTH_NAMES = "jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec"
private val DAY_FIRST = Regex("""(?<![\d.$])(\d{1,2})\s?([/.-])\s?(\d{1,2})\s?\2\s?(\d{4}|\d{2})(?!\d)""")
private val YEAR_FIRST = Regex("""(?<!\d)(\d{4})([/.-])(\d{1,2})\2(\d{1,2})(?!\d)""")
private val DAY_THEN_NAME = Regex("""(?<!\d)(\d{1,2})(?:st|nd|rd|th)?[\s.,/-]*($MONTH_NAMES)[a-z]*[\s.,'/-]*(\d{4}|\d{2})(?![\d:])""")
private val NAME_THEN_DAY = Regex("""\b($MONTH_NAMES)[a-z]*[\s.]*(\d{1,2})(?:st|nd|rd|th)?[\s,]+(\d{4})(?!\d)""")
private val ANOTHER_DATE = Regex("""\b(due|expir\w*|exp|valid|until|return\w*|warranty|period|from|since|next)\b""")

/** Older than this, it is more likely a number that only looks like a date. */
private const val OLDEST_DAYS = 6 * 366L

private fun dayOn(rows: List<String>, today: Long): Long? {
    val (other, likely) = rows.map { it.lowercase() }.partition { ANOTHER_DATE.containsMatchIn(it) }
    return (likely + other).firstNotNullOfOrNull { row -> daysIn(row).firstOrNull { it in today - OLDEST_DAYS..today } }
}

private fun daysIn(row: String): List<Long> {
    fun MatchResult.part(i: Int) = groupValues[i]
    fun month(name: String) = MONTH_NAMES.split("|").indexOf(name) + 1
    return (
        YEAR_FIRST.findAll(row).map { epochDay(it.part(1), it.part(3).toInt(), it.part(4)) } +
            // Some online shops write the month first, which only shows when the day is past the 12th.
            DAY_FIRST.findAll(row).map { epochDay(it.part(4), it.part(3).toInt(), it.part(1)) ?: epochDay(it.part(4), it.part(1).toInt(), it.part(3)) } +
            DAY_THEN_NAME.findAll(row).map { epochDay(it.part(3), month(it.part(2)), it.part(1)) } +
            NAME_THEN_DAY.findAll(row).map { epochDay(it.part(3), month(it.part(1)), it.part(2)) }
        ).filterNotNull().toList()
}

private fun epochDay(year: String, month: Int, day: String): Long? = try {
    LocalDate.of(if (year.length == 2) 2000 + year.toInt() else year.toInt(), month, day.toInt()).toEpochDay()
} catch (_: DateTimeException) {
    null
}

// The shop

private const val HEADING_ROWS = 8
private val NOT_A_NAME = Regex(
    """\b(tax|invoice|receipt|abn|acn|welcome|thank|phone|ph|tel|fax|mob|mobile|email|www|https?|copy|date|time|order|bill to|sold to|ship to|page|customer|served|cashier|operator|register|terminal|eftpos|visa|mastercard|total|amount|qty|item|description|hours|australia)\b|@|\.com|\.au|\d{4}|\$""",
)
private val ADDRESS = Regex("""\d.*\b(street|st|road|rd|avenue|ave|highway|hwy|drive|dr|lane|terrace|tce|parade|pde|crescent|cres|way|place|pl)\b""")

/** The tallest line near the top that reads like a name. */
private fun headingOn(rows: List<ReceiptRow>): String? {
    val names = rows.take(HEADING_ROWS).filter { row ->
        val text = row.text.trim()
        text.length in 2..40 && text.count(Char::isLetter) >= 2 && text.count(Char::isLetter) * 10 >= text.count { !it.isWhitespace() } * 7 &&
            !NOT_A_NAME.containsMatchIn(text.lowercase()) && !ADDRESS.containsMatchIn(text.lowercase()) && amountsIn(text).isEmpty()
    }
    val tallest = names.maxOfOrNull { it.height } ?: return null
    return names.first { it.height >= tallest * 0.8f }.text.trim().trim('*', '-', '.', ',', ':', ' ').replace(Regex("\\s+"), " ").asName().ifBlank { null }
}

private val SMALL_WORDS = setOf("and", "of", "the", "for", "at", "in", "on", "to", "by")
private val COMPANY_WORDS = setOf("co", "pty", "ltd", "inc")

/** "THE HARP SHOP" becomes "The Harp Shop". Short words stay as they are, because "BP" is a name. */
private fun String.asName(): String {
    if (any(Char::isLowerCase)) return this
    return lowercase().split(" ").withIndex().joinToString(" ") { (i, word) ->
        when {
            word in SMALL_WORDS -> if (i == 0) word.replaceFirstChar(Char::uppercase) else word
            word.length <= 3 && word.trim('.') !in COMPANY_WORDS -> word.uppercase()
            else -> word.split("-").joinToString("-") { it.replaceFirstChar(Char::uppercase) }
        }
    }
}

/** Whole words only, ignoring the spaces and punctuation between them. */
private fun String.mentions(name: String): Boolean {
    val words = Regex("[\\p{L}\\d]+").findAll(name).map { it.value }.toList()
    if (words.sumOf { it.length } < 2) return false
    return Regex(words.joinToString("\\W*", "\\b", "\\b"), RegexOption.IGNORE_CASE).containsMatchIn(this)
}

// The category

private val CATEGORY_WORDS = mapOf(
    ExpenseCategory.STRINGS to "(?<!\\d[ -])string|strings|gut",
    ExpenseCategory.REPAIRS to "repairs?|regulation|servicing",
    ExpenseCategory.INSURANCE to "insurance|premium",
    ExpenseCategory.SHEET_MUSIC to "sheet music|score",
    ExpenseCategory.PARKING to "parking|car park|tolls?|linkt",
    ExpenseCategory.TRAVEL to "flights?|airlines?|airways|hotel|motel|boarding",
    ExpenseCategory.ADVERTISING to "advertising|business cards?|flyers?|facebook ads|google ads",
    ExpenseCategory.PHONE to "telstra|optus|vodafone|nbn|broadband|mobile plan|data plan",
    ExpenseCategory.MUSICIANS to "commission|booking agent|entertainment agency",
    ExpenseCategory.TRAINING to "workshop|masterclass|course|conference",
    ExpenseCategory.ADMIN to "subscription|membership|domain name|hosting",
).mapValues { Regex("\\b(${it.value})\\b") }

/** Only when the words point to a single category. */
internal fun categoryOf(rows: List<String>): ExpenseCategory? {
    val text = rows.joinToString("\n").lowercase()
    return CATEGORY_WORDS.filterValues { it.containsMatchIn(text) }.keys.singleOrNull()
}
