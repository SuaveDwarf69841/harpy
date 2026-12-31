package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive

/** The bookings added together with this one, in date order, or only this one if it was added alone. */
fun List<Booking>.runOf(booking: Booking): List<Booking> =
    if (booking.seriesId == null) listOf(booking) else filter { it.seriesId == booking.seriesId }.sortedWith(compareBy({ it.date }, { it.startMinute }))

/** Finished ones are left alone, because they are a record of what happened. */
fun List<Booking>.laterInRun(booking: Booking): List<Booking> =
    runOf(booking).filter { it.id != booking.id && it.date > booking.date && it.status != BookingStatus.COMPLETED }

/**
 * Makes the change from [before] to [after] on another booking in the run. Anything already different
 * on that booking was changed on its own, so it stays as it is.
 */
fun Booking.withSameChange(before: Booking, after: Booking): Booking {
    fun <T> same(field: (Booking) -> T): T = if (field(this) == field(before)) field(after) else field(this)
    val times = same { it.startMinute to it.endMinute }
    val (type, words) = same { it.type to it.otherType }
    val (item, fee, proposed) = same { Triple(it.packageId, it.feeCents, it.feeProposed) }
    val sameWeekday = Math.floorMod(date - before.date, 7L) == 0L
    return copy(
        title = same { it.title }, type = type, otherType = words,
        status = if (after.status == BookingStatus.COMPLETED) status else same { it.status },
        clientId = same { it.clientId }, studentId = same { it.studentId },
        date = if (sameWeekday) date + after.date - before.date else date, startMinute = times.first, endMinute = times.second,
        travelMinutes = same { it.travelMinutes }, setupMinutes = same { it.setupMinutes },
        venue = same { it.venue }, address = same { it.address }, returnKmTenths = same { it.returnKmTenths },
        runningOrder = same { it.runningOrder }, dressCode = same { it.dressCode }, accessNotes = same { it.accessNotes }, notes = same { it.notes }, feeCents = fee, feeProposed = proposed,
        harp = same { it.harp }, packageId = item, paCents = same { it.paCents },
        genres = same { it.genres },
    )
}

/** What changing the rest of the run as well would do: how many bookings change, and how many of those would then overlap something. */
data class RunChange(val count: Int, val newClashes: Int)

fun List<Booking>.runChange(before: Booking, after: Booking): RunChange {
    val changed = laterInRun(before).map { it to it.withSameChange(before, after) }.filter { (old, new) -> old != new }
    val ids = changed.map { it.first.id }.toSet() + before.id
    val others = filter { it.id !in ids }
    return RunChange(changed.size, changed.count { (old, new) -> new.isActive && others.clashesWith(new).isNotEmpty() && others.clashesWith(old).isEmpty() })
}

/** A form for the same thing again: more of the run, starting where it leaves off, or one more booking on another day. */
fun List<Booking>.again(booking: Booking, today: Long): BookingForm {
    val run = runOf(booking)
    val fresh = booking.copy(id = 0, status = BookingStatus.CONFIRMED, tripSkipped = false, noCharge = false, feeProposed = false)
    if (run.size < 2) return BookingForm(fresh.copy(date = maxOf(today, booking.date + 7), seriesId = null), needsDate = true)
    val gap = (run.last().date - run[run.size - 2].date) / 7
    val weeks = if (gap in listOf(1L, 2L, 4L)) gap.toInt() else 1
    // The day of the week this one is on, in case the last one was moved.
    val next = run.last().date + 7L * weeks
    return BookingForm(fresh.copy(date = next + Math.floorMod(booking.date - next, 7L).let { if (it > 3) it - 7 else it }), everyWeeks = weeks, times = run.size.coerceIn(2, 52))
}
