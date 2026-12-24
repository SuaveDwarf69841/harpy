package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.feature.phonecalendar.clashingWith
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val WHOLE_DAY = 24 * 60L
private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** The Monday of the week this day is in. */
val Long.monday: Long get() = this - (toDate().dayOfWeek.value - 1)

/** "21 to 27 Dec" or "28 Dec to 3 Jan", with the year when none of the week is in the current one. */
fun weekName(monday: Long, today: Long): String {
    val from = monday.toDate()
    val to = (monday + 6).toDate()
    val year = today.toDate().year
    return (if (from.month == to.month) "${from.dayOfMonth}" else from.format(DAY_MONTH)) + " to " + to.format(DAY_MONTH) +
        if (from.year == year || to.year == year) "" else " ${to.year}"
}

/**
 * A booking or another calendar's event on one day of the week view. Times are minutes from that day's
 * midnight. Something that finishes after midnight stays on the day it began, so it can pass 24 hours.
 * Things on at the same time each get a [lane].
 */
data class Strip(val from: Int, val to: Int, val booking: Booking? = null, val event: PhoneEvent? = null, val lane: Int = 0, val lanes: Int = 1)

/** Enough to see and to tell apart, for reminders that take no time at all. */
private const val SHORTEST = 15

private val PhoneEvent.isLong: Boolean get() = end - start >= WHOLE_DAY

/** Everything with a time on [day]: whole blocks of bookings that aren't cancelled, and events that aren't all day. */
fun stripsOn(day: Long, bookings: List<Booking>, events: List<PhoneEvent>): List<Strip> {
    val midnight = day * WHOLE_DAY
    val strips = bookings.filter { it.isActive && it.date == day }.map { booking ->
        booking.timeBlock().let { Strip((it.leave - midnight).toInt(), (it.home - midnight).toInt(), booking) }
    } + events.filter { !it.allDay && it.isOn(day) }.map { event ->
        val from = maxOf(event.start - midnight, 0).toInt()
        val to = if (event.isLong) minOf(event.end - midnight, WHOLE_DAY) else event.end - midnight
        Strip(from, maxOf(to.toInt(), from + SHORTEST), event = event)
    }
    return strips.sortedWith(compareBy({ it.from }, { -it.to })).inLanes()
}

/** Shares the width between things that overlap. Things that don't touch each other each get the whole of it. */
private fun List<Strip>.inLanes(): List<Strip> {
    val done = mutableListOf<Strip>()
    var group = mutableListOf<Strip>()
    val laneEnds = mutableListOf<Int>()
    fun finish() {
        group.mapTo(done) { it.copy(lanes = laneEnds.size) }
        group = mutableListOf()
        laneEnds.clear()
    }
    forEach { strip ->
        if (laneEnds.isNotEmpty() && laneEnds.all { it <= strip.from }) finish()
        val free = laneEnds.indexOfFirst { it <= strip.from }
        if (free >= 0) laneEnds[free] = strip.to else laneEnds += strip.to
        group += strip.copy(lane = if (free >= 0) free else laneEnds.lastIndex)
    }
    finish()
    return done
}

/** An event shows on the day it starts. One that lasts for days shows on each of them. */
private fun PhoneEvent.isOn(day: Long): Boolean =
    if (allDay || isLong) start < (day + 1) * WHOLE_DAY && end > day * WHOLE_DAY else Math.floorDiv(start, WHOLE_DAY) == day

/** The times on [day] when a booking runs into something else, in minutes from midnight. */
fun clashTimes(day: Long, bookings: List<Booking>, events: List<PhoneEvent>): List<IntRange> {
    val midnight = day * WHOLE_DAY
    return bookings.filter { it.isActive && it.date == day }.flatMap { booking ->
        val block = booking.timeBlock()
        val others = bookings.clashesWith(booking).map { it.timeBlock().leave to it.timeBlock().home } + events.clashingWith(block).map { it.start to it.end }
        others.map { (from, to) -> (maxOf(from, block.leave) - midnight).toInt()..(minOf(to, block.home) - midnight).toInt() }
    }.distinct()
}

/** The hours a week has to show: 8 am to 8 pm, stretched for anything earlier or later. */
fun hoursShown(strips: List<Strip>): IntRange {
    val timed = strips.filter { it.event?.isLong != true }
    val first = minOf(8, timed.minOfOrNull { Math.floorDiv(it.from, 60) } ?: 8)
    val last = maxOf(20, timed.maxOfOrNull { -Math.floorDiv(-it.to, 60) } ?: 20)
    return first..last
}

/** What to list under [day] in a week that is listed from [first]. Whatever runs in from the night before only shows on the first. */
fun List<Booking>.listedOn(day: Long, first: Long): List<Booking> = onDay(day).filter { it.date == day || day == first }

@JvmName("eventsListedOn")
fun List<PhoneEvent>.listedOn(day: Long, first: Long): List<PhoneEvent> =
    filter { it.isOn(day) || (day == first && it.start < day * WHOLE_DAY && it.end > day * WHOLE_DAY) }
