package app.harpy.feature.invoices

import androidx.room.withTransaction
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.InvoiceLine
import app.harpy.data.ServicePackage
import app.harpy.data.Settings
import app.harpy.data.ownWords
import app.harpy.domain.AmountDue
import app.harpy.domain.FinancialYear
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asKm
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.drivenKmTenths
import app.harpy.domain.isActive
import app.harpy.domain.toDate
import app.harpy.domain.totalCents
import app.harpy.feature.clients.nameAndBusiness
import kotlinx.serialization.Serializable
import java.time.YearMonth

/*
 * The thinking behind quotes and invoices, with no screens in it. Totals, GST and payment status
 * come from domain/Invoicing.kt.
 */

private const val QUOTE_DAYS = 30L

/** Whether a booking that was played still has nothing to charge for it. Lessons don't count, because [lessonsToBill] looks after them. */
fun HarpyData.needsInvoice(booking: Booking): Boolean = booking.type != BookingType.LESSON && isUnbilled(booking)

enum class LineKind { ITEM, TRAVEL, DISCOUNT }

/** One line while it is being edited. [cents] is what was typed, so a discount is positive here. */
@Serializable
data class LineForm(
    val key: Long,
    val kind: LineKind = LineKind.ITEM,
    val description: String = "",
    val quantity: Int = 1,
    val cents: Long = 0,
    /** The [lineName] of the bookings this line charges for. Empty when it wasn't made from bookings. */
    val group: String = "",
) {
    val isBlank: Boolean get() = cents == 0L && (description.isBlank() || kind == LineKind.DISCOUNT)
    val totalCents: Long get() = if (kind == LineKind.DISCOUNT) -cents else quantity * cents
}

/** A quote or invoice while it is being edited. */
@Serializable
data class InvoiceForm(
    val invoice: Invoice,
    val lines: List<LineForm>,
    val asksDeposit: Boolean = invoice.depositCents > 0,
    /** The bookings it charges for, when they were chosen together. [Invoice.bookingId] is then empty. */
    val covers: List<Long> = emptyList(),
    /** The share of the total that was tapped for the deposit, or 0 for an amount that was typed. */
    val depositPercent: Int = 0,
    /** Counts each deposit that wasn't typed, as its field keeps its own text and has to start again. */
    val depositsFilled: Int = 0,
    /** The highest key given out. A key is never used again, because number fields keep their own text for as long as their key stays. */
    private val lastKey: Long = lines.maxOfOrNull { it.key } ?: 0,
) {
    val isQuote: Boolean get() = invoice.kind == DocumentKind.QUOTE
    val totalCents: Long get() = lines.sumOf { it.totalCents }

    fun edit(change: Invoice.() -> Invoice): InvoiceForm = copy(invoice = invoice.change())

    /** Puts a price list item on. When Harpy has already made a line for the bookings and only the price is missing, it goes there. */
    fun add(item: ServicePackage): InvoiceForm {
        val line = packageLine(item)
        // An untouched first line is only a starting point, so this takes its place.
        val unpriced = lines.singleOrNull { it.group.isNotEmpty() && it.cents == 0L } ?: return copy(lines = lines.filterNot { it.kind == LineKind.ITEM && it.isBlank }).add(line)
        return copy(lines = lines - unpriced).add(unpriced.copy(description = unpriced.description + "\n" + line.description, cents = line.cents))
    }

    fun editLine(key: Long, change: LineForm.() -> LineForm): InvoiceForm = copy(lines = lines.map { if (it.key == key) it.change() else it })

    /** Writes a line again where it is, with a new key so that its fields show what it says now. */
    fun rewriteLine(key: Long, change: LineForm.() -> LineForm): InvoiceForm = editLine(key) { change().copy(key = lastKey + 1) }.copy(lastKey = lastKey + 1)

    /** Travel stays under what was played, and discounts stay last. */
    fun add(line: LineForm): InvoiceForm {
        val keyed = line.copy(key = lastKey + 1)
        val at = lines.indexOfFirst { it.kind > line.kind }.let { if (it < 0) lines.size else it }
        return copy(lines = lines.take(at) + keyed + lines.drop(at), lastKey = keyed.key)
    }

    /** Asks for [percent] of the total. Without one, a share that was tapped before follows the lines as they change. */
    fun withDepositShare(percent: Int = depositPercent): InvoiceForm {
        val cents = percentOf(totalCents, percent)
        if (percent == 0 || percent == depositPercent && cents == invoice.depositCents) return this
        return copy(depositPercent = percent, depositsFilled = depositsFilled + 1).edit { copy(depositCents = cents) }
    }

    /** What to store, once [problems] is empty. */
    fun savedInvoice(): Invoice = invoice.copy(
        number = invoice.number.trim(),
        depositCents = if (asksDeposit) invoice.depositCents else 0,
        depositDueDate = if (asksDeposit && !isQuote) invoice.depositDueDate else null,
        notes = invoice.notes.trim(),
        otherCallsName = ownWords(invoice.otherCalls > 0, invoice.otherCallsName),
    )

    fun savedLines(): List<InvoiceLine> = lines.filterNot { it.isBlank }.map {
        InvoiceLine(description = it.description.trim(), quantity = it.quantity, unitCents = if (it.kind == LineKind.DISCOUNT) -it.cents else it.cents)
    }
}

