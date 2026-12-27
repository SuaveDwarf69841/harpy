package app.harpy.feature.expenses

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.HarpyData
import app.harpy.data.Trip

/*
 * Trip.kmTenths is always the whole drive, and everything that adds up kilometres uses it as it is.
 * The form asks for the distance each way on a return trip, because that is what a map shows.
 */

/** How far it is each way on a return trip, to the nearest 100 m, or the whole drive on any other. */
val Trip.legTenths: Long get() = if (returnTrip == true) (kmTenths + 1) / 2 else kmTenths

fun Trip.withLeg(tenths: Long): Trip = copy(kmTenths = if (returnTrip == true) tenths * 2 else tenths)

/**
 * Changes between one way and return. It is still as far each way, so the total changes. A trip from
 * before Harpy asked keeps its total, because the form used to ask for the whole drive.
 */
fun Trip.withReturn(back: Boolean): Trip = if (returnTrip == null) copy(returnTrip = back) else copy(returnTrip = back).withLeg(legTenths)

/** "Home to Fremantle", or nothing when it doesn't say where it ended. */
val Trip.route: String get() = listOf(fromPlace, toPlace).filter { it.isNotBlank() }.joinToString(" to ").takeIf { toPlace.isNotBlank() }.orEmpty()

/** "Return", "One way", or nothing when it was logged before Harpy asked. */
val Trip.wayLabel: String get() = when (returnTrip) { true -> "Return"; false -> "One way"; null -> "" }

/** Tidied for saving, with each address on one line. */
fun Trip.trimmed() = copy(purpose = purpose.trim(), fromPlace = fromPlace.onOneLine(), toPlace = toPlace.onOneLine(), car = car.trim())

/** Addresses are often typed over a few lines. */
private fun String.onOneLine() = lines().map { it.trim().trimEnd(',') }.filter { it.isNotEmpty() }.joinToString(", ")

private fun String.isSame(other: String) = onOneLine().equals(other.onOneLine(), ignoreCase = true)

/** Up to three different trips that were not for a booking, such as a regular rehearsal, newest first. */
fun HarpyData.pastTrips(typed: String): List<Trip> = trips
    .filter { it.bookingId == null && it.purpose.contains(typed.trim(), ignoreCase = true) }
    .distinctBy { it.purpose.trim().lowercase() to it.toPlace.trim().lowercase() }
    .take(3)

/** Every car named so far, the usual one first. */
fun HarpyData.knownCars(): List<String> =
    (listOf(settings.defaultCar) + trips.map { it.car }).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

/** Bookings that have happened, were probably driven to, and have no trip yet. Newest first. [skipped] brings back the ones marked as not driven. */
fun HarpyData.bookingsWithoutTrip(today: Long, skipped: Boolean = false): List<Booking> {
    val logged = trips.mapNotNull { it.bookingId }.toSet()
    return bookings.filter {
        it.date <= today && it.id !in logged && (skipped || !it.tripSkipped) && (it.status == BookingStatus.CONFIRMED || it.status == BookingStatus.COMPLETED) &&
            (it.returnKmTenths > 0 || it.venue.isNotBlank() || it.address.isNotBlank())
    }.sortedByDescending { it.date }
}

/** Where most of the last three trips there and back began. One night away doesn't change it, and typing a new address twice does. */
fun HarpyData.usualStart(): String {
    val starts = trips.asSequence().filter { it.returnTrip != false && it.fromPlace.isNotBlank() }.take(3).map { it.fromPlace.onOneLine() }.toList()
    return starts.groupBy { it.lowercase() }.values.maxByOrNull { it.size }?.first() ?: "Home"
}

/** Up to three places to start from that match what is being typed: the business's own address, then the latest starts. Ends are only searched once something is typed. */
fun HarpyData.startsLike(typed: String, not: String = ""): List<String> =
    matching(typed, not, listOf(settings.address) + trips.map { it.fromPlace } + if (typed.isBlank()) emptyList() else trips.map { it.toPlace })

/** Up to three places to end at that match what is being typed. Bookings and clients are only searched once something is. */
fun HarpyData.endsLike(typed: String, booking: Booking?, not: String = ""): List<String> {
    val known = if (typed.isBlank()) emptyList() else bookings.sortedByDescending { it.date }.map { it.place } + clients.map { it.address }
    return matching(typed, not, listOfNotNull(booking?.place, client(booking?.clientId)?.address) + trips.map { it.toPlace } + known + trips.map { it.fromPlace })
}

private fun matching(typed: String, not: String, places: List<String>): List<String> = places.asSequence()
    .map { it.onOneLine() }
    .filter { it.isNotEmpty() && it.contains(typed.onOneLine(), ignoreCase = true) && !it.isSame(typed) && !it.isSame(not) }
    .distinctBy { it.lowercase() }
    .take(3).toList()

/** The latest trip there and back to the same place, for a booking that doesn't say how far away it is. One from the usual start comes first. */
fun HarpyData.earlierTripTo(booking: Booking): Trip? {
    if (booking.place.isBlank()) return null
    val there = trips.filter { trip -> trip.kmTenths > 0 && trip.returnTrip != false && listOf(booking.place, booking.venue, booking.address).any { it.isNotBlank() && it.isSame(trip.toPlace) } }
    if (there.isEmpty()) return null
    val start = usualStart()
    return there.firstOrNull { it.fromPlace.isSame(start) } ?: there.first()
}

private val Booking.place: String get() = listOf(venue, address).map { it.onOneLine() }.filter { it.isNotEmpty() }.joinToString(", ")

/** What a trip logged for a booking should say once the booking is put right, where it still says what the booking did. */
fun Trip.following(before: Booking, after: Booking): Trip = copy(
    date = if (date == before.date) after.date else date,
    toPlace = if (before.place.isNotEmpty() && after.place.isNotEmpty() && toPlace.isSame(before.place)) after.place else toPlace,
    kmTenths = if (after.returnKmTenths > 0 && kmTenths == before.returnKmTenths) after.returnKmTenths else kmTenths,
)

/** A trip there and back, because that is how a booking's distance is entered. A distance from an earlier trip comes with where that one began. */
fun HarpyData.tripFrom(booking: Booking): Trip {
    val earlier = if (booking.returnKmTenths > 0) null else earlierTripTo(booking)
    return Trip(
        date = booking.date,
        purpose = titleOf(booking),
        fromPlace = earlier?.fromPlace?.ifBlank { null } ?: usualStart(),
        toPlace = booking.place,
        kmTenths = earlier?.kmTenths ?: booking.returnKmTenths,
        car = knownCars().firstOrNull().orEmpty(),
        bookingId = booking.id,
        returnTrip = true,
    )
}
