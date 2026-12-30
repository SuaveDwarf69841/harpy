package app.harpy.feature.phonecalendar

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A calendar on the phone. The account is kept with the id, because Android can give a removed calendar's id to another one. */
@Serializable
data class CalendarRef(val id: Long, val account: String, val accountType: String)

/** What the harpist has chosen on the phone calendar screen. Everything is off until they turn it on. */
@Serializable
data class CalendarLink(
    val copying: Boolean = false,
    /** Where bookings go. Null while [ownCalendar] is still to be made. */
    val target: CalendarRef? = null,
    /** Use a calendar called Harpy that stays on this phone, instead of one of the harpist's own. */
    val ownCalendar: Boolean = false,
    /** From leaving home to getting back, instead of only the playing time. */
    val wholeBlock: Boolean = true,
    val names: Boolean = true,
    val venue: Boolean = true,
    val phone: Boolean = false,
    val notes: Boolean = false,
    val timeOff: Boolean = false,
    val email: Boolean = false,
    val music: Boolean = false,
    val fee: Boolean = false,
    /** Show events from the phone's other calendars in Harpy. */
    val reading: Boolean = false,
    val hidden: Set<Long> = emptySet(),
    /** Calendars used before, whose copies are still to be taken out. */
    val leaving: Set<CalendarRef> = emptySet(),
)

/** Every detail of a booking goes into its copy. */
val CalendarLink.copiesAll: Boolean get() = this == copyingAll()
fun CalendarLink.copyingAll(): CalendarLink = copy(wholeBlock = true, names = true, venue = true, phone = true, email = true, notes = true, music = true, fee = true)

/** The link after saving [new]. Copies are taken out of a calendar that is no longer used, unless [keepCopies]. */
fun CalendarLink.changedTo(new: CalendarLink, keepCopies: Boolean = false): CalendarLink {
    val before = target.takeIf { copying }
    val after = new.target.takeIf { new.copying }
    val left = before.takeIf { it != after && !keepCopies }
    return new.copy(leaving = (leaving + setOfNotNull(left)) - setOfNotNull(after))
}

/** What was last written for a booking or time off, so an event is only touched when something changed. */
@Serializable
data class Copied(val content: Int, val start: Long, val end: Long)

/**
 * Kept apart from the database on purpose. Calendar ids belong to one phone, so a backup restored to
 * another phone must not bring them along.
 */
class LinkStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("phone_calendar", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read("link") ?: CalendarLink())
    val link: StateFlow<CalendarLink> = state.asStateFlow()

    /** The screen and the copying both change this, so each change starts from the latest. */
    @Synchronized
    fun update(change: (CalendarLink) -> CalendarLink) {
        val link = change(state.value)
        prefs.edit { putString("link", Json.encodeToString(link)) }
        state.value = link
    }

    /** The key the copies were last made with. It changes only when a backup from elsewhere is restored. */
    var key: String
        get() = prefs.getString("key", null).orEmpty()
        set(value) = prefs.edit { putString("key", value) }

    var copied: Map<SourceId, Copied>
        get() = read("copied") ?: emptyMap()
        set(value) = prefs.edit { putString("copied", Json.encodeToString(value)) }

    private inline fun <reified T> read(key: String): T? =
        prefs.getString(key, null)?.let { runCatching { Json.decodeFromString<T>(it) }.getOrNull() }
}
