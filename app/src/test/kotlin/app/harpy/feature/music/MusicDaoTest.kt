package app.harpy.feature.music

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.harpy.data.Booking
import app.harpy.data.HarpyDb
import app.harpy.data.SetListItem
import app.harpy.data.Song
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MusicDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), HarpyDb::class.java).build()
    private val music = db.music()

    @After fun close() = db.close()

    private fun item(title: String, songId: Long? = null) = SetListItem(bookingId = 0, title = title, songId = songId)
    private suspend fun titles(booking: Long) = db.load().setListFor(booking).map { it.title }

    @Test fun newItemsGoAtTheEndOfTheirOwnSetList() = runBlocking {
        val first = db.bookings().save(Booking(date = 1))
        val second = db.bookings().save(Booking(date = 2))
        music.addItems(first, listOf(item("A"), item("B")))
        music.addItems(second, listOf(item("X")))
        music.addItems(first, listOf(item("C")))
        assertEquals(listOf("A", "B", "C"), titles(first))
        assertEquals(listOf(0, 1, 2), db.load().setListFor(first).map { it.position })
        assertEquals(listOf("X"), titles(second))
    }

    @Test fun reorderingDoesNotBringBackARemovedSong() = runBlocking {
        val booking = db.bookings().save(Booking(date = 1))
        music.addItems(booking, listOf(item("A"), item("B"), item("C")))
        val (a, b, c) = db.load().setListFor(booking)
        music.delete(b)
        music.reorder(listOf(c.id, b.id, a.id))
        assertEquals(listOf("C", "A"), titles(booking))
    }

    @Test fun correctingATitleReachesSetListsAndDeletingKeepsIt() = runBlocking {
        val booking = db.bookings().save(Booking(date = 1))
        val song = music.save(Song(title = "Cannon in D"))
        music.addItems(booking, listOf(item("Cannon in D", song), item("Cannon in D")))
        assertEquals(song, music.save(Song(song, "Canon in D")))
        assertEquals("only linked items change", listOf("Canon in D", "Cannon in D"), titles(booking))
        music.delete(db.load().song(song)!!)
        assertEquals(listOf("Canon in D", "Cannon in D"), titles(booking))
        assertNull(db.load().setListFor(booking).first().songId)
    }

    @Test fun aRequestCanJoinTheRepertoire() = runBlocking {
        val booking = db.bookings().save(Booking(date = 1))
        music.addItems(booking, listOf(item("Their song")))
        val id = music.addToRepertoire(db.load().setListFor(booking).single().copy(moment = "Signing"))
        assertEquals("Their song", db.load().song(id)!!.title)
        assertEquals(id to "Signing", db.load().setListFor(booking).single().let { it.songId to it.moment })
    }
}
