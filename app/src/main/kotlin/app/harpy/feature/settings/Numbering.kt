package app.harpy.feature.settings

import app.harpy.data.DocumentKind
import app.harpy.data.HarpyData
import app.harpy.data.Settings

/**
 * The lowest number that the next invoice or quote can have. It is past every one in use, not just a
 * free one, because the numbers after it have to be free as well. One in Recently deleted still
 * counts, as it can be put back.
 */
fun HarpyData.lowestNextNumber(kind: DocumentKind): Int {
    // One from another system, such as INV-2026-014, isn't one of these.
    val number = Regex("\\b${kind.numberPrefix}(\\d{1,8})\\b(?![-/.]\\w)")
    return (invoices.map { it.number } + deleted.map { it.title }).flatMap { text -> number.findAll(text).map { it.groupValues[1].toInt() } }.maxOrNull().let { (it ?: 0) + 1 }
}

/** Why the next number can't be [next], or blank. */
fun HarpyData.numberProblem(kind: DocumentKind, next: Int): String {
    val lowest = lowestNextNumber(kind)
    return if (next >= lowest) "" else "${kind.number(lowest - 1)} has been used, so choose $lowest or higher."
}

/** The numbers someone changed on the form, over what is stored, which may have moved on while the form was open. */
fun Settings.withNumbers(before: Settings, now: Settings): Settings = copy(
    nextQuoteNumber = if (nextQuoteNumber != before.nextQuoteNumber) nextQuoteNumber else now.nextQuoteNumber,
    nextInvoiceNumber = if (nextInvoiceNumber != before.nextInvoiceNumber) nextInvoiceNumber else now.nextInvoiceNumber,
)
