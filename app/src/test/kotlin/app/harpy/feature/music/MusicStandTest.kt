package app.harpy.feature.music

import app.harpy.SampleData
import app.harpy.data.Sheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicStandTest {
    private val data = SampleData.create(20_000).copy(
        sheets = listOf(Sheet(1, 1, "a.pdf", 3, 0), Sheet(2, 1, "b.jpg", 1, 1), Sheet(3, 2, "c.pdf", 2, 0)),
    )

    @Test fun aSetListRunsOnFromSongToSong() {
        val pieces = data.piecesForSetList(1)
        assertEquals(listOf("Canon in D", "A Thousand Years", "Theme from their favourite film"), pieces.map { it.title })
        assertEquals(listOf(0 to 0, 0 to 1, 0 to 2, 0 to 0, 1 to 0, 2 to 0), pieces.pages().map { it.piece to it.page })
        assertEquals(listOf("a.pdf", "a.pdf", "a.pdf", "b.jpg", null, null), pieces.pages().map { it.sheet?.file })
        assertEquals(1, data.songsWithSheets(1))
    }

    @Test fun aTallPageIsReadInOverlappingParts() {
        assertEquals("fits", 1, partsOf(1000f, 1000f))
        assertEquals("a sliver over still counts as fitting", 1, partsOf(1010f, 1000f))
        assertEquals(2, partsOf(1500f, 1000f))
        assertEquals(3, partsOf(2600f, 1000f))
        assertEquals(1600f, partOffset(2, 2600f, 1000f), 0.01f)
        assertEquals("never past the foot of the page", 500f, partOffset(1, 1500f, 1000f), 0.01f)
        for (height in 1000..6000 step 37) {
            val parts = partsOf(height.toFloat(), 1000f)
            assertTrue("$height ends at the foot", partOffset(parts - 1, height.toFloat(), 1000f) >= height - 1000 - 20f)
        }
    }

    @Test fun turningGoesThroughEveryPartAndBack() {
        val parts = listOf(3, 1, 2)
        var place = Place(0)
        val seen = mutableListOf(place)
        repeat(7) { place = place.next(parts[place.page], 3); seen += place }
        assertEquals(listOf(0 to 0, 0 to 1, 0 to 2, 1 to 0, 2 to 0, 2 to 1, 2 to 1, 2 to 1), seen.map { it.page to it.part })
        val back = mutableListOf<Pair<Int, Int>>()
        repeat(6) { place = place.previous(parts[place.page]); back += place.page to minOf(place.part, parts[place.page] - 1) }
        assertEquals(listOf(2 to 0, 1 to 0, 0 to 2, 0 to 1, 0 to 0, 0 to 0), back)
    }

    @Test fun turningThePhoneNeverSkipsAPage() {
        // Part 3 of a page read in landscape, which upright fits all at once.
        assertEquals(Place(5), Place(4, 2).next(1, 9))
        assertEquals(Place(3, Place.LAST), Place(4, 2).previous(1))
    }
}