data class FormProblems(
    val client: String = "",
    val lines: Map<Long, String> = emptyMap(),
    val total: String = "",
    val dueDate: String = "",
    val deposit: String = "",
    val depositDate: String = "",
    val number: String = "",
) {
    /** The first thing to fix, reading down the form. Null when it can be saved. */
    val first: String? get() = (listOf(client) + lines.values + listOf(total, number, dueDate, deposit, depositDate)).firstOrNull { it.isNotBlank() }
}

/** [number] is what [numberProblem] says. */
fun InvoiceForm.problems(number: String = ""): FormProblems {
    val filled = lines.filterNot { it.isBlank }
    val deposit = invoice.depositDueDate
    return FormProblems(
        client = if (invoice.clientId == 0L) "Choose a client" else "",
        lines = filled.mapNotNull {
            when {
                it.description.isBlank() -> it.key to "Say what this is for"
                // Harpy put this line here, so one without a price is easy to miss.
                it.group.isNotEmpty() && it.cents == 0L -> it.key to "Add the price"
                else -> null
            }
        }.toMap(),
        total = when {
            filled.isEmpty() -> "Add at least one item"
            totalCents <= 0 -> "The total has to be more than $0"
            else -> ""
        },
        dueDate = when {
            invoice.dueDate >= invoice.issueDate -> ""
            isQuote -> "A quote can't end before its date"
            else -> "Payment can't be due before the invoice date"
        },
        deposit = when {
            !asksDeposit -> ""
            invoice.depositCents <= 0 -> "Enter the deposit, or turn it off"
            totalCents > 0 && invoice.depositCents >= totalCents -> "The deposit has to be less than the total"
            else -> ""
        },
        depositDate = when {
            !asksDeposit || isQuote || deposit == null -> ""
            deposit < invoice.issueDate -> "The deposit can't be due before the invoice date"
            deposit >= invoice.dueDate -> "The deposit has to be due before the balance"
            else -> ""
        },
        number = number,
    )
}

/**
 * What's wrong with the number that was typed, or blank. A new one can go without, as Harpy gives it
 * the next. One sent before the harpist had Harpy keeps the number that the client knows.
 */
fun HarpyData.numberProblem(form: InvoiceForm): String {
    val number = form.invoice.number.trim()
    val other = invoices.firstOrNull { it.id != form.invoice.id && it.number.equals(number, ignoreCase = true) }
    return when {
        number.isEmpty() -> if (form.invoice.id == 0L) "" else "Enter the number"
        other != null -> "${other.number} is already used" + client(other.clientId)?.name.orEmpty().let { if (it.isBlank()) "" else " for $it" }
        else -> ""
    }
}

/** The day that a deposit holds, and that the rest is due by. With several bookings it is the first one going ahead. */
private fun List<Booking>.firstDay(): Long? = filter { it.isActive }.minOfOrNull { it.date }

/** [balance] is when everything has to be paid; [deposit] always falls before it. */
data class DueDates(val balance: Long, val deposit: Long?)

