package app.harpy.feature.invoices

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.Student
import app.harpy.domain.asDuration
import app.harpy.domain.asShortDate
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.bookings.runOf
import app.harpy.feature.homehours.minutes
import app.harpy.feature.paper.filled
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * One invoice or quote for several bookings, such as a month of lessons or a weekly residency. Bookings of
 * the same kind share a line with their dates on it, and the invoice remembers which ones it covers,
 * so that none is charged for twice or forgotten.
 */

/** Many lessons are billed by the month or the term, so Harpy doesn't ask before the oldest has waited this long. */
private const val LESSONS_WAIT_DAYS = 28L

/** With no lesson this soon, a run of them has probably finished, so there is nothing to wait for. */
private const val NEXT_LESSON_DAYS = 14L

/** Anything older was probably charged for before it was kept in Harpy. */
private const val LOOK_BACK_DAYS = 180L

/** A term ahead, for lessons that are paid for before they start. */
private const val LOOK_AHEAD_DAYS = 84L

/** A quote can be for a whole year of evenings. */
private const val QUOTE_AHEAD_DAYS = 370L

private val MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)

/** Nobody has been asked to pay for this booking yet, and somebody could be. */
fun HarpyData.isUnbilled(booking: Booking, exceptInvoice: Long = 0): Boolean = booking.status != BookingStatus.ENQUIRY && isOpen(booking, exceptInvoice)

/** Going ahead or might be, and not already on an invoice. */
internal fun HarpyData.isOpen(booking: Booking, exceptInvoice: Long = 0): Boolean = booking.isActive && !booking.noCharge &&
    invoicesCovering(booking.id).none { it.id != exceptInvoice && it.kind == DocumentKind.INVOICE && it.status != DocumentStatus.VOID }

/** What a quote to this client could be for, soonest first: anything still to come without an invoice, confirmed or not. */
fun HarpyData.quotable(clientId: Long, today: Long): List<Booking> = bookings
    .filter { it.clientId == clientId && it.date in today..today + QUOTE_AHEAD_DAYS && isOpen(it) }
    .sortedBy { it.timeBlock().start }

/** Which bookings a quote asked for on [booking] starts with. An enquiry about a run is about all of it. Nothing for a single event, which has its own way of being on a quote. */
internal fun HarpyData.toQuote(booking: Booking, today: Long): List<Booking> = when {
    booking.type != BookingType.LESSON && booking.seriesId == null -> emptyList()
    booking.status != BookingStatus.ENQUIRY -> listOf(booking)
    else -> bookings.runOf(booking).filter { it.id == booking.id || it.status == BookingStatus.ENQUIRY && it.clientId == booking.clientId && it.date >= today && isOpen(it) }
}

/**
 * What an invoice or a contract for this client could be about, latest first. [chosen] is what it is about already.
 * A client with no bookings may be paying for somebody else's, so they are offered every one.
 */
fun HarpyData.bookingsToChoose(clientId: Long, chosen: Long?): List<Booking> {
    val any = clientId == 0L || bookings.none { it.clientId == clientId && it.status != BookingStatus.CANCELLED }
    return bookings.filter { it.id == chosen || it.status != BookingStatus.CANCELLED && (any || it.clientId == null || it.clientId == clientId) }.sortedByDescending { it.date }
}

/**
 * What an invoice to this client could cover, oldest first. [invoiceId] is the one being edited, so
 * that its own bookings can stay on it.
 */
fun HarpyData.billable(clientId: Long, today: Long, invoiceId: Long = 0): List<Booking> = bookings
    .filter { it.clientId == clientId && it.date in today - LOOK_BACK_DAYS..today + LOOK_AHEAD_DAYS && isUnbilled(it, invoiceId) }
    .sortedBy { it.timeBlock().start }

/**
 * The last time this client was invoiced for lessons without saying which ones, as happened before
 * Harpy could keep track. Lessons up to then were probably on it.
 */
private fun HarpyData.lessonsPaidUpTo(clientId: Long): Long = invoices
    .filter { it.clientId == clientId && it.kind == DocumentKind.INVOICE && it.status != DocumentStatus.VOID && it.incomeType == IncomeType.LESSONS }
    .filter { it.bookingId == null && bookingsOn(it.id).isEmpty() }
    .maxOfOrNull { it.issueDate } ?: Long.MIN_VALUE

/**
 * Which of [billable] to start with: what has already happened, unless an earlier invoice was
 * probably for it. Lessons and other work go on separate invoices, unless the harpist mixes them.
 */
fun HarpyData.toBillNow(clientId: Long, today: Long): List<Booking> {
    val paidUpTo = lessonsPaidUpTo(clientId)
    val (lessons, others) = billable(clientId, today).filter { it.date < today || it.status == BookingStatus.COMPLETED }.partition { it.type == BookingType.LESSON }
    return lessons.filter { it.date > paidUpTo }.ifEmpty { others }
}

