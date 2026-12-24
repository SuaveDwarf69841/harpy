package app.harpy.feature.music

import app.harpy.data.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class RepertoireTest {
    private val songs = listOf(
        Song(1, "Après un rêve", "Gabriel Fauré", "Romantic, Drinks", 3, "Lever change in the last page"),
        Song(2, "Ave Maria", "Franz Schubert", "Ceremony, Sacred, romantic", 5),
        Song(3, "Carolan's Concerto", "Turlough O’Carolan", "Celtic, harbour cruise"),
        Song(4, "Ave Maria", "Charles Gounod", "Sacred"),
    )

    private fun List<Song>.ids() = map { it.id }

    @Test fun findsByAnyWordIgnoringAccentsAndApostrophes() {
        assertEquals(listOf(1L), songs.search("faure").ids())
        assertEquals(listOf(1L), songs.search("REVE gabriel").ids())
        assertEquals(listOf(3L), songs.search("carolans").ids())
        assertEquals(listOf(3L), songs.search("O'Carolan").ids())
        assertEquals("notes are searched too", listOf(1L), songs.search("lever").ids())
        assertEquals("tags are searched too", listOf(2L, 4L), songs.search("sacred").ids())
        assertEquals(4, songs.search("  ").size)
        assertEquals(0, songs.search("maria faure").size)
    }

    @Test fun everyChosenTagMustMatch() {
        assertEquals(listOf(1L, 2L), songs.search("", listOf("Romantic")).ids())
        assertEquals(listOf(2L), songs.search("", listOf("Romantic", "Ceremony")).ids())
        assertEquals(listOf(2L), songs.search("ave", listOf("Romantic")).ids())
        assertEquals("a tag must match whole", 0, songs.search("", listOf("Roman")).size)
    }

    @Test fun tagsAreTidied() {
        assertEquals(listOf("Pop", "Harbour cruise", "Film"), cleanTags(listOf("pop", " Pop ,Harbour cruise", "", "FILM", "harbour cruise")))
    }

    @Test fun tagsAreListedUnderTheirHeadings() {
        val inUse = songs.tagsInUse()
        assertEquals(listOf(TagGroup.OCCASION, TagGroup.MOOD, TagGroup.OWN), inUse.keys.toList())
        assertEquals(listOf("Ceremony", "Drinks"), inUse[TagGroup.OCCASION])
        assertEquals(listOf("Romantic", "Celtic", "Sacred"), inUse[TagGroup.MOOD])
        assertEquals(listOf("harbour cruise"), inUse[TagGroup.OWN])
    }

    @Test fun titledIsExact() {
        assertEquals(listOf(2L, 4L), songs.titled(" ave maria").ids())
        assertEquals(0, songs.titled("Ave").size)
    }
}
