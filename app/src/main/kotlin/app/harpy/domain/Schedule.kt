package app.harpy.domain

import app.harpy.data.Booking
import app.harpy.data.BookingStatus

private const val DAY = 24 * 60

/** The whole block a booking takes, in minutes since the epoch, local time. */
data class TimeBlock(val leave: Long, val arrive: Long, val start: Long, val end: Long, val home: Long) {
    fun overlaps(other: TimeBlock): Boolean = leave < other.home && other.leave < home
}

fun Booking.timeBlock(): TimeBlock {
    val start = date * DAY + startMinute
    val end = date * DAY + endMinute + if (endMinute <= startMinute) DAY else 0
    return TimeBlock(
        leave = start - setupMinutes - travelMinutes,
        arrive = start - setupMinutes,
        start = start,
        end = end,
        home = end + travelMinutes,
    )
}

/** Clock time of a [TimeBlock] value. */
fun Long.blockTime(): String = Math.floorMod(this, DAY.toLong()).toInt().asTime()

val Booking.isActive: Boolean get() = status != BookingStatus.CANCELLED

/** Other bookings that overlap this one once travel and setup are counted. Between two in one visit there is neither. */
fun List<Booking>.clashesWith(booking: Booking): List<Booking> {
    val block = booking.timeBlock()
    return filter { other ->
        other.id != booking.id && other.isActive && other.timeBlock().let { it.overlaps(block) && (it.start < block.end && block.start < it.end || !other.sameVisit(booking)) }
    }
}

/** How long the harpist would wait at a place, or nearby, before the next thing there. Longer if it is further away. */
private const val STAYS_MINUTES = 120

/** Whether these say the same place, as far as each of them says. Null when neither says one. */
private fun Booking.samePlace(other: Booking): Boolean? {
    fun String.plain() = filter(Char::isLetterOrDigit).lowercase()
    val both = listOf(venue.plain() to other.venue.plain(), address.plain() to other.address.plain())
    if (both.all { it.first.isEmpty() && it.second.isEmpty() }) return null
    val said = both.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
    return said.isNotEmpty() && said.all { it.first == it.second }
}

/** Whether one drive does for both, such as two lessons in a row for one family or a day of teaching at a school. */
fun Booking.sameVisit(other: Booking): Boolean {
    val (first, second) = listOf(timeBlock(), other.timeBlock()).sortedBy { it.start }
    if (second.start - first.end > maxOf(STAYS_MINUTES, travelMinutes + other.travelMinutes)) return false
    // For one client, both without a place are at the usual one.
    return samePlace(other) ?: (clientId != null && clientId == other.clientId)
}

/** Puts the bookings that share a drive together, each in the order they start. */
fun List<Booking>.visits(): List<List<Booking>> = groupBy { it.date }.values.flatMap { day ->
    val visits = mutableListOf<MutableList<Booking>>()
    day.sortedBy { it.timeBlock().start }.forEach { booking -> visits.firstOrNull { it.last().sameVisit(booking) }?.add(booking) ?: visits.add(mutableListOf(booking)) }
    visits
}

/** How far it is there and back for all of these, in tenths of a kilometre. */
fun List<Booking>.drivenKmTenths(): Long = visits().sumOf { visit -> visit.maxOf { it.returnKmTenths } }

/** Bookings still ahead of us, soonest first. */
fun List<Booking>.upcoming(today: Long): List<Booking> =
    filter { it.isActive && it.status != BookingStatus.COMPLETED && it.date >= today }.sortedBy { it.timeBlock().start }

/** Leaves out bookings whose playing has finished by [minute] of [today]. */
fun List<Booking>.notOver(today: Long, minute: Int): List<Booking> = filter { it.timeBlock().end > today * DAY + minute }
