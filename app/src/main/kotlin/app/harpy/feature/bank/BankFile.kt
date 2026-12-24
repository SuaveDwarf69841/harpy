package app.harpy.feature.bank

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.text.ParsePosition
import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField
import java.util.Locale
import kotlin.math.abs

/*
 * Reads the CSV that a bank's website gives for a list of transactions. Every bank lays it out its
 * own way, and some leave out the headings, so the columns are found by their names when they have
 * them and by what is in them when they don't.
 */

/** One line of a file. [amountCents] is negative for money going out. */
data class FileLine(val date: Long, val description: String, val amountCents: Long)

sealed interface BankFile {
    /** [skipped] rows had something in them but no date or amount that made sense. */
    data class Read(val lines: List<FileLine>, val skipped: Int) : BankFile
    enum class Problem(val message: String) : BankFile {
        PDF("That's a PDF. Harpy needs the CSV file, which most banks offer beside it under Export or Download."),
        SPREADSHEET("That's a spreadsheet. Harpy needs a CSV file. If your bank only gives you this one, open it in a spreadsheet app and save it as CSV."),
        NOT_FOUND("Harpy couldn't find dates and amounts in that file. Choose the CSV download from your bank's website."),
        EMPTY("There are no transactions in that file."),
        TOO_BIG("That file is too big to be a bank statement."),
        UNREADABLE("That file couldn't be opened. Try saving it on this phone first."),
    }
}

/** Years of transactions fit in this. */
const val MOST_BYTES = 8_000_000

fun readBankFile(bytes: ByteArray): BankFile {
    if (bytes.size > MOST_BYTES) return BankFile.Problem.TOO_BIG
    if (bytes.startsWith("%PDF")) return BankFile.Problem.PDF
    // An .xlsx is a zip, and an old .xls starts with the mark of an Office file.
    if (bytes.startsWith("PK") || bytes.size > 1 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte()) return BankFile.Problem.SPREADSHEET
    val rows = csvRows(decode(bytes)).filter { row -> row.any { it.isNotBlank() } }
    if (rows.isEmpty()) return BankFile.Problem.EMPTY
    val heading = rows.take(MOST_PREAMBLE).indexOfFirst(::isHeading)
    val body = rows.drop(heading + 1)
    val columns = (if (heading >= 0) namedColumns(rows[heading], body) else null) ?: guessedColumns(body)
    if (columns == null) return if (heading >= 0 && body.isEmpty()) BankFile.Problem.EMPTY else BankFile.Problem.NOT_FOUND
    val lines = body.mapNotNull(columns::read)
    return if (lines.isEmpty()) BankFile.Problem.EMPTY else BankFile.Read(lines.filter { it.amountCents != 0L }, body.size - lines.size)
}

/** Some banks put the account's name and number above the headings. */
private const val MOST_PREAMBLE = 12

private fun ByteArray.startsWith(text: String) = size >= text.length && text.indices.all { this[it] == text[it].code.toByte() }

private fun decode(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    String(bytes, Charset.forName("windows-1252"))
}.removePrefix("\uFEFF")

/** Splits up a CSV, with commas, semicolons or tabs between the values. Values in quotes may hold any of those, and new lines. */
internal fun csvRows(text: String): List<List<String>> {
    val start = text.lineSequence().filter { it.isNotBlank() }.take(MOST_PREAMBLE).joinToString("\n")
    val separator = listOf(',', ';', '\t').maxBy { mark -> start.count { it == mark } }
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val value = StringBuilder()
    var quoted = false
    var i = 0
    fun endValue() { row += value.toString().trim(); value.clear() }
    fun endRow() { endValue(); rows += row; row = mutableListOf() }
    while (i < text.length) {
        val c = text[i]
        when {
            quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { value.append('"'); i++ }
            c == '"' && (quoted || value.isBlank()) -> quoted = !quoted
            quoted -> value.append(c)
            c == separator -> endValue()
            c == '\n' -> endRow()
            c != '\r' -> value.append(c)
        }
        i++
    }
    if (value.isNotEmpty() || row.isNotEmpty()) endRow()
    return rows
}

private val MONEY = Regex("""[(+\-−]?\s*[$]?\s*[+\-−]?\s*[$]?\s*\d[\d,]*(\.\d{1,2})?\s*[)\-−]?\s*(CR|DR)?""", RegexOption.IGNORE_CASE)

/** "-45.00", "(45.00)", "$1,234.50", "45.00 DR". Null if it isn't an amount. */
internal fun parseBankAmount(text: String): Long? {
    val clean = text.trim()
    if (!MONEY.matches(clean)) return null
    val cents = clean.filter { it.isDigit() || it == '.' }.toBigDecimalOrNull()?.movePointRight(2)?.toLong() ?: return null
    val out = clean.startsWith("(") || clean.any { it == '-' || it == '−' } || clean.endsWith("DR", ignoreCase = true)
    return if (out) -cents else cents
}

