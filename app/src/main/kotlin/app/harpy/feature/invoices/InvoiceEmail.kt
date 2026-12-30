package app.harpy.feature.invoices

import app.harpy.data.Booking
import app.harpy.data.Client
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.data.InvoiceLine
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.summarise
import app.harpy.feature.paper.filled

/*
 * The words that go with a quote or an invoice, and how messages start and end. The website's own copy
 * is in web/site/js/sums/documents.js.
 */

/** What the email with an invoice says until the harpist writes their own. */
const val INVOICE_EMAIL = "Hi [name],\n\nHere is [invoice]. [what to pay]"

/** The words in brackets that Harpy fills in for each invoice. [about] says what the harpist gets. */
enum class EmailDetail(val label: String, val about: String) {
    NAME("name", "What you call them"),
    INVOICE("invoice", "Its number and what it's for"),
    PAYMENT("what to pay", "How much is due and when, a deposit, or that it's paid"),
    NUMBER("invoice number", "Only the number"),
    EVENT("event", "What they booked, when and where"),
    TOTAL("total", "The whole amount"),
    ;

    val token: String get() = "[$label]"
}

internal val IN_BRACKETS = Regex("\\[[^\\[\\]]+]")

/** The harpist's own wording for the email with an invoice, or the wording Harpy starts with. */
val HarpyData.invoiceEmail: String get() = settings.invoiceEmail.ifBlank { INVOICE_EMAIL }

/** What to store for [typed]. Harpy's own wording isn't stored, and neither is an empty message. */
fun invoiceEmailToSave(typed: String): String = typed.trim().let { if (it == INVOICE_EMAIL) "" else it }

/** Why [wording] can't be used, or blank. A client would get the brackets just as they are. */
fun invoiceEmailProblem(wording: String): String =
    IN_BRACKETS.findAll(wording).map { it.value }.firstOrNull { found -> EmailDetail.entries.none { it.token == found.lowercase() } }
        ?.let { "Harpy can't fill in $it. Choose one from the list, or take the brackets off." }.orEmpty()

/**
 * [wording] with each part in brackets replaced by its value. One with nothing to say leaves no gap, and
 * one that starts a sentence gets a capital.
 */
internal fun fillIn(wording: String, values: Map<String, String>): String {
    val made = StringBuilder()
    var from = 0
    for (match in IN_BRACKETS.findAll(wording)) {
        made.append(wording, from, match.range.first)
        from = match.range.last + 1
        val value = values[match.value.lowercase()] ?: match.value
        val before = made.trimEnd(' ')
        val starts = before.isEmpty() || before.last() == '\n'
        if (value.isNotEmpty()) {
            made.append(if (starts || before.last() in ".!?") value.replaceFirstChar { it.uppercase() } else value)
            continue
        }
        val rest = wording.substring(from).trimStart(' ')
        when {
            starts && (rest.isEmpty() || rest[0] == '\n') -> made.setLength(made.trimEnd().length)
            starts -> from = wording.length - rest.length
            else -> made.setLength(before.length)
        }
    }
    return made.append(wording, from, wording.length).trim().toString()
}

