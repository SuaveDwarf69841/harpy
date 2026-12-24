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

/** Other bookings that overlap this one once travel and setup are counted. */
fun List<Booking>.clashesWith(booking: Booking): List<Booking> {
    val block = booking.timeBlock()
    return filter { it.id != booking.id && it.isActive && it.timeBlock().overlaps(block) }
}

/** Bookings still ahead of us, soonest first. */
fun List<Booking>.upcoming(today: Long): List<Booking> =
    filter { it.isActive && it.status != BookingStatus.COMPLETED && it.date >= today }.sortedBy { it.timeBlock().start }

/** Leaves out bookings whose playing has finished by [minute] of [today]. */
fun List<Booking>.notOver(today: Long, minute: Int): List<Booking> = filter { it.timeBlock().end > today * DAY + minute }
