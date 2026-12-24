package app.harpy.feature.music

import app.harpy.SampleData
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.SetListItem
import app.harpy.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetListsTest {
    private val today = 20_000L
    private val data = SampleData.create(today)

    @Test fun totalsSayWhatTheyLeaveOut() {
        assertEquals(SetListTotals(songs = 3, minutes = 9, withoutLength = 1, requests = 3, notInRepertoire = 1), data.setListTotals(1))
        assertEquals("3 songs, 9 min, 1 not in your repertoire", data.setListSummary(1))
        assertEquals("Nothing on the set list yet", data.setListSummary(3))
        val unknown = data.copy(songs = listOf(Song(1, "Canon in D")), setListItems = listOf(SetListItem(1, 3, 1, "Canon in D")))
        assertEquals("no made-up length", "1 song", unknown.setListSummary(3))
    }

    @Test fun playingTimeRunsPastMidnight() {
        assertEquals(150, data.booking(1)!!.playingMinutes())
        assertEquals(120, data.booking(1)!!.copy(startMinute = 23 * 60, endMinute = 60).playingMinutes())
    }

    @Test fun lessonsAndCancelledBookingsStayOut() {
        assertEquals(listOf(1L, 4L, 3L), data.bookingsNeedingMusic(today).map { it.id })
        val recital = data.copy(setListItems = data.setListItems + SetListItem(9, 2, 2, "Clair de Lune"))
        assertEquals(listOf(1L, 2L, 4L, 3L), recital.bookingsNeedingMusic(today).map { it.id })
        val cancelled = data.copy(bookings = data.bookings.map { if (it.id == 1L) it.copy(status = BookingStatus.CANCELLED) else it })
        assertEquals(listOf(4L, 3L), cancelled.bookingsNeedingMusic(today).map { it.id })
        assertEquals(emptyList<Long>(), cancelled.earlierSetLists(today).map { it.id })
    }

    @Test fun finishedSetListsMoveToEarlier() {
        assertEquals(emptyList<Long>(), data.earlierSetLists(today).map { it.id })
        assertEquals(listOf(1L), data.earlierSetLists(today + 2).map { it.id })
    }

    @Test fun aCopyForgetsWhoAsked() {
        assertEquals(listOf(1L), data.setListsToCopy(3).map { it.id })
        assertEquals(emptyList<Long>(), data.setListsToCopy(1).map { it.id })
        val copy = data.copyOfSetList(1)
        assertEquals(listOf("Processional", "Signing", "Recessional"), copy.map { it.moment })
        assertEquals(true, copy.none { it.requestedByClient } && copy.all { it.id == 0L })
    }

    @Test fun aRequestFindsItsSongUnlessThereAreTwo() {
        assertEquals(1L, data.matchSong("canon in d ", null))
        assertNull(data.matchSong("Canon", null))
        val twins = data.copy(songs = listOf(Song(5, "Ave Maria", "Franz Schubert"), Song(6, "Ave Maria", "Charles Gounod")))
        assertNull(twins.matchSong("Ave Maria", null))
        assertEquals("a choice already made is kept", 6L, twins.matchSong("ave maria", 6))
    }

    @Test fun sharedTextKeepsPlayingNotesPrivate() {
        assertEquals(
            """
            Set list for Wedding, Priya Nair
            5 October 2024

            Processional: Canon in D (Johann Pachelbel)
            Signing: A Thousand Years (Christina Perri)
            Recessional: Theme from their favourite film
            """.trimIndent(),
            data.setListText(data.booking(1)!!),
        )
    }

    @Test fun movingKeepsEverythingElseInOrder() {
        assertEquals(listOf("b", "c", "a"), listOf("a", "b", "c").moved(0, 2))
        assertEquals(listOf("c", "a", "b"), listOf("a", "b", "c").moved(2, 0))
        assertEquals("a row that has gone is ignored", listOf("a", "b"), listOf("a", "b").moved(-1, 1))
    }

    @Test fun everyKindOfBookingIsCovered() = BookingType.entries.forEach { momentsFor(it) }
}
