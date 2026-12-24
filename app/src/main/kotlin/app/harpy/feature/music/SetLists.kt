package app.harpy.feature.music

import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.data.SetListItem
import app.harpy.domain.asDuration
import app.harpy.domain.asLongDate
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.domain.upcoming

/** What a set list adds up to. [minutes] leaves out the [withoutLength] songs whose length isn't known. */
data class SetListTotals(val songs: Int, val minutes: Int, val withoutLength: Int, val requests: Int, val notInRepertoire: Int)

fun HarpyData.setListTotals(bookingId: Long): SetListTotals {
    val items = setListFor(bookingId)
    val lengths = items.map { song(it.songId)?.minutes ?: 0 }
    return SetListTotals(items.size, lengths.sum(), lengths.count { it == 0 }, items.count { it.requestedByClient }, items.count { it.songId == null })
}

/** One line about a booking's set list, such as "3 songs, 9 min, 1 not in your repertoire". */
fun HarpyData.setListSummary(bookingId: Long): String {
    val totals = setListTotals(bookingId)
    if (totals.songs == 0) return "Nothing on the set list yet"
    return listOfNotNull(
        songCount(totals.songs),
        totals.minutes.takeIf { it > 0 }?.asDuration(),
        totals.notInRepertoire.takeIf { it > 0 }?.let { "$it not in your repertoire" },
    ).joinToString(", ")
}

/** How long the harpist is booked to play. */
fun Booking.playingMinutes(): Int = timeBlock().let { (it.end - it.start).toInt() }

/** Bookings to choose music for, soonest first. Lessons are left out unless they already have a set list. */
fun HarpyData.bookingsNeedingMusic(today: Long): List<Booking> =
    bookings.upcoming(today).filter { it.type != BookingType.LESSON || setListFor(it.id).isNotEmpty() }

/** Finished bookings that have a set list, latest first. */
fun HarpyData.earlierSetLists(today: Long): List<Booking> {
    val ahead = bookings.upcoming(today).map { it.id }.toSet()
    return bookings.filter { it.isActive && it.id !in ahead && setListFor(it.id).isNotEmpty() }.sortedByDescending { it.timeBlock().start }
}

/** Bookings with this song on their set list, latest first. */
fun HarpyData.bookingsWith(songId: Long): List<Booking> {
    val ids = setListItems.filter { it.songId == songId }.map { it.bookingId }.toSet()
    return bookings.filter { it.id in ids && it.isActive }.sortedByDescending { it.timeBlock().start }
}

/** Set lists that can be copied to [bookingId], latest first. */
fun HarpyData.setListsToCopy(bookingId: Long): List<Booking> =
    bookings.filter { it.id != bookingId && setListFor(it.id).isNotEmpty() }.sortedByDescending { it.timeBlock().start }

/** The songs and their moments, but not who asked for them: that belonged to the other client. */
fun HarpyData.copyOfSetList(fromBookingId: Long): List<SetListItem> =
    setListFor(fromBookingId).map { it.copy(id = 0, requestedByClient = false) }

/**
 * The repertoire song an item called [title] should point to: the one it has already, or the only
 * one with that title. Null when there is none, or when there are several and the harpist must pick.
 */
fun HarpyData.matchSong(title: String, currentSongId: Long?): Long? {
    val matches = songs.titled(title)
    return (matches.firstOrNull { it.id == currentSongId } ?: matches.singleOrNull())?.id
}

/** Usual names for the parts of each kind of booking, offered when saying where a song is played. */
fun momentsFor(type: BookingType): List<String> = when (type) {
    BookingType.WEDDING -> listOf("Prelude", "Processional", "Signing", "Recessional", "Drinks", "Dinner")
    BookingType.FUNERAL -> listOf("Arrival", "Entrance", "Reflection", "Farewell")
    BookingType.EVENT, BookingType.OTHER -> listOf("Arrival", "Drinks", "Dinner", "Background")
    BookingType.LESSON -> emptyList()
}

/** The set list as a message to the client. Playing notes stay private. */
fun HarpyData.setListText(booking: Booking): String {
    val lines = setListFor(booking.id).map { item ->
        val composer = song(item.songId)?.composer.orEmpty()
        (if (item.moment.isBlank()) "" else "${item.moment}: ") + item.title + if (composer.isBlank()) "" else " ($composer)"
    }
    return (listOf("Set list for ${titleOf(booking)}", booking.date.asLongDate(), "") + lines).joinToString("\n")
}