/**
 * Without a deposit, payment is due after the usual number of days. With one, the deposit is due
 * then and the balance on the day of the booking, or the deposit is due at once if the booking is
 * too soon for that.
 */
fun dueDates(issued: Long, termDays: Int, bookingDate: Long?, hasDeposit: Boolean): DueDates {
    val usual = issued + termDays
    if (!hasDeposit) return DueDates(usual, null)
    val balance = when {
        bookingDate != null && bookingDate > issued -> bookingDate
        usual > issued -> usual
        else -> issued + 14
    }
    return DueDates(balance, if (usual < balance) usual else issued)
}

internal fun quoteEnds(issued: Long, bookingDate: Long?): Long =
    if (bookingDate != null && bookingDate > issued) minOf(issued + QUOTE_DAYS, bookingDate) else issued + QUOTE_DAYS

fun travelCents(kmTenths: Long, centsPerKm: Long): Long = (kmTenths * centsPerKm + 5) / 10

fun travelLine(kmTenths: Long, centsPerKm: Long): LineForm =
    LineForm(0, LineKind.TRAVEL, "Travel, ${kmTenths.asKm()}", cents = travelCents(kmTenths, centsPerKm))

/**
 * The travel fee for another distance, at the rate this document already has. Null when it doesn't
 * charge for [from], because then the fee is the harpist's own, or there isn't one.
 */
fun InvoiceForm.withTravel(from: Long, to: Long): InvoiceForm? {
    if (from <= 0 || from == to) return null
    fun rateOf(line: LineForm) = (line.cents * 10 + from / 2) / from
    val line = lines.firstOrNull { it.copy(key = 0) == travelLine(from, rateOf(it)) } ?: return null
    return if (to > 0) editLine(line.key) { travelLine(to, rateOf(line)).copy(key = key) } else copy(lines = lines - line).takeIf { it.lines.isNotEmpty() }
}

fun packageLine(item: ServicePackage): LineForm =
    LineForm(0, description = listOf(item.name, item.description).filter { it.isNotBlank() }.joinToString("\n"), cents = item.priceCents)

/** The shares of the total to offer as a deposit. */
internal val DEPOSIT_PERCENTS = listOf(20, 25, 30, 50)

fun percentOf(cents: Long, percent: Int): Long = Math.floorDiv(cents * percent + 50, 100L)

private fun incomeTypeOf(booking: Booking?): IncomeType = if (booking?.type == BookingType.LESSON) IncomeType.LESSONS else IncomeType.EVENTS

/** What this client pays for when an invoice isn't for one booking, such as a month of lessons. */
fun HarpyData.usualIncome(clientId: Long?): IncomeType {
    if (clientId == null) return IncomeType.EVENTS
    val theirs = bookingsBilledTo(clientId).filter { it.status != BookingStatus.CANCELLED }
    val onlyLessons = if (theirs.isEmpty()) studentsOf(clientId).isNotEmpty() else theirs.all { it.type == BookingType.LESSON }
    return if (onlyLessons) IncomeType.LESSONS else IncomeType.EVENTS
}

/**
 * Makes it out to someone else. It stays on its booking, because a planner, a venue or a plan manager can pay
 * for one that somebody else made. Without a booking the kind of income follows, unless the harpist chose it.
 */
fun HarpyData.withClient(form: InvoiceForm, clientId: Long): InvoiceForm {
    val untouched = form.invoice.bookingId == null && form.covers.isEmpty() && form.invoice.incomeType == usualIncome(form.invoice.clientId.takeIf { it != 0L })
    return form.edit { copy(clientId = clientId, incomeType = if (untouched) usualIncome(clientId) else incomeType) }
}

/**
 * Says so when what is being written, such as an "invoice", goes to someone who didn't book it, or an invoice goes to
 * whoever did though the booking says that somebody else gets it, because either can also be a slip.
 */
fun HarpyData.goesToAnother(bookings: List<Booking>, clientId: Long, what: String): String {
    val name = client(clientId)?.name?.trim().orEmpty()
    val bookers = bookings.mapNotNull { bookerOf(it, clientId)?.name?.trim() }.distinct()
    val payers = if (what == "invoice") bookings.filter { it.isPaidByAnother && it.payerId != clientId }.mapNotNull { client(it.payerId)?.name?.trim()?.ifEmpty { null } }.distinct() else emptyList()
    return when {
        name.isEmpty() -> ""
        bookers.isNotEmpty() -> "Booked by ${bookers.asSentence()}. The $what goes to $name."
        payers.isNotEmpty() -> "On ${if (bookings.size == 1) "this booking" else "these bookings"}, you chose ${payers.asSentence()} to get the invoice."
        else -> ""
    }
}

