package app.harpy.feature.contracts

import androidx.room.withTransaction
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Contract
import app.harpy.data.ContractKind
import app.harpy.data.ContractStatus
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.Invoice
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.asTime
import app.harpy.domain.blockTime
import app.harpy.domain.summarise
import app.harpy.domain.timeBlock
import app.harpy.feature.invoices.addressLines
import app.harpy.feature.invoices.forWhat
import app.harpy.feature.invoices.greeting
import app.harpy.feature.invoices.kindOfEvent
import app.harpy.feature.invoices.occasion
import app.harpy.feature.invoices.signOff
import app.harpy.feature.paper.Paper
import app.harpy.feature.paper.PaperFact
import app.harpy.feature.paper.PaperSection
import app.harpy.feature.paper.PaperSignature
import app.harpy.feature.paper.Signature
import app.harpy.feature.paper.paperBrand
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One numbered part of an agreement. */
@Serializable
data class Clause(val heading: String = "", val text: String = "")

fun clausesOf(stored: String): List<Clause> = if (stored.isBlank()) emptyList() else Json.decodeFromString(stored)

fun List<Clause>.stored(): String = Json.encodeToString(map { Clause(it.heading.trim(), it.text.trim()) }.filter { it.heading.isNotEmpty() || it.text.isNotEmpty() })

/** Stands where a detail is still missing. Nobody can sign until every one is filled in. */
const val BLANK = "________"

fun List<Clause>.blanks(): Int = sumOf { Regex("_{4,}").findAll(it.text).count() }

/** The person's own wording for [kind], or the wording Harpy starts with. */
fun HarpyData.wordingFor(kind: ContractKind): List<Clause> =
    contractWordings.firstOrNull { it.kind == kind }?.let { clausesOf(it.clauses) } ?: startingWording(kind)

/** The words in brackets that can be used in the usual wording. */
enum class Detail(val label: String) {
    BUSINESS("your business"), CLIENT("client"), EVENT("event"), DATE("date"), START("start time"), FINISH("finish time"),
    ARRIVAL("arrival time"), VENUE("venue"), PAYMENT("fee and payment"),
    ;

    val token: String get() = "[$label]"
}

/** [wording] with the words in brackets replaced by what is known about this booking. */
fun HarpyData.fillIn(wording: List<Clause>, clientId: Long, booking: Booking?): List<Clause> {
    val block = booking?.timeBlock()
    val values = Detail.entries.associate { detail ->
        detail.token to when (detail) {
            Detail.BUSINESS -> settings.businessName.trim()
            Detail.CLIENT -> client(clientId)?.name?.trim().orEmpty()
            Detail.EVENT -> booking?.kindOfEvent().orEmpty()
            Detail.DATE -> booking?.date?.asLongDate().orEmpty()
            Detail.START -> booking?.startMinute?.asTime().orEmpty()
            Detail.FINISH -> booking?.endMinute?.asTime().orEmpty()
            Detail.ARRIVAL -> block?.arrive?.blockTime().orEmpty()
            Detail.VENUE -> booking?.let { listOf(it.venue, it.address).filter(String::isNotBlank).joinToString(", ") { part -> part.trim() } }.orEmpty()
            Detail.PAYMENT -> paymentText(priceFor(booking?.id, clientId))
        }.ifEmpty { BLANK }
    }
    val token = Regex("\\[[^\\[\\]]+]")
    return wording.map { clause -> clause.copy(text = token.replace(clause.text) { values[it.value.lowercase()] ?: it.value }) }
}

/** The invoice for the booking, or its quote if there is no invoice yet. */
private fun HarpyData.priceFor(bookingId: Long?, clientId: Long): Invoice? {
    if (bookingId == null) return null
    // One for several bookings doesn't say what this one costs.
    val documents = invoicesCovering(bookingId).filter { bookingsOn(it.id).size < 2 && it.clientId == clientId && it.status != DocumentStatus.VOID && it.status != DocumentStatus.DECLINED }
    return documents.filter { it.kind == DocumentKind.INVOICE }.maxByOrNull { it.id } ?: documents.maxByOrNull { it.id }
}

private fun HarpyData.paymentText(price: Invoice?): String {
    if (price == null) return "The fee is $BLANK, due by $BLANK."
    val total = summarise(price, price.issueDate).totalCents
    val fee = "The fee is ${total.asMoney()}${if (price.includesGst) ", including GST" else ""}"
    val deposit = price.depositCents
    val depositDate = price.depositDueDate
    val isQuote = price.kind == DocumentKind.QUOTE
    return when {
        deposit > 0 && depositDate != null ->
            "$fee. A deposit of ${deposit.asMoney()} is due by ${depositDate.asLongDate()} to hold the date. The balance of ${(total - deposit).asMoney()} is due by ${price.dueDate.asLongDate()}."
        deposit > 0 -> "$fee. A deposit of ${deposit.asMoney()} holds the date. The balance of ${(total - deposit).asMoney()} is due by the date on the invoice."
        isQuote -> "$fee, due by the date on the invoice."
        else -> "$fee, due by ${price.dueDate.asLongDate()}."
    }
}

fun kindFor(booking: Booking?): ContractKind = if (booking?.type == BookingType.LESSON) ContractKind.LESSONS else ContractKind.PERFORMANCE

