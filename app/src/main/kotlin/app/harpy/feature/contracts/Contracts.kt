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
import app.harpy.domain.isActive
import app.harpy.domain.summarise
import app.harpy.domain.timeBlock
import app.harpy.feature.clients.addressLines
import app.harpy.feature.clients.allBookingsOf
import app.harpy.feature.clients.madeOutTo
import app.harpy.feature.invoices.asDates
import app.harpy.feature.invoices.bookingCount
import app.harpy.feature.invoices.forWhat
import app.harpy.feature.invoices.greeting
import app.harpy.feature.invoices.kindOfEvent
import app.harpy.feature.invoices.occasionFor
import app.harpy.feature.invoices.whose
import app.harpy.feature.paper.Paper
import app.harpy.feature.paper.PaperFact
import app.harpy.feature.paper.PaperSection
import app.harpy.feature.paper.PaperSignature
import app.harpy.feature.paper.Signature
import app.harpy.feature.paper.paperBrand
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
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
    val together = booking?.let(::agreedWith).orEmpty()
    /** Left blank when the days differ, because one time can't be right for all of them. */
    fun same(detail: (Booking) -> String): String = together.map(detail).distinct().singleOrNull().orEmpty()
    val values = Detail.entries.associate { detail ->
        detail.token to when (detail) {
            Detail.BUSINESS -> settings.businessName.trim()
            Detail.CLIENT -> client(clientId)?.madeOutTo.orEmpty()
            Detail.EVENT -> booking?.kindOfEvent().orEmpty()
            Detail.DATE -> together.map { it.date }.asDates()
            Detail.START -> same { it.startMinute.asTime() }
            Detail.FINISH -> same { it.endMinute.asTime() }
            Detail.ARRIVAL -> same { it.timeBlock().arrive.blockTime() }
            Detail.VENUE -> same { listOf(it.venue, it.address).filter(String::isNotBlank).joinToString(", ") { part -> part.trim() } }
            Detail.PAYMENT -> paymentText(booking?.let { priceFor(it, clientId) }, booking?.feeCents, together.size)
        }.ifEmpty { BLANK }
    }
    val token = Regex("\\[[^\\[\\]]+]")
    return wording.map { clause -> clause.copy(text = token.replace(clause.text) { values[it.value.lowercase()] ?: it.value }) }
}

/**
 * The invoice for the booking, or its quote if there is no invoice yet. Without one of its own, an event
 * goes by the one that covers the most others with it, such as a quote for a month of evenings. Lessons
 * don't, because their agreement goes on after the ones that are paid for.
 */
private fun HarpyData.priceFor(booking: Booking, clientId: Long): Invoice? {
    // Whoever booked can agree to a price that somebody else pays.
    val both = listOf(booking.contactId, booking.payerId)
    val (shared, own) = invoicesCovering(booking.id)
        .filter { (it.clientId == clientId || clientId in both && it.clientId in both) && it.status != DocumentStatus.VOID && it.status != DocumentStatus.DECLINED }
        .partition { bookingsOn(it.id).size > 1 }
    val newest = compareBy<Invoice>({ it.kind == DocumentKind.INVOICE }, { it.id })
    return own.maxWithOrNull(newest) ?: shared.takeIf { booking.type != BookingType.LESSON }?.maxWithOrNull(compareBy<Invoice> { bookingsOn(it.id).count { other -> other.isActive } }.then(newest))
}

/** The bookings that one agreement is for: this one, and any others with the same price that are going ahead. */
internal fun HarpyData.agreedWith(booking: Booking): List<Booking> {
    val price = booking.contactId?.let { priceFor(booking, it) }
    // Whoever pays can be paying for what other people booked as well.
    val shared = price?.let { bookingsOn(it.id) }.orEmpty().filter { price?.clientId == booking.contactId || it.contactId == booking.contactId }
    return (listOf(booking) + shared.filter { it.isActive && it.type != BookingType.LESSON }).distinctBy { it.id }.sortedBy { it.timeBlock().start }
}

/** The bookings that [contract] covers. Others agreed with its own only count while it gives their dates. */
fun HarpyData.bookingsUnder(contract: Contract): List<Booking> {
    val booking = booking(contract.bookingId) ?: return emptyList()
    val dates = datesIn(contract)
    return agreedWith(booking).filter { it.id == booking.id || it.date in dates }
}