/** What goes in the email with the PDF. The person can change it before sending. [again] is for one that takes the place of an older copy. */
fun HarpyData.coverMessage(invoice: Invoice, today: Long, again: Boolean = false): String {
    val summary = summarise(if (invoice.status == DocumentStatus.DRAFT) invoice.copy(status = DocumentStatus.SENT) else invoice, today)
    val about = forWhat(invoice)
    if (invoice.kind == DocumentKind.QUOTE) {
        return greeting(client(invoice.clientId)) + "\n\n" +
            "${if (again) "Here is an updated copy of" else "Thank you for getting in touch. Here is"} my quote$about, for ${summary.totalCents.asMoney()}. It's valid until ${invoice.dueDate.asLongDate()}${if (invoice.depositCents > 0) ", and a deposit of ${invoice.depositCents.asMoney()} holds the ${if (bookingsOn(invoice.id).size > 1) "dates" else "date"}" else ""}. Please let me know if you'd like to go ahead, or if you have any questions."
    }
    val due = summary.nextDue
    val credit = paymentsOf(invoice.id).filter { it.creditInvoiceId != null }.sumOf { it.amountCents }.takeIf { it > 0 }
    val toPay = when {
        // Whatever else was paid came from another invoice, and saying thank you for it again would puzzle them.
        due == null && summary.paidCents > 0 && paymentsOf(invoice.id).all { it.creditInvoiceId != null } -> "Your credit covers it, so there's nothing to pay."
        due == null && summary.paidCents > 0 -> "It shows what you've paid, and there's nothing left to pay. Thank you."
        due == null -> ""
        due.isDeposit -> "A deposit of ${due.cents.asMoney()} is due by ${due.date.asLongDate()}, and the balance by ${invoice.dueDate.asLongDate()}."
        else -> "${due.cents.asMoney()} is due by ${due.date.asLongDate()}${credit?.let { ", after your credit of ${it.asMoney()}" }.orEmpty()}."
    }
    val replaces = if (again) "Please use it in place of the one I sent before." else ""
    val wording = invoiceEmail
    // They have to be told, even when the harpist's own wording leaves out what to pay.
    val saysWhatToPay = wording.contains(EmailDetail.PAYMENT.token, ignoreCase = true)
    val message = fillIn(
        wording,
        EmailDetail.entries.associate { detail ->
            detail.token to when (detail) {
                EmailDetail.NAME -> nameFor(client(invoice.clientId))
                EmailDetail.INVOICE -> "${if (again) "an updated copy of " else ""}invoice ${invoice.number}$about"
                EmailDetail.PAYMENT -> listOf(toPay, replaces).filled().joinToString(" ")
                EmailDetail.NUMBER -> invoice.number
                EmailDetail.EVENT -> about.removePrefix(" for ").ifEmpty { "harp music" }
                EmailDetail.TOTAL -> summary.totalCents.asMoney()
            }
        },
    )
    return if (saysWhatToPay) message else listOf(message, replaces).filled().joinToString("\n\n")
}

/** An invoice to try the wording on: the newest one, or a made-up one before there are any. */
class EmailExample(val title: String, val message: String)

fun HarpyData.invoiceEmailExample(wording: String, today: Long): EmailExample {
    val trying = copy(settings = settings.copy(invoiceEmail = wording))
    invoices.filter { it.kind == DocumentKind.INVOICE && it.status != DocumentStatus.VOID }.maxWithOrNull(compareBy({ it.issueDate }, { it.id }))
        ?.let { return EmailExample("With ${it.number} it says", trying.coverMessage(it, today)) }
    val invoice = Invoice(-1, number = "INV-0024", clientId = -1, bookingId = -1, issueDate = today, dueDate = today + settings.paymentTermDays)
    val made = trying.copy(
        clients = listOf(Client(-1, "Alex Example", greetingName = "Alex")), bookings = listOf(Booking(-1, clientId = -1, date = today + 40)),
        invoices = listOf(invoice), invoiceLines = listOf(InvoiceLine(-1, -1, unitCents = 119_000)),
    )
    return EmailExample("It could say", made.coverMessage(invoice, today))
}

/** The name the harpist calls them by, or their whole name if that was never filled in. */
private fun nameFor(client: Client?): String = client?.greetingName.orEmpty().ifBlank { client?.name.orEmpty() }.trim()

/** "Hi Mia," */
fun greeting(client: Client?): String = listOf("Hi", nameFor(client)).filled().joinToString(" ") + ","

/** For the end of a text message, where nothing else says who it is from. Emails have the harpist's own signature. */
fun HarpyData.signOff(): String = "Kind regards,\n${settings.businessName}".trim()

/** [message] as it goes in a text, or anywhere else that has no signature. */
fun HarpyData.signedOff(message: String): String = message + "\n\n" + signOff()

/** [message] as it goes in an email that Harpy sends by itself. Email apps add the harpist's signature on their own, but only to what is written in them. */
fun HarpyData.withSignature(message: String): String = settings.emailSignature.trim().let { if (it.isEmpty()) message else "$message\n\n$it" }
