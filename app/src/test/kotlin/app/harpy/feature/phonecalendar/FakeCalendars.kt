package app.harpy.feature.phonecalendar

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import java.time.LocalDateTime
import java.time.ZoneId

/** Stands in for the phone's calendar store, with the rules of the real one that matter here. */
class FakeCalendars : ContentProvider() {
    val db: SQLiteDatabase = SQLiteDatabase.create(null).apply {
        execSQL(
            "CREATE TABLE calendars (_id INTEGER PRIMARY KEY, account_name TEXT, account_type TEXT, name TEXT, calendar_displayName TEXT, calendar_color INTEGER, " +
                "calendar_access_level INTEGER, ownerAccount TEXT, calendar_timezone TEXT, visible INTEGER, sync_events INTEGER)",
        )
        execSQL(
            "CREATE TABLE events (_id INTEGER PRIMARY KEY AUTOINCREMENT, calendar_id INTEGER, title TEXT, eventLocation TEXT, description TEXT, dtstart INTEGER, dtend INTEGER, " +
                "eventTimezone TEXT, allDay INTEGER DEFAULT 0, rrule TEXT, duration TEXT, eventStatus INTEGER, availability INTEGER DEFAULT 0, " +
                "selfAttendeeStatus INTEGER DEFAULT 0, customAppPackage TEXT, deleted INTEGER DEFAULT 0, eventColor INTEGER, eventColor_index TEXT, displayColor INTEGER)",
        )
        execSQL("CREATE TABLE colors (_id INTEGER PRIMARY KEY AUTOINCREMENT, account_name TEXT, account_type TEXT, color_type INTEGER, color_index TEXT, color INTEGER)")
    }

    /** Events added, changed or deleted by the app since this was last set to 0. */
    var writes = 0
    var refusesColours = false

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor = when (uri.pathSegments[0]) {
        "calendars" -> db.query("calendars", columns, where, args, null, null, order)
        "events" -> db.query("events", columns, where, args, null, null, order)
        "colors" -> db.query("colors", columns, where, args, null, null, order)
        "instances" -> {
            val (begin, end) = uri.pathSegments.takeLast(2)
            db.rawQuery(
                "SELECT ${columns!!.joinToString()} FROM (SELECT e.*, e._id AS event_id, e.dtstart AS `begin`, e.dtend AS `end`, c.calendar_displayName, c.visible " +
                    "FROM events e JOIN calendars c ON c._id = e.calendar_id WHERE e.deleted = 0 AND e.dtstart <= $end AND e.dtend >= $begin)", null,
            )
        }
        else -> error("Unexpected $uri")
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        if (uri.pathSegments[0] == "calendars") {
            require(uri.getBooleanQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, false) && uri.getQueryParameter("account_type") == "LOCAL") { "Only sync adapters may add calendars" }
            return ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, db.insertOrThrow("calendars", null, values))
        }
        require(values!!.getAsLong("dtstart") != null && values.getAsLong("dtend") != null && values.getAsString("eventTimezone") != null) { "Incomplete event" }
        checkColour(values)
        writes++
        return ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, db.insertOrThrow("events", null, values))
    }

    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?): Int {
        checkColour(values!!)
        writes++
        return db.update("events", values, "_id = ${ContentUris.parseId(uri)}", null)
    }

    /** An event an app deletes stays as a deleted row until the account has synced. */
    override fun delete(uri: Uri, where: String?, args: Array<String>?): Int {
        if (uri.pathSegments[0] == "calendars") return db.delete("calendars", where, args)
        writes++
        return db.update("events", ContentValues().apply { put("deleted", 1) }, "_id = ${ContentUris.parseId(uri)}", null)
    }

    /** The real one refuses the name of a colour that the account doesn't have. */
    private fun checkColour(values: ContentValues) {
        val key = values.getAsString("eventColor_index")
        require(!(refusesColours && (key != null || values.containsKey("eventColor")))) { "No colours here" }
        require(key == null || column("SELECT color FROM colors WHERE color_index = '$key'").size == 1) { "No such colour" }
    }

    fun addColour(account: CalendarRef, key: String, colour: Int) {
        db.insertOrThrow("colors", null, ContentValues().apply { put("account_name", account.account); put("account_type", account.accountType); put("color_type", 1); put("color_index", key); put("color", colour) })
    }

    fun addCalendar(id: Long, name: String, account: String, type: String = "com.google", access: Int = 700, visible: Boolean = true): CalendarRef {
        db.insertOrThrow("calendars", null, ContentValues().apply {
            put("_id", id); put("calendar_displayName", name); put("account_name", account); put("account_type", type); put("calendar_access_level", access); put("visible", if (visible) 1 else 0)
        })
        return CalendarRef(id, account, type)
    }

    fun addEvent(calendar: Long, title: String, start: LocalDateTime, end: LocalDateTime, zone: ZoneId = ZoneId.systemDefault(), more: ContentValues.() -> Unit = {}): Long =
        db.insertOrThrow("events", null, ContentValues().apply {
            put("calendar_id", calendar); put("title", title); put("eventTimezone", zone.id)
            put("dtstart", start.atZone(zone).toInstant().toEpochMilli()); put("dtend", end.atZone(zone).toInstant().toEpochMilli())
            more()
        })

    fun titles(calendar: Long): List<String> = column("SELECT title FROM events WHERE deleted = 0 AND calendar_id = $calendar ORDER BY dtstart, _id")
    fun column(sql: String): List<String> = db.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0).orEmpty()) } }

    companion object {
        fun install(allowed: Boolean = true): FakeCalendars {
            val app = ApplicationProvider.getApplicationContext<Application>()
            if (allowed) shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
            return FakeCalendars().also { ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, it) }
        }
    }
}