/** Goes by the quote or invoice, or by the [agreed] fee on the booking until there is one. */
private fun HarpyData.paymentText(price: Invoice?, agreed: Long?, days: Int): String {
    if (price == null) return "The fee is ${agreed?.asMoney() ?: BLANK}, due by $BLANK."
    val total = summarise(price, price.issueDate).totalCents
    val fee = "The fee is ${total.asMoney()}${if (price.includesGst) ", including GST" else ""}"
    val dates = if (days > 1) "dates" else "date"
    val deposit = price.depositCents
    val depositDate = price.depositDueDate
    val isQuote = price.kind == DocumentKind.QUOTE
    return when {
        deposit > 0 && depositDate != null ->
            "$fee. A deposit of ${deposit.asMoney()} is due by ${depositDate.asLongDate()} to hold the $dates. The balance of ${(total - deposit).asMoney()} is due by ${price.dueDate.asLongDate()}."
        deposit > 0 -> "$fee. A deposit of ${deposit.asMoney()} holds the $dates. The balance of ${(total - deposit).asMoney()} is due by the date on the invoice."
        isQuote -> "$fee, due by the date on the invoice."
        else -> "$fee, due by ${price.dueDate.asLongDate()}."
    }
}

fun kindFor(booking: Booking?): ContractKind = if (booking?.type == BookingType.LESSON) ContractKind.LESSONS else ContractKind.PERFORMANCE

fun HarpyData.newContract(bookingId: Long?, clientId: Long?, today: Long): Contract {
    val booking = booking(bookingId)
    val client = booking?.contactId ?: client(clientId)?.id ?: 0
    return Contract(clientId = client, bookingId = booking?.id, kind = kindFor(booking), date = today).let { it.copy(clauses = draftClauses(it)) }
}

/** The usual wording for this contract's kind, filled in from its client and booking. */
fun HarpyData.draftClauses(contract: Contract): String = fillIn(wordingFor(contract.kind), contract.clientId, booking(contract.bookingId)).stored()

/**
 * [contract] with what Harpy filled in from [before] now filled in from these records, or null if that
 * changes nothing or it is signed. In lines the harpist has reworded, only the booking's date and the client's name change.
 * [was] is the booking it was written from, when that is another one, and [to] is the client it is for from now on.
 */
fun HarpyData.refilled(contract: Contract, before: HarpyData, was: Long? = contract.bookingId, to: Long = contract.clientId): Contract? {
    if (contract.status != ContractStatus.DRAFT) return null
    val lines = wordingFor(contract.kind).flatMap { it.text.lines() }.map { Clause(text = it) }
    fun HarpyData.fill(clientId: Long, bookingId: Long?) = fillIn(lines, clientId, booking(bookingId)).map { it.text }
    // The fee stays if whoever had the booking before is still the one paying it.
    val changes = before.fill(contract.clientId, was).zip(fill(to, contract.bookingId)).filter { (old, new) -> old.isNotBlank() && (to == contract.clientId || BLANK !in new) }.toMap()
    val date = before.booking(was)?.date?.asLongDate()?.let { it to booking(contract.bookingId)!!.date.asLongDate() }
    // A client who is only called May would be mistaken for the month. A business can have been added since this was written, so their own name counts too.
    val names = before.client(contract.clientId)?.takeIf { to != contract.clientId }?.run { listOf(madeOutTo, name.trim()) }.orEmpty().filter { it.isNotEmpty() && it !in MONTHS }
        .sortedByDescending { it.length }.map { it to client(to)!!.madeOutTo }
    val words = (listOfNotNull(date) + names).toMap()
    if ((changes + words).all { (old, new) -> old == new }) return contract.copy(clientId = to).takeIf { it != contract }
    // A whole line is tried before the words inside it, so a payment date that isn't moving is left alone.
    val either = Regex((changes.keys.map { "^${Regex.escape(it)}$" } + words.keys.map { "(?<!\\w)${Regex.escape(it)}(?!\\w)" }).joinToString("|"), RegexOption.MULTILINE)
    val clauses = clausesOf(contract.clauses).map { clause -> clause.copy(text = either.replace(clause.text) { changes[it.value] ?: words[it.value] ?: it.value }) }.stored()
    return contract.copy(clientId = to, clauses = clauses).takeIf { it != contract }
}

private val MONTHS = Month.entries.associateBy { it.getDisplayName(TextStyle.FULL, Locale.ENGLISH) }
private val DATES = Regex("\\b(\\d{1,2}(?:(?:, | and )\\d{1,2})*) (${MONTHS.keys.joinToString("|")})\\b(?: (\\d{4})\\b)?")