fun HarpyData.newContract(bookingId: Long?, clientId: Long?, today: Long): Contract {
    val booking = booking(bookingId)
    val client = booking?.clientId ?: client(clientId)?.id ?: 0
    return Contract(clientId = client, bookingId = booking?.id, kind = kindFor(booking), date = today).let { it.copy(clauses = draftClauses(it)) }
}

/** The usual wording for this contract's kind, filled in from its client and booking. */
fun HarpyData.draftClauses(contract: Contract): String = fillIn(wordingFor(contract.kind), contract.clientId, booking(contract.bookingId)).stored()

/**
 * [contract] with what Harpy filled in from [before] now filled in from these records, or null if that
 * changes nothing or it is signed. In lines the harpist has reworded, only the booking's date changes.
 */
fun HarpyData.refilled(contract: Contract, before: HarpyData): Contract? {
    if (contract.status != ContractStatus.DRAFT) return null
    val lines = wordingFor(contract.kind).flatMap { it.text.lines() }.map { Clause(text = it) }
    fun HarpyData.fill() = fillIn(lines, contract.clientId, booking(contract.bookingId)).map { it.text }
    val changes = before.fill().zip(fill()).filter { it.first.isNotBlank() }.toMap()
    val dates = listOfNotNull(before.booking(contract.bookingId)?.date?.asLongDate()?.let { it to booking(contract.bookingId)!!.date.asLongDate() }).toMap()
    if (changes.all { (old, new) -> old == new } && dates.all { (old, new) -> old == new }) return null
    // A whole line is tried before a date inside it, so a payment date that isn't moving is left alone.
    val either = Regex((changes.keys.map { "^${Regex.escape(it)}$" } + dates.keys.map { "\\b${Regex.escape(it)}\\b" }).joinToString("|"), RegexOption.MULTILINE)
    val clauses = clausesOf(contract.clauses).map { clause -> clause.copy(text = either.replace(clause.text) { changes[it.value] ?: dates[it.value] ?: it.value }) }.stored()
    return contract.copy(clauses = clauses).takeIf { it.clauses != contract.clauses }
}

private val LONG_DATE = Regex("\\b\\d{1,2} \\p{L}+ \\d{4}\\b")

/** Whether the booking is on a day that its contract doesn't mention, though it mentions others. Only for bookings still to come. */
fun HarpyData.missesDate(contract: Contract, today: Long): Boolean {
    val booking = booking(contract.bookingId) ?: return false
    if (contract.status == ContractStatus.CANCELLED || booking.status == BookingStatus.CANCELLED || booking.date < today) return false
    if (wordingFor(contract.kind).none { Detail.DATE.token in it.text.lowercase() }) return false
    val dates = clausesOf(contract.clauses).flatMap { clause -> LONG_DATE.findAll(clause.text).map { it.value } }
    return dates.isNotEmpty() && booking.date.asLongDate() !in dates
}

/** What is on file for a booking, for a one-line summary. The newest that wasn't cancelled counts. */
fun HarpyData.contractFor(bookingId: Long): Contract? = contractsFor(bookingId).filter { it.status != ContractStatus.CANCELLED }.maxByOrNull { it.id }

/** Records both signatures and confirms the booking. Does nothing if the contract was signed already. */
suspend fun HarpyDb.signContract(signed: Contract) = withTransaction {
    val now = load()
    if (now.contract(signed.id)?.status != ContractStatus.DRAFT) return@withTransaction
    contracts().save(signed.copy(status = ContractStatus.SIGNED))
    now.booking(signed.bookingId)?.takeIf { it.status == BookingStatus.ENQUIRY }?.let { bookings().save(it.copy(status = BookingStatus.CONFIRMED)) }
}

fun Contract.signedText(): String {
    val day = signedDate ?: return ""
    return if (signature.isEmpty()) "Signed on paper, ${day.asLongDate()}" else "Signed on screen, ${day.asLongDate()} at ${signedMinute.asTime()}"
}

fun HarpyData.paperFor(contract: Contract): Paper {
    val client = client(contract.clientId)
    val signed = contract.status != ContractStatus.DRAFT && contract.signedDate != null
    val date = if (signed) contract.signedText().replaceFirst(", ", "\n") else "Date:"
    return Paper(
        title = contract.kind.label + if (contract.status == ContractStatus.CANCELLED) " (cancelled)" else "",
        number = "",
        brand = paperBrand(),
        facts = listOf(PaperFact("Date", contract.date.asLongDate())),
        client = client.addressLines(),
        occasion = booking(contract.bookingId)?.occasion().orEmpty(),
        sections = clausesOf(contract.clauses).mapIndexed { i, clause -> PaperSection("${i + 1}. ${clause.heading}".trim(), clause.text) },
        signatures = listOf(
            PaperSignature("Client", contract.signerName.ifBlank { if (signed) client?.name.orEmpty() else "" }, Signature.decode(contract.signature), date),
            PaperSignature("Harpist", contract.harpistName, Signature.decode(contract.harpistSignature), if (contract.harpistSignature.isEmpty() && !signed) "Date:" else date),
        ),
    )
}

fun HarpyData.coverMessage(contract: Contract): String {
    val about = booking(contract.bookingId).forWhat()
    val body = if (contract.status == ContractStatus.SIGNED) "Thank you for signing. Here is your copy of our agreement$about."
    else "Here is our agreement$about. Please read it and let me know if you have any questions. If you're happy with it, sign it and send me a copy, or we can sign it together when we meet."
    return greeting(client(contract.clientId)) + "\n\n" + body + "\n\n" + signOff()
}
