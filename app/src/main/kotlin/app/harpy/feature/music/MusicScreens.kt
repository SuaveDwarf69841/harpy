package app.harpy.feature.music

import androidx.compose.runtime.Composable
import app.harpy.ui.ComingSoon
import app.harpy.ui.HarpyScope

/** Repertoire, searchable by title, composer, mood or occasion. */
@Composable
fun HarpyScope.MusicScreen() = ComingSoon("Music")

@Composable
fun HarpyScope.EditSongScreen(id: Long) = ComingSoon("Edit song", ::back)

/** What will be played at one booking, in order, with the client's requests. */
@Composable
fun HarpyScope.SetListScreen(bookingId: Long) = ComingSoon("Set list", ::back)