/** Who else's bookings this client has been invoiced for, such as a plan manager who has paid for a student's lessons before. Bookings that say so themselves are the client's own to pay. */
internal fun HarpyData.paysFor(clientId: Long): List<Long> = invoices
    .filter { it.clientId == clientId && it.kind == DocumentKind.INVOICE && it.status != DocumentStatus.VOID }
    .flatMap { bookingsOn(it.id) }.mapNotNull { it.payerId }.distinct() - clientId

/** Who it goes to once it is for [bookings]: whoever booked gets a quote, and whoever pays gets an invoice. Anyone chosen already stays, unless a new invoice was going to whoever booked them. */
internal fun InvoiceForm.clientFor(bookings: List<Booking>): Long {
    val theirs = bookings.mapNotNull { if (isQuote) it.contactId else it.payerId }.distinct()
    return when {
        invoice.clientId == 0L -> theirs.firstOrNull() ?: 0
        !isQuote && invoice.id == 0L && bookings.all { it.clientId == invoice.clientId } -> theirs.singleOrNull() ?: invoice.clientId
        else -> invoice.clientId
    }
}

private fun HarpyData.travelLineFor(booking: Booking?): LineForm? = travelLineFor(booking?.returnKmTenths ?: 0)

internal fun HarpyData.travelLineFor(kmTenths: Long): LineForm? =
    if (kmTenths > 0 && settings.travelFeeCentsPerKm > 0) travelLine(kmTenths, settings.travelFeeCentsPerKm) else null

/** How far an invoice for several bookings says it is. One written before Harpy knew that a drive can do for two goes on counting each. */
internal val WAYS_TO_COUNT_KM: List<(List<Booking>) -> Long> = listOf({ it.drivenKmTenths() }, { all -> all.sumOf { it.returnKmTenths } })

/** [toBill] starts it with whatever this client has had and not been invoiced for. */
fun HarpyData.newInvoiceForm(quote: Boolean, bookingId: Long?, clientId: Long?, today: Long, toBill: Boolean = false): InvoiceForm {
    val booking = booking(bookingId)
    val blank = InvoiceForm(
        Invoice(
            kind = if (quote) DocumentKind.QUOTE else DocumentKind.INVOICE,
            clientId = booking?.let { if (quote) it.contactId else it.payerId } ?: client(clientId)?.id ?: 0,
            issueDate = today,
            dueDate = if (quote) quoteEnds(today, null) else dueDates(today, settings.paymentTermDays, null, false).balance,
            includesGst = settings.gstRegistered,
            incomeType = usualIncome(client(clientId)?.id),
        ),
        // With nothing on the price list, the only way to start is to type an item.
        lines = if (packages.isEmpty()) listOf(LineForm(1)) else emptyList(),
    )
    val several = if (toBill && clientId != null) toBillNow(clientId, today).ifEmpty { paysFor(clientId).flatMap { toBillNow(it, today) } } else emptyList()
    return when {
        several.isNotEmpty() -> withBookings(blank, several)
        booking == null -> blank
        quote -> toQuote(booking, today).let { if (it.isEmpty()) withBooking(blank, booking) else withBookings(blank, it) }
        // A lesson says all that its line needs, and more of them can join it.
        booking.type == BookingType.LESSON -> withBookings(blank, listOf(booking))
        else -> withBooking(blank, booking)
    }
}

