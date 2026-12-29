package app.harpy.feature.invoices

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.data.InvoiceBooking
import app.harpy.data.typeInSentence
import app.harpy.data.typeName
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.summarise
import app.harpy.feature.paper.Paper
import app.harpy.feature.paper.PaperFact
import app.harpy.feature.paper.PaperRow
import app.harpy.feature.paper.PaperSection
import app.harpy.feature.paper.filled
import app.harpy.feature.paper.paperBrand
import kotlin.math.abs

/** The name of a public sort of event, such as "Christmas in the atrium". Other bookings go by their type. */
internal fun Booking.ownName(): String = if (type == BookingType.EVENT || type == BookingType.OTHER) title.trim() else ""

/** An "Other" that the harpist never described is a performance, because the client reads this. */
private val Booking.isUndescribed: Boolean get() = type == BookingType.OTHER && otherType.isBlank()

fun Booking.kindOfEvent(): String = ownName().ifEmpty { if (isUndescribed) "Performance" else typeName }

/** Nobody is having their own funeral, so a message to the family says "the". */
private val Booking.yourOrThe: String get() = if (type == BookingType.FUNERAL) "the" else "your"

/** "your wedding", "the funeral" or the name of a public event, for the middle of a sentence. See [whose]. */
fun Booking.yourEvent(whose: String = yourOrThe): String = ownName().ifEmpty { "$whose " + if (isUndescribed) "performance" else typeInSentence }

private fun Booking.whenAndWhere() = " on ${date.asLongDate()}" + if (venue.isBlank()) "" else " at ${venue.trim()}"

/** "Wedding on 3 January 2027 at Sandalford Estate" */
fun Booking.occasion(): String = kindOfEvent() + whenAndWhere()

/** " for your wedding on 3 January 2027 at Sandalford Estate" */
fun Booking.forWhat(whose: String = yourOrThe): String = " for ${yourEvent(whose)}${whenAndWhere()}"

/** Who booked it, when that isn't [payerId], such as the couple whose planner pays or the family whose plan manager does. */
fun HarpyData.bookerOf(booking: Booking, payerId: Long): Client? = client(booking.clientId)?.takeIf { it.id != payerId && it.name.isNotBlank() }

/** [occasion] for the top of a paper, with who booked it when the paper is for somebody else. */
fun HarpyData.occasionFor(booking: Booking?, payerId: Long): String =
    booking?.occasion().orEmpty() + booking?.let { bookerOf(it, payerId) }?.let { ", booked by ${it.name.trim()}" }.orEmpty()

private const val SAME_WEDDING_DAYS = 30L

/** An agency, a planner or a venue books weddings that aren't its own. Two of them well apart give it away. */
fun HarpyData.isForOthers(booking: Booking): Boolean = booking.type == BookingType.WEDDING && booking.clientId != null && bookingsOf(booking.clientId).any {
    it.type == BookingType.WEDDING && it.status != BookingStatus.CANCELLED && abs(it.date - booking.date) > SAME_WEDDING_DAYS
}

/** "your" to go before the event, or "the" for a reader who didn't book it, or who books for other people. */
fun HarpyData.whose(booking: Booking, readerId: Long?): String = if (booking.clientId != null && booking.clientId != readerId || isForOthers(booking)) "the" else booking.yourOrThe

fun Client?.addressLines(): List<String> = listOf(this?.name.orEmpty(), this?.address.orEmpty(), this?.email.orEmpty()).filled()

/**
 * A tax invoice needs those words, the seller and ABN, the date, each item with its quantity and
 * price, and the GST; from $1,000 it names the buyer too. Without GST registration it must not be
 * called a tax invoice.
 */
