package app.harpy.feature.bookings

import androidx.room.withTransaction
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.ClientContact
import app.harpy.data.HarpyDb
import app.harpy.data.Settings
import app.harpy.data.Student
import app.harpy.data.TimeOff
import app.harpy.data.ownWords
import app.harpy.domain.asDuration
import app.harpy.domain.blockTime
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.clients.toAdd
import app.harpy.feature.clients.trimmed
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/* The calendar's sums, kept apart from the screens so they can be tested. */

internal const val DAY = 24 * 60
private const val LESSON_MINUTES = 45
private const val EVENT_MINUTES = 120

val Booking.playingMinutes: Int get() = timeBlock().let { (it.end - it.start).toInt() }

/** Who named the fee, while it can still change. */
fun Booking.feeFrom(): String = if (status != BookingStatus.ENQUIRY || feeCents == null) "" else if (feeProposed) "Proposed by the client" else "Quoted by you"

/** "3:00 pm to 5:30 pm". */
fun Booking.playingTimes(): String = timeBlock().let { "${it.start.blockTime()} to ${it.end.blockTime()}" }

private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
private val FULL_DATE = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
private val FULL_DATE_YEAR = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)

/** "Tomorrow, Friday 25 December", with the year when it is not the current one. */
fun Long.asFullDate(today: Long): String {
    val near = when (this - today) { 0L -> "Today, "; 1L -> "Tomorrow, "; -1L -> "Yesterday, "; else -> "" }
    return near + toDate().format(if (toDate().year == today.toDate().year) FULL_DATE else FULL_DATE_YEAR)
}

fun Long.weekday(): String = toDate().format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH))

/** Clock time of a block value, with the weekday added when it is not the booking's own day. */
fun Booking.clock(blockMinute: Long): String {
    val day = Math.floorDiv(blockMinute, DAY.toLong())
    return blockMinute.blockTime() + if (day == date) "" else " " + day.toDate().format(WEEKDAY)
}

/** One moment in the day of a booking, such as leaving home. [length] is what follows it. */
data class DayStep(val at: Long, val label: String, val length: String = "", val playing: Boolean = false)

fun Booking.daySteps(): List<DayStep> {
    val block = timeBlock()
    val lesson = type == BookingType.LESSON
    return listOfNotNull(
        DayStep(block.leave, "Leave", "${travelMinutes.asDuration()} travel").takeIf { travelMinutes > 0 },
        if (setupMinutes > 0) DayStep(block.arrive, "Arrive and set up", "${setupMinutes.asDuration()} setup") else null,
        DayStep(block.start, if (lesson) "Lesson starts" else "Start playing", playingMinutes.asDuration(), playing = true),
        DayStep(block.end, if (lesson) "Lesson ends" else "Finish", if (travelMinutes > 0) "${travelMinutes.asDuration()} travel" else ""),
        DayStep(block.home, "Home").takeIf { travelMinutes > 0 },
    )
}

/** Moves the start and keeps the length, so the finish moves with it. */
fun Booking.withStart(minute: Int): Booking =
    copy(startMinute = minute, endMinute = Math.floorMod(endMinute + minute - startMinute, DAY))

private class Usual(val playing: Int, val travel: Int, val setup: Int)

/** Lessons start without travel or setup, because most are taught where the harp already is. */
private fun usual(type: BookingType, settings: Settings) =
    if (type == BookingType.LESSON) Usual(LESSON_MINUTES, 0, 0) else Usual(EVENT_MINUTES, settings.defaultTravelMinutes, settings.defaultSetupMinutes)

fun newBooking(settings: Settings, date: Long, clientId: Long?): Booking =
    usual(BookingType.WEDDING, settings).let { Booking(date = date, clientId = clientId, travelMinutes = it.travel, setupMinutes = it.setup) }

/** Changes the type of a new booking. Times that were typed in are kept; untouched ones get the new type's usual values. */
fun Booking.withType(type: BookingType, settings: Settings): Booking {
    val before = usual(this.type, settings)
    val after = usual(type, settings)
    return copy(
        type = type,
        endMinute = if (playingMinutes == before.playing) (startMinute + after.playing) % DAY else endMinute,
        travelMinutes = if (travelMinutes == before.travel) after.travel else travelMinutes,
        setupMinutes = if (setupMinutes == before.setup) after.setup else setupMinutes,
    )
}

