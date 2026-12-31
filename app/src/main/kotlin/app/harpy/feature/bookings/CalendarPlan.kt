package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.HarpyData
import app.harpy.data.TimeOff
import app.harpy.data.typeName
import app.harpy.domain.asTime
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.toDate
import app.harpy.feature.phonecalendar.PhoneEvent
import app.harpy.feature.phonecalendar.clashingWith
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/* What goes on which day of the calendar, and where on it. Kept apart from the drawing so it can be tested. */

internal const val WHOLE_DAY = 24 * 60L
private val MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
private val SHORT_MONTH = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)

/** The Monday of the week this day is in. */
val Long.monday: Long get() = this - (toDate().dayOfWeek.value - 1)
val Long.month: YearMonth get() = YearMonth.from(toDate())
val YearMonth.first: Long get() = atDay(1).toEpochDay()
val YearMonth.last: Long get() = atEndOfMonth().toEpochDay()

/** "December", "Dec to Jan" for days in both, and the year when none of them are in this one. */
fun monthName(first: Long, last: Long, today: Long): String {
    val from = first.toDate()
    val to = last.toDate()
    val year = today.toDate().year
    return (if (first.month == last.month) from.format(MONTH) else "${from.format(SHORT_MONTH)} to ${to.format(SHORT_MONTH)}") +
        if (from.year == year || to.year == year) "" else " ${to.year}"
}

/**
 * A booking or another calendar's event as it falls on one day, in minutes from that day's midnight.
 * What runs past midnight carries on at the top of the next day. Things on at the same time each get a [lane].
 */
data class Strip(val from: Int, val to: Int, val booking: Booking? = null, val event: PhoneEvent? = null, val lane: Int = 0, val lanes: Int = 1)

/** Tall enough to read, for reminders that take no time at all. */
private const val SHORTEST = 30

/** Belongs above the hours, along with everything else that takes whole days. */
val PhoneEvent.isWholeDays: Boolean get() = allDay || end - start >= WHOLE_DAY
val PhoneEvent.firstDay: Long get() = Math.floorDiv(start, WHOLE_DAY)
val PhoneEvent.lastDay: Long get() = Math.floorDiv(maxOf(end - 1, start), WHOLE_DAY)