fun HarpyData.paperFor(invoice: Invoice): Paper {
    val isQuote = invoice.kind == DocumentKind.QUOTE
    // A draft is printed just before it is sent, so work out what is due as if it already was.
    val summary = summarise(if (invoice.status == DocumentStatus.DRAFT) invoice.copy(status = DocumentStatus.SENT) else invoice, invoice.issueDate)
    val payments = paymentsOf(invoice.id)
    val due = summary.nextDue

    return Paper(
        title = when {
            isQuote -> "Quote"
            invoice.includesGst -> "Tax invoice"
            else -> "Invoice"
        } + if (invoice.status == DocumentStatus.VOID) " (void)" else "",
        number = invoice.number,
        brand = paperBrand(),
        facts = listOfNotNull(
            PaperFact("Date", invoice.issueDate.asLongDate()),
            if (isQuote) PaperFact("Valid until", invoice.dueDate.asLongDate())
            else due?.let { PaperFact(if (it.isDeposit) "Balance due" else "Due", invoice.dueDate.asLongDate()) },
        ),
        client = client(invoice.clientId).addressLines(),
        occasion = occasionFor(booking(invoice.bookingId), invoice.clientId),
        rows = linesOf(invoice.id).map { PaperRow(it.description, it.quantity.toString(), it.unitCents.asMoney(), (it.quantity * it.unitCents).asMoney()) },
        totals = buildList {
            add(PaperFact("Total", summary.totalCents.asMoney(), strong = true))
            if (invoice.includesGst) add(PaperFact("Includes GST of", summary.gstCents.asMoney()))
            payments.forEach { add(PaperFact(creditLabel(it) ?: "${if (it.amountCents < 0) "Refunded" else "Paid"} ${it.date.asLongDate()}", it.amountCents.asMoney())) }
            if (payments.isNotEmpty() && invoice.status != DocumentStatus.VOID) add(PaperFact("Still to pay", maxOf(0, summary.owingCents).asMoney(), strong = true))
        },
        sections = buildList {
            if (due?.isDeposit == true) {
                val rest = summary.owingCents - due.cents
                add(PaperSection("When to pay", "Deposit of ${due.cents.asMoney()} by ${due.date.asLongDate()}\nBalance of ${rest.asMoney()} by ${invoice.dueDate.asLongDate()}"))
            }
            if (isQuote && invoice.depositCents > 0) add(PaperSection("Deposit", "${invoice.depositCents.asMoney()} to confirm the ${if (bookingsOn(invoice.id).size > 1) "bookings" else "booking"}"))
            if (due != null && settings.paymentDetails.isNotBlank()) {
                add(PaperSection("How to pay", "${settings.paymentDetails.trim()}\nReference: ${invoice.number}"))
            }
            if (invoice.notes.isNotBlank()) add(PaperSection("Notes", invoice.notes.trim()))
            if (!invoice.includesGst) add(PaperSection("", "No GST has been charged."))
        },
    )
}

/** The quote or invoice as it would be if [form] was saved now, with the number it would get. */
fun HarpyData.paperFor(form: InvoiceForm): Paper {
    val invoice = form.savedInvoice().let { if (it.number.isBlank()) it.copy(number = it.kind.number(if (it.kind == DocumentKind.QUOTE) settings.nextQuoteNumber else settings.nextInvoiceNumber)) else it }
    return copy(
        invoices = invoices.filterNot { it.id == invoice.id } + invoice,
        invoiceLines = invoiceLines.filterNot { it.invoiceId == invoice.id } + form.savedLines().map { it.copy(invoiceId = invoice.id) },
        invoiceBookings = invoiceBookings.filterNot { it.invoiceId == invoice.id } + form.covers.map { InvoiceBooking(invoice.id, it) },
    ).paperFor(invoice)
}

/** What goes in the email with the PDF. The person can change it before sending. [again] is for one that takes the place of an older copy. */
fun HarpyData.coverMessage(invoice: Invoice, today: Long, again: Boolean = false): String {
    val summary = summarise(if (invoice.status == DocumentStatus.DRAFT) invoice.copy(status = DocumentStatus.SENT) else invoice, today)
    val about = forWhat(invoice)
    val due = summary.nextDue
    val credit = paymentsOf(invoice.id).filter { it.creditInvoiceId != null }.sumOf { it.amountCents }.takeIf { it > 0 }
    val here = "Here is ${if (again) "an updated copy of " else ""}invoice ${invoice.number}$about"
    val body = when {
        invoice.kind == DocumentKind.QUOTE ->
            "${if (again) "Here is an updated copy of" else "Thank you for getting in touch. Here is"} my quote$about, for ${summary.totalCents.asMoney()}. It's valid until ${invoice.dueDate.asLongDate()}${if (invoice.depositCents > 0) ", and a deposit of ${invoice.depositCents.asMoney()} holds the ${if (bookingsOn(invoice.id).size > 1) "dates" else "date"}" else ""}. Please let me know if you'd like to go ahead, or if you have any questions."
        // Whatever else was paid came from another invoice, and saying thank you for it again would puzzle them.
        due == null && summary.paidCents > 0 && paymentsOf(invoice.id).all { it.creditInvoiceId != null } -> "$here. Your credit covers it, so there's nothing to pay."
        due == null && summary.paidCents > 0 -> "Thank you for your payment. $here, showing what you've paid."
        due == null -> "$here."
        due.isDeposit -> "$here. A deposit of ${due.cents.asMoney()} is due by ${due.date.asLongDate()}, and the balance by ${invoice.dueDate.asLongDate()}."
        else -> "$here. ${due.cents.asMoney()} is due by ${due.date.asLongDate()}${credit?.let { ", after your credit of ${it.asMoney()}" }.orEmpty()}."
    }
    val replaces = if (again && invoice.kind == DocumentKind.INVOICE) " Please use it in place of the one I sent before." else ""
    return greeting(client(invoice.clientId)) + "\n\n" + body + replaces + "\n\n" + signOff()
}

/** "Hi Mia,", with the name the harpist calls them by, or their whole name if that was never filled in. */
fun greeting(client: Client?): String = listOf("Hi", client?.greetingName.orEmpty().ifBlank { client?.name.orEmpty() }.trim()).filled().joinToString(" ") + ","

fun HarpyData.signOff(): String = "Kind regards,\n${settings.businessName}".trim()