/** The latest booking at each venue whose name contains [text], newest first. */
fun List<Booking>.pastVenues(text: String): List<Booking> {
    val wanted = text.trim()
    if (wanted.length < 2) return emptyList()
    return filter { it.venue.contains(wanted, ignoreCase = true) }
        .sortedByDescending { it.date }.distinctBy { it.venue.trim().lowercase() }.take(3)
}

/** Copies what stays the same about a venue. Notes already typed are kept. */
fun Booking.atVenueOf(past: Booking): Booking = copy(
    venue = past.venue.trim(), address = past.address, travelMinutes = past.travelMinutes, returnKmTenths = past.returnKmTenths,
    accessNotes = accessNotes.ifBlank { past.accessNotes },
)

/** Stand for the clients of a booking who were typed on its form and aren't saved yet: whoever booked, and whoever gets the invoice. */
const val UNSAVED_CLIENT = -1L
const val UNSAVED_PAYER = -2L

/**
 * Everything on the booking form. A new client or student is saved together with the booking, and so is
 * [newPayer], who gets the invoice instead of whoever booked. [newContacts] are the new client's.
 * [needsDate] is true until someone has said which day it is, so that a guess is never saved.
 */
@Serializable
data class BookingForm(
    val booking: Booking, val newClient: Client? = null, val newStudent: String? = null, val everyWeeks: Int = 0, val times: Int = 8, val needsDate: Boolean = false,
    val skipTimeOff: Boolean = true, val newPayer: Client? = null, val newContacts: List<ClientContact> = emptyList(),
) {
    private val isRun: Boolean get() = booking.id == 0L && everyWeeks > 0

    /** One booking, or a run of them on the same weekday. Any that would fall in [timeOff] are left out, and the run goes on for longer instead. */
    fun bookings(timeOff: List<TimeOff>): List<Booking> = if (!isRun) listOf(booking) else {
        generateSequence(booking.date) { it + 7L * everyWeeks }.filter { !skipTimeOff || timeOff.on(it) == null }.take(times).map { booking.copy(date = it) }.toList()
    }

    /** The days of the run that fall in time off, whether they are skipped or not. */
    fun daysOff(timeOff: List<TimeOff>): List<Long> = if (!isRun) emptyList() else {
        val last = bookings(timeOff).last().date
        generateSequence(booking.date) { it + 7L * everyWeeks }.takeWhile { it <= last }.filter { timeOff.on(it) != null }.toList()
    }

    /** What has to be fixed before saving, or blank. */
    fun problem(): String = when {
        newClient != null && newClient.name.isBlank() -> "Add the new client's name, or choose no client."
        booking.type == BookingType.LESSON && newStudent != null && newStudent.isBlank() -> "Add the student's name, or choose no student."
        newPayer != null && newPayer.name.isBlank() -> "Add a name for who the invoice goes to, or choose the same client."
        needsDate -> "Choose the date."
        booking.startMinute == booking.endMinute -> "The start and finish times are the same."
        else -> ""
    }

    /** Another client means another student: theirs, when they have only one. */
    fun withClient(id: Long?, students: List<Student>): BookingForm =
        copy(booking = booking.copy(clientId = id, studentId = students.filter { it.clientId == id }.singleOrNull()?.id), newClient = null, newStudent = null, newContacts = emptyList())

    /** Null, or whoever booked, is for the invoice to go to the same client. */
    fun withPayer(id: Long?): BookingForm = copy(booking = booking.copy(invoiceClientId = id?.takeIf { it != booking.clientId }), newPayer = null)

    /** The booking with [UNSAVED_CLIENT] and [UNSAVED_PAYER] in place of anyone who isn't saved yet. */
    fun withUnsaved(): Booking = booking.copy(
        clientId = if (newClient == null) booking.clientId else UNSAVED_CLIENT, invoiceClientId = if (newPayer == null) booking.invoiceClientId else UNSAVED_PAYER,
    )
}

