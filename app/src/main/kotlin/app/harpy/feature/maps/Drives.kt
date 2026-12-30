package app.harpy.feature.maps

import app.harpy.data.Booking
import app.harpy.data.HarpyData
import app.harpy.domain.asDuration
import app.harpy.domain.asKm
import app.harpy.domain.blockTime
import app.harpy.domain.timeBlock
import app.harpy.feature.bookings.atVenueOf
import app.harpy.feature.expenses.onOneLine
import app.harpy.feature.expenses.usualStart
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import kotlinx.serialization.Serializable

/*
 * What a booking's form does with the answers from Google Maps, kept apart from the screens so it
 * can be tested. web/site/js/sums/drives.js does the same.
 */

/** Where the harpist sets off from: what they told Harpy, or else where their trips start, or their own address. Blank when none of those will do. */
fun HarpyData.driveStart(): String =
    settings.startAddress.onOneLine().ifEmpty { listOf(usualStart(), settings.address.onOneLine()).firstOrNull { it.isOnAStreet() }.orEmpty() }

/** Trips often start at "Home", and invoices often have a PO box. Nobody can work out a drive from either. */
private fun String.isOnAStreet() = any { it in '0'..'9' } && !contains(BOX)

private val BOX = Regex("\\b(g?\\.?p\\.?\\s*o\\.?|post office|locked|private)\\s*(box|bag)\\b", RegexOption.IGNORE_CASE)

/** What to ask Google. [arrive] is in local minutes since 1970, as in a TimeBlock, and is null until somebody has chosen the day. */
@Serializable
data class DriveQuestion(val from: String, val to: String, val place: String = "", val arrive: Long? = null)

/** [drive] is null when Google knows no way to drive there. */
@Serializable
data class DriveAnswer(val question: DriveQuestion, val drive: Drive?)

/** One way, to the nearest minute and 100 metres, as Google Maps would show it. */
private val Drive.minutes: Int get() = (seconds + 30) / 60
private val Drive.kmTenths: Long get() = (metres + 50) / 100L

/** Nobody times a drive with a harp to the minute, so this allows up to the next five. */
val Drive.allowMinutes: Int get() = (seconds + 299) / 300 * 5

/** There and back, in tenths of a kilometre. */
val Drive.returnKmTenths: Long get() = (metres * 2L + 50) / 100

/** What the look-ups on a form have come to. It is kept with the form, so that turning the phone doesn't ask again. */
@Serializable
data class Lookup(
    /** Picked from Google's list, with its address still to come. */
    val choosing: FoundPlace? = null,
    /** The place that was picked, and the address it came with. */
    val place: String = "", val placeAddress: String = "",
    /** Where to work out the drive to. Blank until somebody has said on this form. */
    val to: String = "",
    val answer: DriveAnswer? = null,
    /** The harpist typed these figures on this form, so they stay. */
    val ownMinutes: Boolean = false, val ownKm: Boolean = false,
    /** What the harpist allowed for the drive the last time they played there. */
    val lastTime: Int = 0,
)

/** The booking on a form and its look-ups, which change together. */
data class PlaceForm(val booking: Booking, val lookup: Lookup)

/** [place] was picked from Google's list. A plain address isn't the name of a venue, so it only goes under Address. */
fun PlaceForm.choose(place: FoundPlace, underAddress: Boolean): PlaceForm {
    val name = if (place.named) place.name else ""
    // Travel that was typed before there was anywhere to go is for this place. Otherwise it was for the last one.
    val first = booking.address.isBlank() && lookup.to.isEmpty()
    return PlaceForm(
        booking.copy(venue = if (underAddress) booking.venue.ifBlank { name } else name, address = ""),
        Lookup(choosing = place, ownMinutes = lookup.ownMinutes && first, ownKm = lookup.ownKm && first),
    )
}

/** Google gave the [address] of the place that was picked. */
fun PlaceForm.found(address: String): PlaceForm {
    val place = lookup.choosing ?: return this
    val only = address.removePrefix("${place.name}, ")
    return PlaceForm(booking.copy(address = only), lookup.copy(choosing = null, place = place.id, placeAddress = only, to = only))
}

/** The harpist has finished typing the address. More about the place that was picked, such as which gate, leaves the drive as it is. */
fun PlaceForm.typedAddress(): PlaceForm {
    val address = booking.address.onOneLine()
    if (address == lookup.to || lookup.place.isNotEmpty() && lookup.placeAddress in address) return this
    val first = lookup.to.isEmpty()
    return copy(lookup = Lookup(to = address, ownMinutes = lookup.ownMinutes && first, ownKm = lookup.ownKm && first))
}

