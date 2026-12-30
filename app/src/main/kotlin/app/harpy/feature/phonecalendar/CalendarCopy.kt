package app.harpy.feature.phonecalendar

import android.util.Log
import app.harpy.HarpyApp
import app.harpy.data.HarpyData
import app.harpy.domain.isActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

enum class CopyState { OFF, UP_TO_DATE, NOT_ALLOWED, CALENDAR_GONE, FAILED }

/** Keeps the chosen calendar in step with the bookings for as long as the app is running. Harpy is always the one that is right. */
class CalendarCopy(private val app: HarpyApp) {
    val store = LinkStore(app)
    val calendars = PhoneCalendars(app)

    private val current = MutableStateFlow(CopyState.OFF)
    val state: StateFlow<CopyState> = current.asStateFlow()
    private val rounds = MutableStateFlow(0)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(store.link, rounds) { link, _ -> link }
                .flatMapLatest { if (it.copying || it.leaving.isNotEmpty()) app.db.observe() else emptyFlow<HarpyData>().also { current.value = CopyState.OFF } }
                .collectLatest { data ->
                    delay(300) // Several changes in a row are copied once.
                    current.value = attempt(data)
                }
        }
    }

    /** Looks again, for changes made outside Harpy such as a permission or an event moved in the calendar. */
    fun again() = rounds.update { it + 1 }

    /** The restored bookings may be from another phone, or from before the calendar link existed. */
    suspend fun afterRestore() {
        app.db.settings().setCalendarKey(newCalendarKey())
        again()
    }

    private fun attempt(data: HarpyData): CopyState = try {
        copyBookings(data, store, calendars, LocalDate.now().toEpochDay())
    } catch (e: RuntimeException) {
        // Calendars differ between phones, and a bad answer from one must not stop the app.
        Log.w("Harpy", "Could not copy bookings to the calendar", e)
        CopyState.FAILED
    }
}

/** Tells one Harpy's events from another's, for people who share a calendar. Only used while the setting is still empty. */
fun newCalendarKey(): String = UUID.randomUUID().toString().take(8)

internal fun copyBookings(data: HarpyData, store: LinkStore, calendars: PhoneCalendars, today: Long): CopyState {
    val key = data.settings.calendarKey
    val link = store.link.value
    if (!link.copying && link.leaving.isEmpty()) return CopyState.OFF
    if (!calendars.canWrite) return CopyState.NOT_ALLOWED
    if (key.isBlank()) return CopyState.FAILED

    val present = calendars.all().map { it.ref }
    if (link.leaving.isNotEmpty()) {
        link.leaving.filter { it in present }.forEach { old ->
            calendars.own(old.id, key).forEach(calendars::remove)
            calendars.dropOwnCalendar(old)
        }
        store.update { it.copy(leaving = it.leaving - link.leaving) }
    }
    if (!link.copying) {
        store.copied = emptyMap()
        return CopyState.OFF
    }

    val target = link.target ?: if (link.ownCalendar) calendars.makeOwnCalendar()?.also { made -> store.update { if (it.ownCalendar) it.copy(target = made) else it } } else null
    if (target == null || (link.target != null && target !in present)) return CopyState.CALENDAR_GONE

    val oldKey = store.key
    if (oldKey != key) {
        // Another backup was restored: these copies were of bookings that are no longer here.
        if (oldKey.isNotEmpty()) calendars.own(target.id, oldKey).forEach(calendars::remove)
        store.key = key
        store.copied = emptyMap()
    }

    val there = calendars.own(target.id, key).associateBy { it.source }
    val wanted = data.bookingsToCopy(there.keys, today).associate { it.id to data.eventFor(it, link) } +
        data.timeOffToCopy(there.keys, today, link).associate { it.sourceId to data.eventFor(it, link) }
    there.values.filter { it.source !in wanted }.forEach(calendars::remove)

    val colours = calendars.colours(target)
    val before = store.copied
    val after = mutableMapOf<SourceId, Copied>()
    var failed = false
    wanted.forEach { (source, event) ->
        val own = there[source]
        val last = before[source]
        val written = when {
            own == null -> calendars.add(target.id, event, source.isTimeOff, colours)
            last == null || last.content != event.hashCode() || last.start != own.start || last.end != own.end -> calendars.change(own, event, colours)
            else -> last
        }
        if (written == null) failed = true else after[source] = written
    }
    store.copied = after
    return if (failed) CopyState.FAILED else CopyState.UP_TO_DATE
}