fun HarpyData.invoiceFormFor(invoice: Invoice): InvoiceForm {
    val lines = linesOf(invoice.id).mapIndexed { i, line ->
        LineForm(
            key = i + 1L,
            kind = when {
                line.unitCents < 0 -> LineKind.DISCOUNT
                line.description.startsWith("Travel") -> LineKind.TRAVEL
                else -> LineKind.ITEM
            },
            description = line.description,
            quantity = if (line.unitCents < 0) 1 else line.quantity,
            cents = if (line.unitCents < 0) -line.unitCents * line.quantity else line.unitCents,
        )
    }
    val covers = bookingsOn(invoice.id).map { it.id }
    // An invoice from before Harpy could cover several lessons is for the one it was made from, and more can join it.
    val lesson = booking(invoice.bookingId)?.takeIf { it.type == BookingType.LESSON }
    val form = if (lesson == null) InvoiceForm(invoice, lines, covers = covers) else InvoiceForm(invoice.copy(bookingId = null), lines, covers = covers + lesson.id)
    // A deposit that's been paid, or partly, stays as it was asked for.
    val share = DEPOSIT_PERCENTS.firstOrNull { form.asksDeposit && paymentsOf(invoice.id).isEmpty() && percentOf(form.totalCents, it) == invoice.depositCents }
    return markCovered(form.copy(depositPercent = share ?: 0))
}

/** The fee that was typed on the booking, for playing. */
private fun HarpyData.feeLineFor(booking: Booking?): LineForm? = booking?.feeCents?.let { LineForm(0, description = lineName(booking), cents = it) }

/** Links the form to [booking], swapping its fee and the travel unless the harpist has changed them. */
fun HarpyData.withBooking(form: InvoiceForm, booking: Booking?): InvoiceForm {
    val before = booking(form.invoice.bookingId)
    val ours = listOfNotNull(travelLineFor(before), feeLineFor(before))
    val fee = feeLineFor(booking)
    val kept = form.lines.filterNot { it.copy(key = 0) in ours }.let { lines ->
        // An untouched first line is only a starting point.
        if (fee == null) lines else lines.filterNot { it.kind == LineKind.ITEM && it.isBlank }
    }
    val linked = form.copy(lines = kept).let { if (fee == null || kept.any { line -> line.kind == LineKind.ITEM }) it else it.add(fee) }.edit {
        copy(
            bookingId = booking?.id,
            clientId = if (booking != null && booking.id != bookingId) form.clientFor(listOf(booking)) else clientId,
            incomeType = if (booking == null) incomeType else incomeTypeOf(booking),
        )
    }
    val travel = travelLineFor(booking)
    val withTravel = if (travel == null || kept.any { it.kind == LineKind.TRAVEL }) linked else linked.add(travel)
    return when {
        // The dates of something already saved are the harpist's own choice.
        form.invoice.id != 0L -> withTravel
        form.isQuote -> withTravel.edit { copy(dueDate = quoteEnds(issueDate, booking?.date)) }
        form.asksDeposit -> withDeposit(withTravel, true)
        else -> withTravel
    }
}

fun HarpyData.withDeposit(form: InvoiceForm, wanted: Boolean): InvoiceForm {
    if (form.isQuote) return form.copy(asksDeposit = wanted)
    val dates = usualDates(form.copy(asksDeposit = wanted))
    return form.copy(asksDeposit = wanted).edit { copy(dueDate = dates.balance, depositDueDate = dates.deposit) }
}

/** When [form] would be due if nobody had chosen the dates. */
private fun HarpyData.usualDates(form: InvoiceForm): DueDates {
    val first = (listOf(form.invoice.bookingId) + form.covers).mapNotNull(::booking).firstDay()
    return if (form.isQuote) DueDates(quoteEnds(form.invoice.issueDate, first), form.invoice.depositDueDate)
    else dueDates(form.invoice.issueDate, settings.paymentTermDays, first, form.asksDeposit)
}

/** Dates it [day]. On a new one, the dates that Harpy filled in follow, and any that the harpist chose stay. */
fun HarpyData.withIssueDate(form: InvoiceForm, day: Long): InvoiceForm {
    val dated = form.edit { copy(issueDate = day) }
    // The dates of something already saved are the harpist's own choice.
    if (form.invoice.id != 0L) return dated
    val before = usualDates(form)
    val after = usualDates(dated)
    return dated.edit {
        copy(
            dueDate = if (dueDate == before.balance) after.balance else dueDate,
            depositDueDate = if (depositDueDate == before.deposit) after.deposit else depositDueDate,
        )
    }
}

data class NewDocument(val invoice: Invoice, val lines: List<InvoiceLine>)

