package app.harpy.feature.music

import app.harpy.data.Song
import java.text.Normalizer

/*
 * Finding songs. A song's moods, styles and occasions are all plain tags in one field, so the
 * groups below only decide which heading a tag is listed under.
 */

enum class TagGroup(val label: String, val common: List<String>) {
    OCCASION(
        "Occasion",
        listOf("Ceremony", "Prelude", "Processional", "Signing", "Recessional", "Drinks", "Dinner", "Background", "Funeral", "Christmas"),
    ),
    MOOD(
        "Mood and style",
        listOf("Romantic", "Joyful", "Calm", "Reflective", "Elegant", "Lively", "Classical", "Celtic", "Folk", "Pop", "Film", "Jazz", "Sacred"),
    ),
    OWN("Your own tags", emptyList()),
}

// Before COMMON_TAGS, which is made with it.
private val MARKS = Regex("[\\p{M}'’‘`]")
private val COMMON_TAGS = TagGroup.entries.flatMap { it.common }.associateBy { it.searchable() }

private fun groupOf(tag: String): TagGroup = TagGroup.entries.firstOrNull { tag in it.common } ?: TagGroup.OWN

/** Drops blanks and repeats, and spells common tags the usual way: "pop, Pop , harbour" gives Pop and harbour. */
fun cleanTags(tags: List<String>): List<String> =
    tags.flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
        .map { COMMON_TAGS[it.searchable()] ?: it }.distinctBy { it.searchable() }

/** Tags on at least one of these songs, under their headings. Common tags keep their usual order. */
fun List<Song>.tagsInUse(): Map<TagGroup, List<String>> =
    cleanTags(flatMap { it.tagList }).groupBy { groupOf(it) }.toSortedMap()
        .mapValues { (group, tags) -> if (group == TagGroup.OWN) tags.sortedBy { it.searchable() } else group.common.filter { it in tags } }

/** Lower case without accents or apostrophes, so "faure" finds "Fauré" and "carolans" finds "Carolan's". */
fun String.searchable(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD).replace(MARKS, "").lowercase().trim()

/** Songs that have every one of [tags] and every word of [text] somewhere in the title, composer, tags or notes. */
fun List<Song>.search(text: String, tags: Collection<String> = emptyList()): List<Song> {
    val words = text.searchable().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val wanted = tags.map { it.searchable() }
    return filter { song ->
        val has = song.tagList.map { it.searchable() }
        val all = "${song.title} ${song.composer} ${song.tags} ${song.notes}".searchable()
        has.containsAll(wanted) && words.all { it in all }
    }
}

/** What was typed in a search box, as a title. Nobody bothers with capitals when searching. */
fun String.asTitle(): String = trim().split(Regex("\\s+")).joinToString(" ").let { words ->
    if (words != words.lowercase()) words else words.split(" ").joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
}

/** Songs with this exact title, ignoring case and accents. There can be two, such as Schubert's and Gounod's Ave Maria. */
fun List<Song>.titled(title: String): List<Song> = title.searchable().let { wanted -> filter { it.title.searchable() == wanted } }

fun songCount(count: Int): String = if (count == 1) "1 song" else "$count songs"
