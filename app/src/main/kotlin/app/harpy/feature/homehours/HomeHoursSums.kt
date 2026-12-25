package app.harpy.feature.homehours

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.data.HomeHours
import app.harpy.data.HomeWork
import app.harpy.data.ownWords
import app.harpy.domain.FinancialYear
import app.harpy.domain.timeBlock
import app.harpy.feature.tax.isLocked

/** How long the playing part of a booking lasts. */
val Booking.minutes: Int get() = timeBlock().let { (it.end - it.start).toInt() }

/**
 * Lessons of [year] that have finished, look like they were at home, and haven't been counted or
 * turned down yet. Oldest first. A lesson with no travel may still have been online or at a school,
 * so these are only ever offered.
 */
fun HarpyData.lessonsToCount(year: FinancialYear, today: Long, minute: Int): List<Booking> {
    if (isLocked(year)) return emptyList()
    val answered = homeHours.mapNotNull { it.bookingId }.toSet()
    return bookings.filter {
        it.type == BookingType.LESSON && it.travelMinutes == 0 && it.returnKmTenths == 0L && it.date in year && it.id !in answered &&
            (it.status == BookingStatus.CONFIRMED || it.status == BookingStatus.COMPLETED) && it.timeBlock().end <= today * MINUTES_A_DAY + minute
    }.sortedBy { it.timeBlock().start }
}

/** Counts the [atHome] ones. The rest are kept with no time against them, which is how Harpy knows not to ask again. */
fun hoursFromLessons(lessons: List<Booking>, atHome: Set<Long>): List<HomeHours> =
    lessons.map { HomeHours(date = it.date, minutes = if (it.id in atHome) it.minutes else 0, work = HomeWork.TEACHING, bookingId = it.id) }

/** Entries with time in them. */
fun HarpyData.hoursIn(year: FinancialYear): List<HomeHours> = homeHours.filter { it.date in year && it.minutes > 0 }

/** The last few different amounts of time for [work], for filling in the next one. */
fun HarpyData.usualMinutes(work: HomeWork): List<Int> = homeHours.filter { it.work == work && it.minutes > 0 && it.bookingId == null }.map { it.minutes }.distinct().take(3)

/** What the last entry was for, as a guess at the next one. Lessons add themselves, so they don't count. */
fun HarpyData.usualWork(): HomeWork = lastOfTheirOwn()?.work ?: HomeWork.PRACTICE

/** What the last entry was called, when it was an "Other" with a name. */
fun HarpyData.usualOtherWork(): String = lastOfTheirOwn()?.let { ownWords(it.work == HomeWork.OTHER, it.otherWork) }.orEmpty()

private fun HarpyData.lastOfTheirOwn(): HomeHours? = homeHours.filter { it.minutes > 0 && it.bookingId == null }.maxByOrNull { it.id }

/** Hours worked at home on [day] under other entries, to stop more than a day going into one. */
fun HarpyData.otherMinutesOn(day: Long, except: Long): Int = homeHours.filter { it.date == day && it.id != except }.sumOf { it.minutes }

const val MINUTES_A_DAY = 24 * 60L