/** Day first, because these are Australian banks. The month-first one is only for a file where nothing else fits. */
private val DATE_PATTERNS = listOf(
    "d/M/[uuuu][uu]", "uuuu-M-d", "d-M-[uuuu][uu]", "d.M.[uuuu][uu]", "d MMM [uuuu][uu]", "d MMMM uuuu", "d-MMM-[uuuu][uu]", "EEE d MMM uuuu", "EEE, d MMM uuuu", "MMM d, uuuu", "MMM d uuuu", "uuuuMMdd", "uuuu/M/d", "M/d/[uuuu][uu]",
).map { pattern ->
    // Two-digit years count from 2000.
    val builder = DateTimeFormatterBuilder().parseCaseInsensitive()
    pattern.split("[uuuu][uu]").forEachIndexed { i, part ->
        if (i > 0) builder.optionalStart().appendPattern("uuuu").optionalEnd().optionalStart().appendValueReduced(ChronoField.YEAR, 2, 2, 2000).optionalEnd()
        if (part.isNotEmpty()) builder.appendPattern(part)
    }
    builder.toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.SMART)
}

/** Reads the date at the start of [text] and allows a time after it. */
private fun readDate(text: String, pattern: java.time.format.DateTimeFormatter): LocalDate? {
    val at = ParsePosition(0)
    return try {
        val parsed = pattern.parse(text, at)
        val rest = text.substring(at.index)
        LocalDate.from(parsed).takeIf { rest.isEmpty() || rest[0] == 'T' || rest[0] == ' ' && rest.trim().firstOrNull()?.isDigit() == true && ':' in rest }
    } catch (_: DateTimeException) {
        null
    }?.takeIf { it.year in 1990..2100 }
}

/** The first way of writing dates that suits at least [tenths] in ten of [values]. */
private fun datePattern(values: List<String>, tenths: Int = 8): java.time.format.DateTimeFormatter? {
    val filled = values.filter { it.isNotBlank() }
    if (filled.isEmpty()) return null
    val best = DATE_PATTERNS.map { pattern -> pattern to filled.count { readDate(it, pattern) != null } }.maxBy { it.second }
    return best.first.takeIf { best.second * 10 >= filled.size * tenths }
}

/** Where everything is. Either [amount], with [direction] when that says which way it went, or one or both of [out] and [income]. */
private class Columns(
    val date: Int, val pattern: java.time.format.DateTimeFormatter, val descriptions: List<Int>, val amount: Int?, val out: Int?, val income: Int?, val direction: Int? = null,
) {
    fun read(row: List<String>): FileLine? {
        val day = row.getOrNull(date)?.let { readDate(it, pattern) } ?: return null
        val cents = if (amount != null) row.cents(amount)?.let { cents ->
            when (direction?.let { row.getOrNull(it) }?.let(::goesOut)) { true -> -abs(cents); false -> abs(cents); null -> cents }
        } else {
            val paid = row.cents(out)
            val received = row.cents(income)
            if (paid == null && received == null) null else abs(received ?: 0) - abs(paid ?: 0)
        }
        return FileLine(day.toEpochDay(), describe(row), cents ?: return null)
    }

    private fun List<String>.cents(column: Int?): Long? = column?.let { getOrNull(it) }?.let(::parseBankAmount)

    /** Banks often repeat themselves from one column to the next. */
    private fun describe(row: List<String>): String {
        val parts = descriptions.mapNotNull { row.getOrNull(it)?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null } }
        return parts.filterIndexed { i, part ->
            parts.withIndex().none { (j, other) -> j != i && other.contains(part, ignoreCase = true) && (other.length > part.length || j < i) }
        }.joinToString(", ").take(200)
    }
}

private val OUT_MARK = Regex("dr|debit|out|withdrawal", RegexOption.IGNORE_CASE)
private val IN_MARK = Regex("cr|credit|in|deposit", RegexOption.IGNORE_CASE)

/** What a cell such as "DR" or "Credit" says on its own. Null for anything else. */
private fun goesOut(cell: String): Boolean? = when {
    OUT_MARK.matches(cell.trim()) -> true
    IN_MARK.matches(cell.trim()) -> false
    else -> null
}

private val DATE_WORDS = listOf("date", "time", "posted")
private val OUT_WORDS = listOf("debit", "withdrawal", "money out", "paid out", "spent")
private val IN_WORDS = listOf("credit", "deposit", "money in", "paid in", "received")
private val AMOUNT_WORDS = listOf("amount", "total", "value")
private val DESCRIPTION_WORDS = listOf("description", "narrative", "narration", "detail", "payee", "merchant", "particular", "memo", "reference", "name")