/**
 * The invoice for an accepted quote, dated today. GST follows the settings now, as this is a new
 * document. It can be for only [some] of the quote's bookings.
 */
fun HarpyData.invoiceFromQuote(quote: Invoice, today: Long, some: List<Booking>? = null): NewDocument {
    fun Invoice.asInvoice() = copy(kind = DocumentKind.INVOICE, quoteId = id, clientId = payerIdFor(quote, some ?: bookingsFor(quote)))
    val form = some?.let { onlyFor(quote, it) } ?: return copyOf(quote.asInvoice(), today, bookingsFor(quote).firstDay())
    return copyOf(form.savedInvoice().asInvoice(), today, some.firstDay()).copy(lines = form.savedLines())
}

/** Who gets the invoice for a quote: whoever pays for what it's for, when the quote went to whoever booked that. */
private fun payerIdFor(quote: Invoice, bookings: List<Booking>): Long =
    if (bookings.any { it.clientId != quote.clientId }) quote.clientId else bookings.mapNotNull { it.payerId }.distinct().singleOrNull() ?: quote.clientId

/** Who the invoice will be made out to once this quote is accepted. */
fun HarpyData.payerFor(quote: Invoice): Client? = client(payerIdFor(quote, stillOn(quote).ifEmpty { bookingsFor(quote) }))

/** The bookings that an accepted quote is still for. Since it went out, some may have been cancelled or put on an invoice of their own. */
private fun HarpyData.stillOn(quote: Invoice): List<Booking> = bookingsOn(quote.id).let { covered -> covered.filter { isOpen(it) }.ifEmpty { covered } }

/**
 * An invoice or quote for several bookings, once it is only for [some] of them. A deposit that nobody
 * has paid keeps its share of the total, and a balance due on the first day goes to the first one left.
 */
fun HarpyData.onlyFor(document: Invoice, some: List<Booking>): InvoiceForm {
    val form = withBookings(invoiceFormFor(document), some)
    val before = linesOf(document.id).totalCents()
    val share = if (before <= 0) 0 else (document.depositCents * maxOf(form.totalCents, 0) * 2 + before) / (before * 2)
    val deposit = if (paymentsOf(document.id).isEmpty()) share else document.depositCents
    val firstDay = some.firstDay()
    val dueOnTheDay = document.kind == DocumentKind.INVOICE && document.dueDate == bookingsOn(document.id).minOfOrNull { it.date }
    return form.copy(asksDeposit = deposit > 0).edit { copy(depositCents = deposit, dueDate = if (dueOnTheDay && firstDay != null) firstDay else dueDate) }
}

/** The same client and items again, for a repeat performance or another month of lessons. */
fun HarpyData.repeatOf(invoice: Invoice, today: Long): NewDocument = copyOf(invoice.copy(bookingId = null, quoteId = null), today, null)

private fun HarpyData.copyOf(source: Invoice, today: Long, bookingDate: Long?): NewDocument {
    val isQuote = source.kind == DocumentKind.QUOTE
    val dates = dueDates(today, settings.paymentTermDays, bookingDate, source.depositCents > 0)
    val copy = source.copy(
        id = 0, number = "", status = DocumentStatus.DRAFT, issueDate = today,
        dueDate = if (isQuote) quoteEnds(today, bookingDate) else dates.balance,
        depositDueDate = if (isQuote) null else dates.deposit,
        includesGst = settings.gstRegistered,
    )
    // The lines still belong to the document being copied, whose id the changed source keeps.
    return NewDocument(copy, linesOf(source.id))
}

fun HarpyData.invoiceMadeFrom(quote: Invoice): Invoice? = invoices.firstOrNull { it.quoteId == quote.id }

/** Marks the quote accepted, confirms what it is for and drafts the invoice. Doing it twice gives the same invoice. */
suspend fun HarpyDb.acceptQuote(quoteId: Long, today: Long): Long = withTransaction {
    val now = load()
    val quote = checkNotNull(now.invoice(quoteId))
    now.invoiceMadeFrom(quote)?.let { return@withTransaction it.id }
    invoices().update(quote.copy(status = DocumentStatus.ACCEPTED))
    now.bookingsFor(quote).filter { it.status == BookingStatus.ENQUIRY }.forEach { bookings().save(it.copy(status = BookingStatus.CONFIRMED)) }
    val on = now.stillOn(quote)
    val (invoice, lines) = now.invoiceFromQuote(quote, today, some = on.takeIf { it.size < now.bookingsOn(quoteId).size })
    invoices().save(invoice, lines, on.map { it.id })
}

