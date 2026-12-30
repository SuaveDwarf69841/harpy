package app.harpy.feature.phonecalendar

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Colors
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** A calendar the phone knows about, from Google, Samsung or anywhere else. */
data class PhoneCalendar(val ref: CalendarRef, val name: String, val writable: Boolean, val visible: Boolean) {
    val id: Long get() = ref.id
    val isLocal: Boolean get() = ref.accountType == CalendarContract.ACCOUNT_TYPE_LOCAL

    /** "you@example.com", or that it stays on the phone. */
    val where: String get() = if (isLocal) "On this phone" else ref.account
}

/** Something in another calendar. Times are minutes since the epoch, local time, like a TimeBlock. */
data class PhoneEvent(
    val eventId: Long, val title: String, val start: Long, val end: Long, val allDay: Boolean, val busy: Boolean,
    val calendar: String, val beginMillis: Long, val endMillis: Long,
    /** As the phone's calendar app shows it, or 0 when that isn't known. */
    val colour: Int = 0,
    val location: String = "",
)

/** One of Harpy's own events, found by its mark. */
data class OwnEvent(val eventId: Long, val source: SourceId, val start: Long, val end: Long)

/**
 * The phone's own calendar store, which Google Calendar, Samsung Calendar and the rest all share.
 * Google's part of it syncs to the account by itself. Every change here first checks the event's mark,
 * so nothing Harpy didn't make can be changed or deleted.
 */
class PhoneCalendars(private val context: Context) {
    private val resolver get() = context.contentResolver

    val canRead: Boolean get() = has(Manifest.permission.READ_CALENDAR)
    val canWrite: Boolean get() = canRead && has(Manifest.permission.WRITE_CALENDAR)