/** What an invoice could be for: [now] is due already, [ahead] is still to come, and the rest of [open] was probably on an earlier invoice. */
internal fun waitingToBill(now: List<Booking>, ahead: List<Booking>, open: List<Booking>): String {
    fun notYet(bookings: List<Booking>) = "${bookingCount(bookings)} ${if (bookings.size == 1) "isn't" else "aren't"} on an invoice yet"
    return when {
        now.isNotEmpty() -> notYet(now)
        ahead.isNotEmpty() -> notYet(ahead) + if (ahead.size == 1) ", still to come" else ", all still to come"
        else -> "${bookingCount(open)} from before your last invoice"
    }
}

/** Lessons one client has had and not been invoiced for, oldest first. */
data class LessonsToBill(val client: Client, val lessons: List<Booking>) {
    val count: String get() = lessonCount(lessons.size)
}

fun lessonCount(count: Int): String = if (count == 1) "1 lesson" else "$count lessons"

/** "4 lessons", or "3 bookings" when they aren't all lessons. */
fun bookingCount(bookings: List<Booking>): String = when {
    bookings.all { it.type == BookingType.LESSON } -> lessonCount(bookings.size)
    bookings.size == 1 -> "1 booking"
    else -> "${bookings.size} bookings"
}

/** The client whose lessons have waited longest comes first. */
fun HarpyData.lessonsToBill(today: Long): List<LessonsToBill> = clients
    .map { client -> LessonsToBill(client, toBillNow(client.id, today).filter { it.type == BookingType.LESSON }) }
    .filter { it.lessons.isNotEmpty() }
    .sortedBy { it.lessons.first().date }

/** For changing a student's price, which goes on every lesson that isn't on an invoice yet, even ones taught before it changed. Empty when there are none. */
fun HarpyData.taughtAtOldPrice(changed: Student, today: Long): String {
    val lessons = if (changed.lessonCents == 0L) emptyList() else toBillNow(changed.clientId, today)
        .filter { it.type == BookingType.LESSON && it.studentId == changed.id && usualPrice(changed.clientId, lineName(it), it) !in setOf(0L, changed.lessonCents) }
    return when (lessons.size) {
        0 -> ""
        1 -> "The lesson on ${lessons.single().date.asShortDate(today)} isn't on an invoice yet, so it would be charged at this price too. Invoice it first if it was at the old one."
        else -> "${lessons.size} lessons since ${lessons.first().date.asShortDate(today)} aren't on an invoice yet, so they would be charged at this price too. Invoice them first if they were at the old one."
    }
}

/** Lessons that have happened with nobody down to pay for them, oldest first. They aren't on any client's page, so they are easy to miss. */
fun HarpyData.lessonsWithoutClient(today: Long): List<Booking> = bookings
    .filter { it.type == BookingType.LESSON && it.clientId == null && it.date in today - LOOK_BACK_DAYS..<today && isUnbilled(it) }
    .sortedBy { it.timeBlock().start }

/** The ones worth a reminder, because they have waited a month or no more are booked for now. */
fun HarpyData.lessonsWaiting(today: Long): List<LessonsToBill> = lessonsToBill(today).filter { waiting ->
    waiting.lessons.first().date <= today - LESSONS_WAIT_DAYS ||
        bookings.none { it.clientId == waiting.client.id && it.type == BookingType.LESSON && it.isActive && it.status != BookingStatus.COMPLETED && it.date in today..today + NEXT_LESSON_DAYS }
}

/** "Harp lesson, Mia, 45 min". Bookings with the same name share a line on the invoice, so this names one of them. */
fun HarpyData.lineName(booking: Booking): String {
    val lesson = booking.type == BookingType.LESSON
    val what = booking.title.trim().ifEmpty { if (lesson) "Harp lesson" else booking.kindOfEvent() }
    val student = student(booking.studentId)?.name?.trim()?.takeIf { it != client(booking.clientId)?.name?.trim() && it !in what }
    return listOfNotNull(what, student, booking.minutes.asDuration()).filled().joinToString(", ")
}

/** "26 November, 3 and 10 December 2026". The year comes once, after its last month. */
fun List<Long>.asDates(): String {
    val months = distinct().sorted().map { it.toDate() }.groupBy { it.year to it.month }.entries.toList()
    return months.mapIndexed { i, (month, days) ->
        val lastOfYear = months.getOrNull(i + 1)?.key?.first != month.first
        days.map { "${it.dayOfMonth}" }.asSentence() + " " + days.first().format(MONTH) + if (lastOfYear) " ${month.first}" else ""
    }.joinToString(", ")
}

/**
 * The price kept with the student, or what the harpist charged this client for the same thing last
 * time, or their only price for a lesson. 0 when there is nothing to go by.
 */