/** The venue was filled in from an earlier booking there, with the travel that was right for it then. */
fun PlaceForm.playedBefore(past: Booking) = PlaceForm(booking.atVenueOf(past), Lookup(to = past.address.onOneLine(), lastTime = past.travelMinutes))

/** What to ask Google now, or null when there is nothing to ask. */
fun PlaceForm.question(start: String, needsDate: Boolean): DriveQuestion? =
    if (start.isEmpty() || lookup.to.isEmpty()) null else DriveQuestion(start, lookup.to, lookup.place, if (needsDate) null else booking.timeBlock().arrive)

/** Fills in the travel, and leaves what the harpist typed. */
fun PlaceForm.answered(answer: DriveAnswer): PlaceForm {
    val drive = answer.drive ?: return copy(lookup = lookup.copy(answer = answer))
    return PlaceForm(
        booking.copy(
            travelMinutes = if (lookup.ownMinutes) booking.travelMinutes else drive.allowMinutes,
            returnKmTenths = if (lookup.ownKm) booking.returnKmTenths else drive.returnKmTenths,
        ),
        lookup.copy(answer = answer),
    )
}

/** Whether the form says something else than Google does. */
val PlaceForm.differs: Boolean get() = lookup.answer?.drive?.let { it.allowMinutes != booking.travelMinutes || it.returnKmTenths != booking.returnKmTenths } == true

/** The harpist would rather have Google's figures than their own. */
fun PlaceForm.useGoogles(): PlaceForm = lookup.answer?.let { copy(lookup = lookup.copy(ownMinutes = false, ownKm = false)).answered(it) } ?: this

/** What Google Maps said, beside the figures it was filled in from. */
fun Lookup.words(): String {
    val (question, drive) = answer ?: return ""
    if (drive == null) return "Google Maps knows no way to drive there. Check the address, or fill in the travel yourself."
    return listOfNotNull(
        "Google Maps says ${drive.minutes.asDuration()} and ${drive.kmTenths.asKm()} each way from ${question.from}.",
        when {
            question.arrive == null -> "That's without traffic. Choose the date to allow for it."
            drive.traffic -> "That's in the usual traffic, to be there by ${question.arrive.blockTime()}."
            else -> "That's without traffic."
        },
        "It only knew part of the address, so check that it's right.".takeIf { drive.endUnsure },
        "It only knew part of the address you set off from.".takeIf { drive.startUnsure },
        "Last time you allowed ${lastTime.asDuration()}.".takeIf { lastTime > drive.allowMinutes },
    ).joinToString(" ")
}

private const val WEEK = 7 * 24 * 60L
/** Somewhere to start, because Google wants to know when they leave and the form only knows when they arrive. */
private const val GUESS = 30
/** Traffic hardly changes in this many minutes. */
private const val CLOSE = 15
private const val SOON = 5

/**
 * When to leave to be there at [arrive] after driving for [minutes], in local minutes since 1970.
 * Google only knows the traffic to come, so a day that has gone is asked about as if it were still ahead.
 */
fun leavingAt(arrive: Long, minutes: Int, now: Long): Long {
    val leave = arrive - minutes
    return if (leave > now + SOON) leave else leave + ((now + SOON - leave) / WEEK + 1) * WEEK
}

/** Asks for the drive, and once more if it takes so long that they would leave in other traffic. */
fun GoogleMaps.answer(key: String, question: DriveQuestion, now: LocalDateTime = LocalDateTime.now(), zone: ZoneId = ZoneId.systemDefault()): DriveAnswer {
    val from = Stop(question.from)
    val to = Stop(question.to, question.place)
    val arrive = question.arrive ?: return DriveAnswer(question, drive(key, from, to))
    fun ask(minutes: Int): Drive? {
        val leave = leavingAt(arrive, minutes, now.toEpochSecond(ZoneOffset.UTC) / 60)
        return try {
            drive(key, from, to, LocalDateTime.ofEpochSecond(leave * 60, 0, ZoneOffset.UTC).atZone(zone).toInstant())
        } catch (e: MapsTrouble) {
            // It may have been the time that Google didn't like, and not the address.
            if (e.problem == MapsProblem.NOT_FOUND) drive(key, from, to) else throw e
        }
    }
    val first = ask(GUESS)
    if (first == null || !first.traffic || abs(first.minutes - GUESS) <= CLOSE) return DriveAnswer(question, first)
    return DriveAnswer(question, ask(first.minutes) ?: first)
}
