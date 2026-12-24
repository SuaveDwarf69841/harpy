package app.harpy.feature.bookings

import androidx.room.withTransaction
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.HarpyDb
import app.harpy.data.Settings
import app.harpy.domain.asDuration
import app.harpy.domain.blockTime
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.clients.trimmed
import kotlinx.serialization.Serializable
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/* The calendar's sums, kept apart from the screens so they can be tested. */

internal const val DAY = 24 * 60
private const val LESSON_MINUTES = 45
private const val EVENT_MINUTES = 120

/** Six full weeks starting on a Monday, so the calendar never changes height between months. */
fun daysShown(month: YearMonth): List<Long> {
    val first = month.atDay(1)
    val monday = first.toEpochDay() - (first.dayOfWeek.value - 1)
    return List(42) { monday + it }
}

/**
 * What to show for [day]: bookings that start on it, and any other whose travel, setup or late
 * finish runs into it. Cancelled ones take up no time, so they come last.
 */
fun List<Booking>.onDay(day: Long): List<Booking> = filter {
    val block = it.timeBlock()
    it.date == day || (it.isActive && block.leave < (day + 1) * DAY && block.home > day * DAY)
}.sortedWith(compareBy({ !it.isActive }, { it.timeBlock().start }))

val Booking.playingMinutes: Int get() = timeBlock().let { (it.end - it.start).toInt() }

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

/** Everything on the booking form. A new client is saved together with the booking. */
@Serializable
data class BookingForm(val booking: Booking, val newClient: Client? = null, val everyWeeks: Int = 0, val times: Int = 8) {
    /** One booking, or a run of them on the same weekday. */
    fun bookings(): List<Booking> =
        if (booking.id != 0L || everyWeeks == 0) listOf(booking) else List(times) { booking.copy(date = booking.date + 7L * everyWeeks * it) }

    /** What has to be fixed before saving, or blank. */
    fun problem(): String = when {
        newClient != null && newClient.name.isBlank() -> "Add the new client's name, or choose no client."
        booking.startMinute == booking.endMinute -> "The start and finish times are the same."
        else -> ""
    }
}

/** Saves the form in one go, and returns the first booking's id. */
suspend fun HarpyDb.save(form: BookingForm): Long = withTransaction {
    val clientId = form.newClient?.let { clients().save(it.trimmed()) } ?: form.booking.clientId
    form.bookings().map { bookings().save(it.copy(clientId = clientId).trimmed()) }.first()
}

private fun Booking.trimmed() = copy(
    title = title.trim(), venue = venue.trim(), address = address.trim(), runningOrder = runningOrder.trim(),
    dressCode = dressCode.trim(), accessNotes = accessNotes.trim(), notes = notes.trim(),
)