private fun HarpyData.usualPrice(clientId: Long, name: String, like: Booking): Long {
    val lesson = like.type == BookingType.LESSON
    student(like.studentId)?.lessonCents?.takeIf { lesson && it > 0 }?.let { return it }
    val theirs = invoices.filter { it.clientId == clientId && it.kind == DocumentKind.INVOICE && it.status != DocumentStatus.VOID }
    val same = theirs.flatMap { linesOf(it.id) }.firstOrNull { it.unitCents > 0 && it.description.firstLine() == name }
    if (same != null) return same.unitCents
    if (!lesson) return 0
    // An invoice for four lessons may be one line of four, or one line for the lot, which says nothing about the price of one.
    val each = theirs.filter { it.incomeType == IncomeType.LESSONS }.firstNotNullOfOrNull { invoice ->
        linesOf(invoice.id).singleOrNull { it.unitCents > 0 }?.takeIf { it.quantity > 1 || booking(invoice.bookingId)?.type == BookingType.LESSON }
    }
    return each?.unitCents ?: packages.filter { "lesson" in it.name.lowercase() }.singleOrNull()?.priceCents ?: 0
}

internal fun String.firstLine(): String = lineSequence().first().trim()

/**
 * Makes the form charge for exactly these bookings, in place of any it had. A line that stays keeps
 * its price, and the travel fee follows unless the harpist has changed it.
 */
fun HarpyData.withBookings(form: InvoiceForm, chosen: List<Booking>): InvoiceForm {
    val before = form.covers.mapNotNull(::booking)
    val oldTravel = travelLineFor(before)
    val old = form.lines.filter { it.group.isNotEmpty() }.associateBy { it.group }
    val loose = withBooking(form, null)
    val kept = loose.lines.filter { it.group.isEmpty() && !it.isBlank && (oldTravel == null || it.copy(key = 0) != oldTravel) }
    val groups = chosen.sortedBy { it.timeBlock().start }.groupBy(::lineName)

    var changed = loose.copy(lines = kept, covers = chosen.map { it.id }).edit {
        copy(
            clientId = if (clientId == 0L) chosen.firstNotNullOfOrNull { it.clientId } ?: 0 else clientId,
            // The dates of something already saved are the harpist's own choice.
            dueDate = if (form.isQuote && id == 0L) quoteEnds(issueDate, chosen.minOfOrNull { it.date }) else dueDate,
        )
    }.let { if (it.asksDeposit && !it.isQuote && it.invoice.id == 0L) withDeposit(it, true) else it }
    for ((name, group) in groups) {
        val line = old[name]
        // The harpist may have written up the ones it had in their own way, and then only the new ones need a line.
        val theirs = if (line == null) group.filter { it.id !in form.covers } else group
        if (theirs.isEmpty()) continue
        // The harpist may have reworded the name or added something under the dates.
        val words = line?.description?.lines() ?: listOf(name)
        val description = (words.take(1) + theirs.map { it.date }.asDates() + words.drop(2)).joinToString("\n")
        changed = changed.add(
            LineForm(
                0, description = description, quantity = theirs.size,
                cents = line?.cents ?: usualPrice(changed.invoice.clientId, name, theirs.first()), group = name,
            ),
        )
    }
    travelLineFor(chosen)?.takeIf { changed.lines.none { it.kind == LineKind.TRAVEL } }?.let { changed = changed.add(it) }
    if (chosen.isEmpty()) return if (changed.lines.isEmpty() && packages.isEmpty()) changed.add(LineForm(0)) else changed
    // Once there are some, the kind of income may be the harpist's own choice.
    if (form.covers.isNotEmpty()) return changed
    return changed.edit { copy(incomeType = if (chosen.all { it.type == BookingType.LESSON }) IncomeType.LESSONS else IncomeType.EVENTS) }
}

/** Taking a line off the invoice also lets go of the bookings it was for, so that they still count as not invoiced. */
fun HarpyData.withoutLine(form: InvoiceForm, line: LineForm): InvoiceForm = form.copy(
    lines = form.lines.filterNot { it.key == line.key },
    covers = if (line.group.isEmpty()) form.covers else form.covers.filterNot { id -> booking(id)?.let(::lineName) == line.group },
)

/** Finds the lines of a stored invoice that were made from its bookings, so that they can be changed together. */
internal fun HarpyData.markCovered(form: InvoiceForm): InvoiceForm {
    val names = form.covers.mapNotNull(::booking).map(::lineName).distinct()
    val items = form.lines.filter { it.kind == LineKind.ITEM }
    return form.copy(
        lines = form.lines.map { line ->
            // With one line for one kind of booking, they belong together whatever the harpist has called it.
            val name = names.firstOrNull { it == line.description.firstLine() } ?: names.singleOrNull()?.takeIf { items.singleOrNull() == line }
            if (line.kind == LineKind.ITEM && name != null) line.copy(group = name) else line
        },
    )
}

/** " for 4 harp lessons", " for your wedding on 3 January 2027 at Sandalford Estate", or nothing without a booking. */
fun HarpyData.forWhat(invoice: Invoice): String {
    val covered = bookingsOn(invoice.id)
    return when {
        covered.size < 2 -> (covered.singleOrNull() ?: booking(invoice.bookingId))?.let { it.forWhat(whose(it, invoice.clientId)) }.orEmpty()
        covered.all { it.type == BookingType.LESSON } -> " for ${covered.size} harp lessons"
        else -> " for ${covered.size} bookings"
    }
}
