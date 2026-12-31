package app.harpy.feature.bookings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.room.withTransaction
import app.harpy.data.Booking
import app.harpy.data.GENRES
import app.harpy.data.HarpyDb
import app.harpy.data.OwnGenre
import app.harpy.data.genreChoices
import app.harpy.data.genreList
import app.harpy.data.genreName
import app.harpy.ui.HarpyScope
import app.harpy.ui.ManyChips
import app.harpy.ui.SectionTitle

/** What music the client asked for, from a list that the harpist can add to. [onChange] is given the genres as the booking keeps them. */
@Composable
internal fun HarpyScope.GenreOfMusic(booking: Booking, onChange: (String) -> Unit) {
    // One that was just added or renamed shows at once. The records come back with it a moment later.
    var own by remember(data.ownGenres) { mutableStateOf(data.ownGenres) }
    // What the booking came with. One that has gone from the list since can be let go of and chosen again.
    var had by rememberSaveable { mutableStateOf(booking.genreList) }
    // The name of the one being edited, or nothing for a new one.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val listed = own.genreChoices()
    // As the list has them, which may have new capitals since.
    val chosen = booking.genreList.map { listed.called(it) ?: it }
    val choices = (listed + had + chosen).distinctBy { it.lowercase() }

    fun choose(genres: List<String>) = onChange(genres.distinctBy { it.lowercase() }.joinToString("\n"))
    fun add(genre: String) = choose(choices.filter { it == genre || it in chosen } + genre)
    fun change(edit: List<OwnGenre>.() -> List<OwnGenre>) {
        own = own.edit()
        write { changeOwnGenres(edit) }
    }

    SectionTitle("Genre of music")
    Text("What the client asked for. You can choose more than one.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    ManyChips(choices, { it in chosen }, { it }, { if (it in chosen) choose(chosen - it) else add(it) }) { AddChip("Add genre") { editing = "" } }
    val theirs = chosen.filter { it in listed && it !in GENRES }
    if (theirs.isNotEmpty()) Column { theirs.forEach { TextButton(onClick = { editing = it }) { Text("Rename or delete “$it”") } } }
    editing?.let { old ->
        OwnNameDialog(
            "genre", "Genre", example = "bossa nova", KeyboardCapitalization.Sentences, old, start = old, listed::called, past = emptyList(),
            onSave = { typed ->
                editing = null
                val name = genreName(typed)
                val known = listed.called(name)
                if (old.isNotEmpty()) {
                    change { renaming(old, name) }
                    had = had.without(old)
                    choose(chosen.map { if (it == old) name else it })
                } else {
                    if (known == null) change { adding(name) }
                    add(known ?: name)
                }
            },
            onDelete = {
                editing = null
                // A booking that was saved with it keeps it, and this may be one of them.
                if (booking.id == 0L || had.called(old) == null) {
                    had = had.without(old)
                    choose(chosen - old)
                }
                delete("Genre, $old") { bookings().run { deleteOwnGenres(ownGenres().filter { it.isCalled(old) }) } }
            },
            onClose = { editing = null },
        )
    }
}

private fun List<String>.called(name: String): String? = genreName(name).let { wanted -> firstOrNull { it.equals(wanted, ignoreCase = true) } }
private fun List<String>.without(name: String): List<String> = filterNot { it.equals(name, ignoreCase = true) }
private fun OwnGenre.isCalled(other: String) = genreName(name).equals(other, ignoreCase = true)

/** The list with a new genre at the end. */
internal fun List<OwnGenre>.adding(name: String): List<OwnGenre> = this + OwnGenre(name = name, position = (maxOfOrNull { it.position } ?: -1) + 1)

/** One that was added on two devices is there twice, and both take the new name. */
internal fun List<OwnGenre>.renaming(old: String, name: String): List<OwnGenre> = map { if (it.isCalled(old)) it.copy(name = name) else it }

internal suspend fun HarpyDb.changeOwnGenres(edit: List<OwnGenre>.() -> List<OwnGenre>) = withTransaction { bookings().saveOwnGenres(bookings().ownGenres().edit()) }