/** Details from Settings that a client will expect to see, for a warning before sending. */
fun missingDetails(settings: Settings, invoice: Invoice): List<String> = listOfNotNull(
    "business name".takeIf { settings.businessName.isBlank() },
    "ABN".takeIf { settings.abn.isBlank() },
    "bank details".takeIf { settings.paymentDetails.isBlank() && invoice.kind == DocumentKind.INVOICE },
)

/** "business name, ABN and bank details" */
fun List<String>.asSentence(): String = if (size < 2) joinToString() else dropLast(1).joinToString() + " and " + last()

/** "Due tomorrow", "6 days late". */
fun AmountDue.whenText(today: Long): String = when (val days = date - today) {
    0L -> "Due today"
    1L -> "Due tomorrow"
    -1L -> "1 day late"
    in 2L..14L -> "Due in $days days"
    else -> if (days < 0) "${-days} days late" else "Due ${date.asShortDate(today)}"
}

/** "$300.00 deposit due tomorrow", or just "Due tomorrow" when that is the whole amount. */
fun InvoiceSummary.nextText(today: Long): String {
    val due = nextDue ?: return ""
    val part = if (due.isDeposit) "deposit" else if (paidCents > 0) "balance" else return due.whenText(today)
    return "${due.cents.asMoney()} $part ${due.whenText(today).replaceFirstChar { it.lowercase() }}"
}

/** A polite message to the client about money that is due. */
fun HarpyData.reminderMessage(summary: InvoiceSummary, today: Long): String {
    val due = summary.nextDue ?: return ""
    val what = if (due.isDeposit) "deposit of ${due.cents.asMoney()}" else if (summary.paidCents > 0) "balance of ${due.cents.asMoney()}" else due.cents.asMoney()
    val verb = when { due.date < today -> "was due on"; due.date == today -> "is due today,"; else -> "is due on" }
    return listOf(
        greeting(client(summary.invoice.clientId)),
        "This is a friendly reminder that ${if (due.isDeposit || summary.paidCents > 0) "the " else ""}$what for invoice ${summary.invoice.number} $verb ${due.date.asLongDate()}.",
        settings.paymentDetails.trim().let { if (it.isEmpty()) "" else "You can pay to:\n$it\nReference: ${summary.invoice.number}" },
        "If you've already paid, please ignore this message. Thank you.",
    ).filter { it.isNotBlank() }.joinToString("\n\n")
}

/** What came in during one month, less refunds. */
data class MonthReceived(val month: YearMonth, val cents: Long)

/** All twelve months of [year], July first, including those still to come. */
fun HarpyData.receivedByMonth(year: FinancialYear): List<MonthReceived> {
    val byMonth = (payments.map { it.date to it.amountCents } + otherIncome.map { it.date to it.amountCents }).filter { it.first in year }.groupBy({ YearMonth.from(it.first.toDate()) }, { it.second })
    val july = YearMonth.from(year.firstDay.toDate())
    return (0L..11).map { july.plusMonths(it) }.map { month -> MonthReceived(month, byMonth[month].orEmpty().sum()) }
}

/** Finds documents by client, number, occasion or amount. */
fun HarpyData.matches(summary: InvoiceSummary, search: String): Boolean {
    val text = searchText(summary)
    return search.split(' ').all { text.contains(it.trim(), ignoreCase = true) }
}

/** Everything about a quote or invoice that someone might search for. */
internal fun HarpyData.searchText(summary: InvoiceSummary): String {
    val invoice = summary.invoice
    return listOf(
        client(invoice.clientId)?.nameAndBusiness, invoice.number, bookingsFor(invoice).joinToString(" ") { "${titleOf(it)} ${it.venue}" },
        summary.totalCents.asMoney(), summary.totalCents.asMoney().replace(",", ""), summary.state.label,
    ).joinToString(" ")
}