    private fun has(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun all(): List<PhoneCalendar> = if (!canRead) emptyList() else query(
        Calendars.CONTENT_URI,
        arrayOf(Calendars._ID, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE, Calendars.CALENDAR_DISPLAY_NAME, Calendars.CALENDAR_ACCESS_LEVEL, Calendars.VISIBLE),
        order = "${Calendars.ACCOUNT_NAME}, ${Calendars.CALENDAR_DISPLAY_NAME}",
    ) {
        PhoneCalendar(
            CalendarRef(getLong(0), text(1), text(2)), text(3).ifBlank { text(1) },
            writable = getInt(4) >= Calendars.CAL_ACCESS_CONTRIBUTOR, visible = getInt(5) != 0,
        )
    }

    /** Events from other calendars between two days, both included. Harpy's own copies are left out. */
    fun events(firstDay: Long, lastDay: Long, hidden: Set<Long>, key: String): List<PhoneEvent> {
        if (!canRead) return emptyList()
        val zone = ZoneId.systemDefault()
        val uri = Instances.CONTENT_URI.buildUpon().let {
            // A day either side, because all-day events are stored in UTC.
            ContentUris.appendId(it, millis((firstDay - 1) * DAY, zone))
            ContentUris.appendId(it, millis((lastDay + 2) * DAY, zone))
            it.build()
        }
        val rows = query(
            uri,
            arrayOf(
                Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.AVAILABILITY, Instances.CALENDAR_ID,
                Instances.CALENDAR_DISPLAY_NAME, Instances.STATUS, Instances.SELF_ATTENDEE_STATUS, Instances.DESCRIPTION, Instances.CUSTOM_APP_PACKAGE, Instances.VISIBLE,
                Instances.DISPLAY_COLOR, Instances.EVENT_LOCATION,
            ),
        ) {
            val own = text(11) == context.packageName || sourceIn(getString(10), key) != null
            val off = getLong(6) in hidden || (!isNull(12) && getInt(12) == 0) || (!isNull(8) && getInt(8) == Events.STATUS_CANCELED) ||
                getInt(9) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
            if (own || off) return@query null
            val allDay = getInt(4) != 0
            // All-day events run from midnight to midnight in UTC, whatever zone the phone is in.
            val from = if (allDay) ZoneOffset.UTC else zone
            PhoneEvent(
                getLong(0), text(1).ifBlank { "Untitled event" }, localMinutes(getLong(2), from), localMinutes(getLong(3), from), allDay,
                busy = !allDay && getInt(5) != Events.AVAILABILITY_FREE, calendar = text(7), beginMillis = getLong(2), endMillis = getLong(3),
                colour = if (isNull(13)) 0 else getInt(13), location = text(14),
            )
        }
        return rows.filterNotNull().filter { it.end > firstDay * DAY && it.start < (lastDay + 1) * DAY }.sortedWith(compareBy({ !it.allDay }, { it.start }))
    }

    /** Harpy's own events in a calendar. If someone has duplicated one by hand, only the oldest counts and the rest are left alone. */
    fun own(calendarId: Long, key: String): List<OwnEvent> {
        if (key.isBlank()) return emptyList()
        return query(
            Events.CONTENT_URI, arrayOf(Events._ID, Events.DESCRIPTION, Events.DTSTART, Events.DTEND),
            where = "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0 AND ${Events.DESCRIPTION} LIKE ?", args = arrayOf("$calendarId", "%[Harpy $key-%"), order = Events._ID,
        ) { sourceIn(getString(1), key)?.let { OwnEvent(getLong(0), it, getLong(2), getLong(3)) } }.filterNotNull().distinctBy { it.source }
    }

    /** The colours an account allows for its events, by the names it gives them. Empty for a calendar that takes any colour, such as one kept on the phone. */
    fun colours(account: CalendarRef): Map<String, Int> = query(
        Colors.CONTENT_URI, arrayOf(Colors.COLOR_KEY, Colors.COLOR),
        where = "${Colors.ACCOUNT_NAME} = ? AND ${Colors.ACCOUNT_TYPE} = ? AND ${Colors.COLOR_TYPE} = ${Colors.TYPE_EVENT}", args = arrayOf(account.account, account.accountType),
    ) { text(0) to getInt(1) }.toMap()

    /** Returns what was written, or null if the calendar refused it. [colours] are the ones to choose from, if there is a choice. */
    fun add(calendarId: Long, event: EventText, allDay: Boolean, colours: Map<String, Int> = emptyMap()): Copied? {
        val values = values(event, allDay).apply { put(Events.CALENDAR_ID, calendarId) }
        return withColour(event, colours, values) { resolver.insert(Events.CONTENT_URI, it) }?.let { event.asCopied(values) }
    }

    fun change(own: OwnEvent, event: EventText, colours: Map<String, Int> = emptyMap()): Copied? {
        val values = values(event, own.source.isTimeOff)
        val changed = withColour(event, colours, values) { resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, own.eventId), it, null, null) }
        return event.asCopied(values).takeIf { changed > 0 }
    }

    /** The colour is a nicety, so a calendar that won't have it still gets the event. */
    private fun <T> withColour(event: EventText, colours: Map<String, Int>, values: ContentValues, write: (ContentValues) -> T): T {
        if (event.colour == 0) return write(values)
        val coloured = ContentValues(values).apply {
            if (colours.isEmpty()) put(Events.EVENT_COLOR, event.colour)
            else put(Events.EVENT_COLOR_KEY, if (event.googleColour in colours) event.googleColour else colours.minBy { apart(it.value, event.colour) }.key)
        }
        return try { write(coloured) } catch (_: IllegalArgumentException) { write(values) }
    }

    private fun apart(a: Int, b: Int): Int = listOf(16, 8, 0).sumOf { shift -> ((a shr shift and 0xFF) - (b shr shift and 0xFF)).let { it * it } }

    fun remove(own: OwnEvent) {
        resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, own.eventId), null, null)
    }

    /** A calendar called Harpy that belongs to no account, so it never leaves the phone. Every calendar app can show it. */
    fun makeOwnCalendar(): CalendarRef? {
        all().firstOrNull { it.ref.isOwnCalendar }?.let { return it.ref }
        val values = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, OWN)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, OWN)
            put(Calendars.CALENDAR_DISPLAY_NAME, OWN)
            put(Calendars.CALENDAR_COLOR, 0xFF1E4E86.toInt())
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.OWNER_ACCOUNT, OWN)
            put(Calendars.CALENDAR_TIME_ZONE, ZoneId.systemDefault().id)
            put(Calendars.VISIBLE, 1)
            put(Calendars.SYNC_EVENTS, 1)
        }
        return resolver.insert(ownCalendars(), values)?.let { CalendarRef(ContentUris.parseId(it), OWN, CalendarContract.ACCOUNT_TYPE_LOCAL) }
    }

    /** Takes the Harpy calendar away again, unless the harpist has put something of their own in it. */
    fun dropOwnCalendar(ref: CalendarRef) {
        if (!ref.isOwnCalendar || all().none { it.ref == ref }) return
        val left = query(Events.CONTENT_URI, arrayOf(Events._ID), "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0", arrayOf("${ref.id}")) { getLong(0) }
        if (left.isEmpty()) resolver.delete(ownCalendars(), "${Calendars._ID} = ?", arrayOf("${ref.id}"))
    }

    /** Android lets an app add or remove whole calendars only when it names the account, which here is Harpy's own. */
    private fun ownCalendars(): Uri = Calendars.CONTENT_URI.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, OWN)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()

    private fun values(event: EventText, allDay: Boolean): ContentValues {
        // Android keeps whole days from midnight to midnight in UTC, whatever zone the phone is in.
        val zone = if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        return ContentValues().apply {
            put(Events.TITLE, event.title)
            put(Events.EVENT_LOCATION, event.location)
            put(Events.DESCRIPTION, event.description)
            put(Events.DTSTART, millis(event.start, zone))
            put(Events.DTEND, millis(event.end, zone))
            put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else zone.id)
            // In case a booking was made all-day or repeating in the calendar, which these times would not fit.
            put(Events.ALL_DAY, if (allDay) 1 else 0)
            putNull(Events.RRULE)
            putNull(Events.DURATION)
            put(Events.STATUS, if (event.tentative) Events.STATUS_TENTATIVE else Events.STATUS_CONFIRMED)
            put(Events.AVAILABILITY, if (allDay) Events.AVAILABILITY_FREE else Events.AVAILABILITY_BUSY)
            put(Events.CUSTOM_APP_PACKAGE, context.packageName)
        }
    }

    private fun EventText.asCopied(values: ContentValues) = Copied(hashCode(), values.getAsLong(Events.DTSTART), values.getAsLong(Events.DTEND))

    private fun <T> query(uri: Uri, columns: Array<String>, where: String? = null, args: Array<String>? = null, order: String? = null, read: Cursor.() -> T): List<T> =
        resolver.query(uri, columns, where, args, order)?.use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.read()) } }.orEmpty()

    private fun Cursor.text(column: Int): String = getString(column).orEmpty()

    companion object {
        const val OWN = "Harpy"
        private const val DAY = 24 * 60L

        fun millis(localMinutes: Long, zone: ZoneId): Long =
            LocalDateTime.ofEpochSecond(localMinutes * 60, 0, ZoneOffset.UTC).atZone(zone).toInstant().toEpochMilli()

        fun localMinutes(millis: Long, zone: ZoneId): Long =
            Math.floorDiv(Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime().toEpochSecond(ZoneOffset.UTC), 60L)
    }
}

val CalendarRef.isOwnCalendar: Boolean get() = accountType == CalendarContract.ACCOUNT_TYPE_LOCAL && account == PhoneCalendars.OWN