/** Every day that a contract gives, including the ones in "5, 12 and 19 March, 2 April 2027", where the year is only at the end. */
private fun datesIn(contract: Contract): Set<Long> = clausesOf(contract.clauses).flatMap { clause ->
    var year: Int? = null
    DATES.findAll(clause.text).toList().asReversed().flatMap { match ->
        val (days, month, own) = match.destructured
        year = own.toIntOrNull() ?: year
        Regex("\\d+").findAll(days).mapNotNull { day -> year?.let { runCatching { LocalDate.of(it, MONTHS.getValue(month), day.value.toInt()).toEpochDay() }.getOrNull() } }.toList()
    }
}.toSet()

/** Whether the booking is on a day that its contract doesn't mention, though it mentions others. Only for bookings still to come. */
fun HarpyData.missesDate(contract: Contract, today: Long): Boolean {
    val booking = booking(contract.bookingId) ?: return false
    if (contract.status == ContractStatus.CANCELLED || booking.status == BookingStatus.CANCELLED || booking.date < today) return false
    if (wordingFor(contract.kind).none { Detail.DATE.token in it.text.lowercase() }) return false
    val dates = datesIn(contract)
    return dates.isNotEmpty() && booking.date !in dates
}

/** Days still to come that an unsigned contract gives, though everything this client had on them is cancelled. */
fun HarpyData.cancelledDates(contract: Contract, today: Long): List<Long> = if (contract.status != ContractStatus.DRAFT) emptyList() else {
    datesIn(contract).filter { it >= today }.sorted().filter { day ->
        val theirs = allBookingsOf(contract.clientId).filter { it.date == day }
        theirs.isNotEmpty() && theirs.none { it.isActive }
    }
}

/** What is on file for a booking, for a one-line summary. The newest that wasn't cancelled counts, or one that covers it with others. */
fun HarpyData.contractFor(bookingId: Long): Contract? {
    fun newest(contracts: List<Contract>) = contracts.filter { it.status != ContractStatus.CANCELLED }.maxByOrNull { it.id }
    return newest(contractsFor(bookingId)) ?: newest(contractsCovering(bookingId))
}

/** Contracts that give this booking's date, whether they were written from it or from another agreed with it. */
internal fun HarpyData.contractsCovering(bookingId: Long): List<Contract> {
    val others = booking(bookingId)?.let(::agreedWith).orEmpty().flatMap { contractsFor(it.id) }
    return (contractsFor(bookingId) + others.filter { contract -> bookingsUnder(contract).any { it.id == bookingId } }).distinct()
}

/** Records both signatures and confirms what it is for. Does nothing if the contract was signed already. */
suspend fun HarpyDb.signContract(signed: Contract) = withTransaction {
    val now = load()
    if (now.contract(signed.id)?.status != ContractStatus.DRAFT) return@withTransaction
    contracts().save(signed.copy(status = ContractStatus.SIGNED))
    now.bookingsUnder(signed).filter { it.status == BookingStatus.ENQUIRY }.forEach { bookings().save(it.copy(status = BookingStatus.CONFIRMED)) }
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
        // The first part of the agreement gives the dates when there are several.
        occasion = occasionFor(bookingsUnder(contract).singleOrNull(), contract.clientId),
        sections = clausesOf(contract.clauses).mapIndexed { i, clause -> PaperSection("${i + 1}. ${clause.heading}".trim(), clause.text) },
        signatures = listOf(
            PaperSignature("Client", contract.signerName.ifBlank { if (signed) client?.name.orEmpty() else "" }, Signature.decode(contract.signature), date),
            PaperSignature("Harpist", contract.harpistName, Signature.decode(contract.harpistSignature), if (contract.harpistSignature.isEmpty() && !signed) "Date:" else date),
        ),
    )
}

fun HarpyData.coverMessage(contract: Contract): String {
    val about = bookingsUnder(contract).let { if (it.size > 1) " for ${bookingCount(it)}" else it.singleOrNull()?.run { forWhat(whose(this, contract.clientId)) }.orEmpty() }
    val body = if (contract.status == ContractStatus.SIGNED) "Thank you for signing. Here is your copy of our agreement$about."
    else "Here is our agreement$about. Please read it and let me know if you have any questions. If you're happy with it, sign it and send me a copy, or we can sign it together when we meet."
    return greeting(client(contract.clientId)) + "\n\n" + body
}
