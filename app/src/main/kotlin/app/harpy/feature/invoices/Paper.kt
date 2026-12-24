package app.harpy.feature.invoices

import app.harpy.data.BookingType
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.summarise

/** The words on a printed quote or invoice, ready to be laid out by [PaperPrinter]. */
data class Paper(
    val title: String,
    val number: String,
    val business: String,
    val businessDetails: List<String>,
    val facts: List<PaperFact>,
    val client: List<String>,
    val occasion: String,
    val rows: List<PaperRow>,
    val totals: List<PaperFact>,
    val sections: List<PaperSection>,
)

data class PaperFact(val label: String, val value: String, val strong: Boolean = false)
data class PaperRow(val description: String, val quantity: String, val each: String, val amount: String)
data class PaperSection(val heading: String, val text: String)

/**
 * A tax invoice needs those words, the seller and ABN, the date, each item with its quantity and
 * price, and the GST; from $1,000 it names the buyer too. Without GST registration it must not be
 * called a tax invoice.
 */
fun HarpyData.paperFor(invoice: Invoice): Paper {
    val isQuote = invoice.kind == DocumentKind.QUOTE
    // A draft is printed just before it is sent, so work out what is due as if it already was.
    val summary = summarise(if (invoice.status == DocumentStatus.DRAFT) invoice.copy(status = DocumentStatus.SENT) else invoice, invoice.issueDate)
    val total = summary.totalCents
    val payments = paymentsOf(invoice.id)
    val client = client(invoice.clientId)
    val due = summary.nextDue

    return Paper(
        title = when {
            isQuote -> "Quote"
            invoice.includesGst -> "Tax invoice"
            else -> "Invoice"
        } + if (invoice.status == DocumentStatus.VOID) " (void)" else "",
        number = invoice.number,
        business = settings.businessName,
        businessDetails = listOf(settings.abn.let { if (it.isBlank()) "" else "ABN ${spacedAbn(it)}" }, settings.address, settings.phone, settings.email).filled(),
        facts = listOfNotNull(
            PaperFact("Date", invoice.issueDate.asLongDate()),
            if (isQuote) PaperFact("Valid until", invoice.dueDate.asLongDate()) else due?.let { PaperFact(if (it.isDeposit) "Balance due" else "Due", invoice.dueDate.asLongDate()) },
        ),
        client = listOf(client?.name.orEmpty(), client?.address.orEmpty(), client?.email.orEmpty()).filled(),
        occasion = booking(invoice.bookingId)?.let {
            val what = if (it.type == BookingType.OTHER) "Booking" else it.type.label
            "$what on ${it.date.asLongDate()}" + if (it.venue.isBlank()) "" else " at ${it.venue.trim()}"
        }.orEmpty(),
        rows = linesOf(invoice.id).map { PaperRow(it.description, it.quantity.toString(), it.unitCents.asMoney(), (it.quantity * it.unitCents).asMoney()) },
        totals = buildList {
            add(PaperFact("Total", total.asMoney(), strong = true))
            if (invoice.includesGst) add(PaperFact("Includes GST of", summary.gstCents.asMoney()))
            payments.forEach { add(PaperFact("${if (it.amountCents < 0) "Refunded" else "Paid"} ${it.date.asLongDate()}", it.amountCents.asMoney())) }
            if (payments.isNotEmpty() && invoice.status != DocumentStatus.VOID) add(PaperFact("Still to pay", maxOf(0, summary.owingCents).asMoney(), strong = true))
        },
        sections = buildList {
            if (due?.isDeposit == true) {
                val rest = summary.owingCents - due.cents
                add(PaperSection("When to pay", "Deposit of ${due.cents.asMoney()} by ${due.date.asLongDate()}\nBalance of ${rest.asMoney()} by ${invoice.dueDate.asLongDate()}"))
            }
            if (isQuote && invoice.depositCents > 0) add(PaperSection("Deposit", "${invoice.depositCents.asMoney()} to confirm the booking"))
            if (due != null && settings.paymentDetails.isNotBlank()) {
                add(PaperSection("How to pay", "${settings.paymentDetails.trim()}\nReference: ${invoice.number}"))
            }
            if (invoice.notes.isNotBlank()) add(PaperSection("Notes", invoice.notes.trim()))
            if (!invoice.includesGst) add(PaperSection("", "No GST has been charged."))
        },
    )
}

/** An ABN is written as 51 824 753 556, however it was typed. */
fun spacedAbn(abn: String): String {
    val digits = abn.filterNot { it.isWhitespace() }
    return if (digits.length == 11) "${digits.take(2)} ${digits.drop(2).chunked(3).joinToString(" ")}" else abn
}

private fun List<String>.filled() = map { it.trim() }.filter { it.isNotEmpty() }

fun Paper.fileName(): String = listOf(number, business).filled().joinToString(" ") + ".pdf"

fun Paper.subject(): String = "$title $number" + if (business.isBlank()) "" else " from $business"