/**
 * Saves the form in one go, and returns the first booking's id. With [wholeRun], the same change is
 * made to the later bookings in its run. [followOn] is anything written for them that changes as well.
 */
suspend fun HarpyDb.save(form: BookingForm, wholeRun: Boolean = false, followOn: FollowOn = FollowOn()): Long = withTransaction {
    followOn.invoices.forEach { invoices().update(it) }
    (followOn.dates + followOn.travel).forEach { invoices().save(it.savedInvoice(), it.savedLines(), it.covers) }
    val clientId = form.newClient?.let { clients().save(it.trimmed(), form.newContacts.toAdd()) } ?: form.booking.clientId
    val payerId = form.newPayer?.let { clients().save(it.trimmed()) } ?: form.booking.invoiceClientId
    fun saved(id: Long): Long = when (id) { UNSAVED_CLIENT -> clientId!!; UNSAVED_PAYER -> payerId!!; else -> id }
    followOn.contracts.forEach { contracts().save(it.copy(clientId = saved(it.clientId))) }
    followOn.madeOut.entries.groupBy({ saved(it.value.id) }, { it.key }).forEach { (to, ids) -> invoices().makeOut(ids, to) }
    expenses().saveTrips(followOn.trips)
    tax().saveHours(followOn.hours)
    val lesson = form.booking.type == BookingType.LESSON
    val studentId = when {
        !lesson -> null
        form.newStudent != null && clientId != null -> students().save(Student(clientId = clientId, name = form.newStudent.trim()))
        else -> form.booking.studentId
    }
    // Never the same one twice, or the invoice would stay with them when somebody else turns out to have booked.
    val booking = form.booking.copy(clientId = clientId, invoiceClientId = payerId.takeIf { it != clientId }, studentId = studentId).trimmed()
    if (booking.id != 0L) bookings().all().let { all ->
        val before = all.first { it.id == booking.id }
        val later = if (wholeRun) all.laterInRun(before).map { it to it.withSameChange(before, booking) } else emptyList()
        later.forEach { (_, after) -> bookings().save(after) }
        val today = LocalDate.now().toEpochDay()
        (later + (before to booking)).mapNotNull { (old, new) -> toRemember(old, new, today) }.forEach { bookings().remember(it) }
    }
    val saved = form.copy(booking = booking).bookings(bookings().timeOff()).map { it.copy(id = bookings().save(it)) }
    // The first one's id names the run, unless these were added to a run that already has a name.
    if (saved.size > 1) saved.forEach { bookings().save(it.copy(seriesId = it.seriesId ?: saved.first().id)) }
    saved.first().id
}

/** Calls off [ids] together, such as the lessons in a holiday, and remembers that their clients don't know yet. */
suspend fun HarpyDb.cancelBookings(ids: List<Long>) = withTransaction {
    val today = LocalDate.now().toEpochDay()
    bookings().all().filter { it.id in ids }.forEach { before ->
        val after = before.copy(status = BookingStatus.CANCELLED)
        bookings().save(after)
        toRemember(before, after, today)?.let { bookings().remember(it) }
    }
}

/** Undoes [cancelBookings]. What each client was last told stays on record, in case the booking had also moved. */
suspend fun HarpyDb.putBackBookings(ids: List<Long>) = withTransaction {
    bookings().all().filter { it.id in ids && it.status == BookingStatus.CANCELLED }.forEach { bookings().save(it.copy(status = BookingStatus.CONFIRMED)) }
}

suspend fun HarpyDb.deleteBookings(bookings: List<Booking>) = withTransaction { bookings.forEach { bookings().delete(it) } }

private fun Booking.trimmed() = copy(
    title = title.trim(), venue = venue.trim(), address = address.trim(), runningOrder = runningOrder.trim(),
    dressCode = dressCode.trim(), accessNotes = accessNotes.trim(), notes = notes.trim(),
    otherType = ownWords(type == BookingType.OTHER, otherType),
)