/** Everything with a time on [day]: bookings that aren't cancelled, with their travel and setup, and events that aren't for whole days. */
fun stripsOn(day: Long, bookings: List<Booking>, events: List<PhoneEvent>): List<Strip> {
    val midnight = day * WHOLE_DAY
    fun minute(at: Long) = (at - midnight).coerceIn(0, WHOLE_DAY).toInt()
    val strips = bookings.filter { it.isActive }.mapNotNull { booking ->
        booking.timeBlock().takeIf { it.leave < midnight + WHOLE_DAY && it.home > midnight }?.let { Strip(minute(it.leave), minute(it.home), booking) }
    } + events.filter { !it.isWholeDays && it.start < midnight + WHOLE_DAY && (it.end > midnight || it.start >= midnight) }.map { event ->
        Strip(minute(event.start), minute(maxOf(event.end, event.start + SHORTEST)), event = event)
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

/** The times on [day] when a booking runs into something else, in minutes from midnight. */
fun clashTimes(day: Long, bookings: List<Booking>, events: List<PhoneEvent>): List<IntRange> {
    val midnight = day * WHOLE_DAY
    return bookings.filter { it.isActive }.flatMap { booking ->
        val block = booking.timeBlock()
        val others = bookings.clashesWith(booking).map { it.timeBlock().leave to it.timeBlock().home } + events.clashingWith(block).map { it.start to it.end }
        others.map { (from, to) -> maxOf(from, block.leave, midnight) to minOf(to, block.home, midnight + WHOLE_DAY) }.filter { (from, to) -> from < to }
            .map { (from, to) -> (from - midnight).toInt()..(to - midnight).toInt() }
    }.distinct()
}

/**
 * The hour to put at the top when [visible] hours fit on the screen. The day starts at 8 am unless
 * something is on earlier, and moves on to show an evening, as long as nothing before it is lost.
 */
fun firstHour(strips: List<Strip>, visible: Float): Float {
    // What carries on from the night before is not where the day begins.
    val from = strips.filter { it.from > 0 }.minOfOrNull { it.from / 60f } ?: return 8f
    val to = strips.maxOf { it.to / 60f }
    val morning = minOf(8f, from)
    return if (to <= morning + visible) morning else maxOf(morning, minOf(from, to - visible))
}

/** Something for whole days, over the days [from] to [to] of those on show, counted from 0. It may go on before or after them. */
data class Bar(val from: Int, val to: Int, val lane: Int, val timeOff: TimeOff? = null, val event: PhoneEvent? = null, val startsBefore: Boolean = false, val endsAfter: Boolean = false)

/** Time off and events for whole days, over [days] days starting with [first]. No two in a lane share a day. */
fun barsIn(first: Long, days: Int, timeOff: List<TimeOff>, events: List<PhoneEvent>): List<Bar> {
    val last = first + days - 1
    fun bar(from: Long, to: Long, off: TimeOff? = null, event: PhoneEvent? = null) =
        Bar((maxOf(from, first) - first).toInt(), (minOf(to, last) - first).toInt(), 0, off, event, startsBefore = from < first, endsAfter = to > last)
    val bars = timeOff.filter { it.firstDay <= last && it.lastDay >= first }.map { bar(it.firstDay, it.lastDay, off = it) } +
        events.filter { it.isWholeDays && it.firstDay <= last && it.lastDay >= first }.map { bar(it.firstDay, it.lastDay, event = it) }
    val lanes = mutableListOf<Int>()
    return bars.sortedWith(compareBy({ it.from }, { it.from - it.to })).map { bar ->
        val free = lanes.indexOfFirst { it < bar.from }
        if (free >= 0) lanes[free] = bar.to else lanes += bar.to
        bar.copy(lane = if (free >= 0) free else lanes.lastIndex)
    }
}

/** One line of a day in the month: a [bar] passing through, or a booking or event that starts then. */
data class MonthLine(val bar: Bar? = null, val booking: Booking? = null, val event: PhoneEvent? = null)

/** What fits in a day of the month, line by line from the top, and how many [more] there are. */
data class MonthDay(val lines: List<MonthLine?>, val more: Int)

/** [bars] are those of the week that [day] is in, and [column] is where it comes in that week. */
fun monthDay(day: Long, column: Int, bars: List<Bar>, bookings: List<Booking>, events: List<PhoneEvent>, room: Int): MonthDay {
    val through = bars.filter { column in it.from..it.to }
    val timed = (bookings.filter { it.isActive && it.date == day }.map { it.timeBlock().start to MonthLine(booking = it) } +
        events.filter { !it.isWholeDays && it.firstDay == day }.map { it.start to MonthLine(event = it) }).sortedBy { it.first }.map { it.second }
    val lines = MutableList<MonthLine?>((through.maxOfOrNull { it.lane } ?: -1) + 1) { null }
    through.forEach { lines[it.lane] = MonthLine(it) }
    // Whatever has a time goes in the gaps first.
    timed.forEach { line -> lines.indexOf(null).let { if (it >= 0) lines[it] = line else lines += line } }
    if (lines.size <= room) return MonthDay(lines, 0)
    val shown = lines.take((room - 1).coerceAtLeast(0))
    return MonthDay(shown, lines.drop(shown.size).count { it != null })
}

/** Something in the schedule. Exactly one of these is there. */
data class Planned(val at: Long, val booking: Booking? = null, val event: PhoneEvent? = null, val timeOff: TimeOff? = null)

/**
 * Every day with something on it, and today whether or not there is. Each thing is listed on the day
 * it starts, and again today when it goes on for whole days and is still on. Cancelled bookings come last.
 */
fun scheduleOf(bookings: List<Booking>, events: List<PhoneEvent>, timeOff: List<TimeOff>, today: Long): List<Pair<Long, List<Planned>>> {
    val days = sortedMapOf<Long, MutableList<Planned>>(today to mutableListOf())
    fun add(day: Long, planned: Planned) { days.getOrPut(day) { mutableListOf() }.add(planned) }
    timeOff.forEach { off ->
        setOfNotNull(off.firstDay, today.takeIf { it in off.firstDay..off.lastDay }).forEach { add(it, Planned(it * WHOLE_DAY - 2, timeOff = off)) }
    }
    events.forEach { event ->
        if (event.isWholeDays) setOfNotNull(event.firstDay, today.takeIf { it in event.firstDay..event.lastDay }).forEach { add(it, Planned(it * WHOLE_DAY - 1, event = event)) }
        else add(event.firstDay, Planned(event.start, event = event))
    }
    bookings.forEach { add(it.date, Planned(it.timeBlock().start, booking = it)) }
    return days.map { (day, all) -> day to all.sortedWith(compareBy({ it.booking?.isActive == false }, { it.at })) }
}

/** "3 to 5 pm" or "11:30 am to 1 pm", for where there is little room. */
fun briefTimes(from: Long, to: Long): String {
    fun half(at: Long) = Math.floorMod(at, WHOLE_DAY) / (12 * 60)
    return if (half(from) == half(to) && to - from < 12 * 60) "${from.briefTime().substringBefore(' ')} to ${to.briefTime()}" else "${from.briefTime()} to ${to.briefTime()}"
}

/** "3 pm", or "3:15 pm" when it isn't on the hour. */
fun Long.briefTime(): String = Math.floorMod(this, WHOLE_DAY).toInt().asTime().replace(":00", "")

/** Who or what it is, without the kind of booking, for where one or two words are all that fits. */
fun HarpyData.briefTitle(booking: Booking): String =
    booking.title.ifBlank { student(booking.studentId)?.name?.ifBlank { null } ?: client(booking.contactId)?.name?.ifBlank { null } ?: booking.typeName }