private fun String.isAny(words: List<String>) = words.any { contains(it, ignoreCase = true) }

private fun isHeading(row: List<String>): Boolean =
    row.any { it.isAny(DATE_WORDS) } && row.any { it.isAny(AMOUNT_WORDS + OUT_WORDS + IN_WORDS) } && row.none { parseBankAmount(it) != null }

private fun namedColumns(heading: List<String>, body: List<List<String>>): Columns? {
    fun column(i: Int) = body.map { it.getOrNull(i).orEmpty() }
    fun hasAmounts(i: Int) = column(i).filter { it.isNotBlank() }.let { cells -> cells.count { parseBankAmount(it) != null } * 10 >= cells.size * 8 }
    // The heading says it's a date, so a short file can have a row of totals too.
    val date = heading.indices.filter { heading[it].isAny(DATE_WORDS) }.firstNotNullOfOrNull { i -> datePattern(column(i), tenths = 5)?.let { i to it } } ?: return null
    val money = heading.indices.filter { it != date.first && !heading[it].contains("balance", ignoreCase = true) && column(it).any(String::isNotBlank) && hasAmounts(it) }
    // "Debit or credit" and "Transaction type" hold words, so they have already gone.
    val out = money.firstOrNull { heading[it].isAny(OUT_WORDS) && !heading[it].isAny(IN_WORDS) }
    val income = money.firstOrNull { heading[it].isAny(IN_WORDS) && !heading[it].isAny(OUT_WORDS) }
    val single = money.filter { heading[it].isAny(AMOUNT_WORDS) && it != out && it != income }.let { found -> found.firstOrNull { heading[it].trim().equals("amount", ignoreCase = true) } ?: found.lastOrNull() }
    if (out == null && income == null && single == null) return null
    val split = out != null || income != null && single == null
    val descriptions = heading.indices.filter { it != date.first && it !in money && heading[it].isAny(DESCRIPTION_WORDS) && !heading[it].isAny(listOf("account", "category", "bank")) }
    // Some banks give every amount without a sign, and a column that says DR or CR.
    val direction = single?.takeIf { column(it).none { cell -> (parseBankAmount(cell) ?: 0) < 0 } }
        ?.let { heading.indices.firstOrNull { i -> column(i).filter { it.isNotBlank() }.let { cells -> cells.isNotEmpty() && cells.all { goesOut(it) != null } } } }
    return Columns(date.first, date.second, descriptions.take(3), single.takeUnless { split }, out.takeIf { split }, income.takeIf { split }, direction)
}

private fun guessedColumns(rows: List<List<String>>): Columns? {
    val sample = rows.take(200)
    val width = sample.maxOfOrNull { it.size } ?: return null
    fun column(i: Int) = sample.map { it.getOrNull(i).orEmpty() }
    val date = (0 until width).firstNotNullOfOrNull { i -> datePattern(column(i))?.let { i to it } } ?: return null
    val money = (0 until width).filter { i ->
        val cells = column(i).filter { it.isNotBlank() }
        i != date.first && cells.isNotEmpty() && cells.all { parseBankAmount(it) != null } && (cells.any { '.' in it || it[0] in "+-(" })
    }
    if (money.isEmpty()) return null
    val balance = money.firstOrNull { b -> money.any { a -> a != b && isBalanceOf(column(b), column(a)) } }
    val amounts = money - listOfNotNull(balance).toSet()
    // Two columns that are never filled on the same row are money out and money in, in that order.
    val split = amounts.size >= 2 && sample.none { row -> row.getOrNull(amounts[0]).orEmpty().isNotBlank() && row.getOrNull(amounts[1]).orEmpty().isNotBlank() }
    val description = (0 until width).filter { it != date.first && it !in money }.maxByOrNull { i -> column(i).sumOf { it.length } }
    return Columns(
        date.first, date.second, listOfNotNull(description),
        amount = if (split) null else amounts.firstOrNull() ?: return null, out = amounts[0].takeIf { split }, income = amounts.getOrNull(1).takeIf { split },
    )
}

/** Whether [balance] goes up and down by [amount], reading either down the page or up it. */
private fun isBalanceOf(balance: List<String>, amount: List<String>): Boolean {
    val pairs = balance.zip(amount).mapNotNull { (b, a) -> parseBankAmount(b)?.let { total -> parseBankAmount(a)?.let { total to it } } }
    if (pairs.size < 2) return false
    val steps = pairs.zipWithNext()
    return maxOf(steps.count { (one, two) -> two.first - one.first == two.second }, steps.count { (one, two) -> one.first - two.first == one.second }) * 10 >= steps.size * 8
}
