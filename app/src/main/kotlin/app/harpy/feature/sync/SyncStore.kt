package app.harpy.feature.sync

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * What the phone remembers about a record for syncing. [id] is the number that the row has here, if
 * its table gives numbers. [base] is how it was when this phone and the server last agreed. One that
 * is [away] isn't in any of the phone's tables, because this version of Harpy doesn't know the table
 * or the record it belongs to. It waits here until it can be placed.
 */
internal data class Kept(val t: String, val id: Long?, val base: Record?, val away: Boolean = false)

/** Never backed up, and never moved to another phone: it is only right together with the records on this one. */
internal fun syncFolder(context: Context): File = File(context.noBackupFilesDir, "sync").apply { mkdirs() }

/**
 * Which record is which, and how far this phone has read. It is a database of its own, so that a
 * backup and a restore of the harpist's records never touch it.
 *
 * Two databases can't be changed in one go. So what will be true once the records are saved is
 * written down first ([stage]), together with a number that is saved along with the records. If the
 * phone stops half way, that number says whether they were saved, and so whether to [finish] or to
 * [forgetStaged].
 */
internal class SyncStore(context: Context) : SQLiteOpenHelper(context, File(syncFolder(context), "sync.db").path, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        for (table in listOf("records", "staged")) db.execSQL("CREATE TABLE $table (uid TEXT NOT NULL PRIMARY KEY, t TEXT NOT NULL, id INTEGER, base TEXT, away INTEGER NOT NULL, gone INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE runs (uid TEXT NOT NULL PRIMARY KEY, id INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE files (path TEXT NOT NULL PRIMARY KEY)")
        db.execSQL("CREATE TABLE facts (name TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) = Unit

    private fun <T> change(work: SQLiteDatabase.() -> T): T = writableDatabase.run {
        beginTransaction()
        try { work().also { setTransactionSuccessful() } } finally { endTransaction() }
    }

    operator fun get(fact: String): String? = readableDatabase.rawQuery("SELECT value FROM facts WHERE name = ?", arrayOf(fact)).use { if (it.moveToFirst()) it.getString(0) else null }
    operator fun set(fact: String, value: String?) = change { note(mapOf(fact to value)) }

    private fun SQLiteDatabase.note(facts: Map<String, String?>) = facts.forEach { (name, value) ->
        if (value == null) delete("facts", "name = ?", arrayOf(name)) else replaceOrThrow("facts", null, ContentValues().apply { put("name", name); put("value", value) })
    }

    fun records(): Map<String, Kept> = readableDatabase.rawQuery("SELECT uid, t, id, base, away FROM records", null).use { row ->
        buildMap {
            while (row.moveToNext()) {
                val base = if (row.isNull(3)) null else Record.from(Json.parseToJsonElement(row.getString(3)).jsonObject)
                put(row.getString(0), Kept(row.getString(1), if (row.isNull(2)) null else row.getLong(2), base, row.getInt(4) != 0))
            }
        }
    }

    /** Which row each deleted record was, for one that comes back. */
    fun gone(): Map<String, Row> = readableDatabase.rawQuery("SELECT name, value FROM facts WHERE name LIKE '$GONE%'", null).use { row ->
        buildMap { while (row.moveToNext()) put(row.getString(0).removePrefix(GONE), row.getString(1).split('|').let { (_, t, id) -> Row(t, id.toLong()) }) }
    }

    /** What the phone calls each run of bookings. */
    fun runs(): Map<String, Long> = readableDatabase.rawQuery("SELECT uid, id FROM runs", null).use { row -> buildMap { while (row.moveToNext()) put(row.getString(0), row.getLong(1)) } }

    private fun SQLiteDatabase.put(table: String, records: Map<String, Kept?>) = records.forEach { (uid, kept) ->
        replaceOrThrow(table, null, ContentValues().apply {
            put("uid", uid)
            put("t", kept?.t.orEmpty())
            put("id", kept?.id)
            put("base", kept?.base?.toJson()?.toString())
            put("away", if (kept?.away == true) 1 else 0)
            put("gone", if (kept == null) 1 else 0)
        })
    }

    private fun SQLiteDatabase.put(runs: Map<String, Long>) = runs.forEach { (uid, id) ->
        replaceOrThrow("runs", null, ContentValues().apply { put("uid", uid); put("id", id) })
    }

    /** Remembers [records], where null means that there is nothing left to remember. */
    fun keep(records: Map<String, Kept?>, runs: Map<String, Long>, facts: Map<String, String?>) = change {
        put("records", records)
        execSQL("DELETE FROM records WHERE gone = 1")
        put(runs)
        note(facts)
        forgetOldRows()
    }

    fun stage(token: Int, records: Map<String, Kept?>, runs: Map<String, Long>, facts: Map<String, String?>) = change {
        delete("staged", null, null)
        put("staged", records)
        put(runs)
        note(facts.mapKeys { "staged ${it.key}" } + ("token" to "$token"))
    }

    val stagedToken: Int? get() = this["token"]?.toInt()

    fun finish() = change {
        execSQL("INSERT OR REPLACE INTO records SELECT * FROM staged")
        execSQL("DELETE FROM records WHERE gone = 1")
        val facts = rawQuery("SELECT name, value FROM facts WHERE name LIKE 'staged %'", null).use { row -> buildMap { while (row.moveToNext()) put(row.getString(0).removePrefix("staged "), row.getString(1)) } }
        clearStaged()
        note(facts)
        forgetOldRows()
    }

    fun forgetStaged() = change { clearStaged() }

    /** By then no device is likely to send it again. */
    private fun SQLiteDatabase.forgetOldRows() =
        delete("facts", "name LIKE '$GONE%' AND CAST(value AS INTEGER) < ?", arrayOf("${System.currentTimeMillis() - REMEMBERED}"))

    private fun SQLiteDatabase.clearStaged() {
        delete("staged", null, null)
        delete("facts", "name = 'token' OR name LIKE 'staged %'", null)
    }

    /** The server took these. */
    fun sent(changes: List<Pair<String, Record?>>, seq: Long) = change {
        for ((uid, record) in changes) {
            if (record == null) {
                rawQuery("SELECT t, id FROM records WHERE uid = ? AND id IS NOT NULL", arrayOf(uid)).use { if (it.moveToFirst()) note(mapOf(wasRow(uid, Row(it.getString(0), it.getLong(1))))) }
                delete("records", "uid = ?", arrayOf(uid))
            }
            else update("records", ContentValues().apply { put("base", record.toJson().toString()) }, "uid = ?", arrayOf(uid))
        }
        note(mapOf(SEQ to "$seq"))
    }

    /** The server has lost what it had, so everything has to be sent again. */
    fun forgetAgreed() = change {
        execSQL("DELETE FROM records WHERE away = 1")
        execSQL("UPDATE records SET base = NULL")
        delete("files", null, null)
        note(mapOf(SEQ to "0"))
    }

    /** Files that the server has. */
    fun files(): Set<String> = readableDatabase.rawQuery("SELECT path FROM files", null).use { row -> buildSet { while (row.moveToNext()) add(row.getString(0)) } }
    fun addFile(path: String) = change { replaceOrThrow("files", null, ContentValues().apply { put("path", path) }) }

    fun clear() = change { for (table in listOf("records", "staged", "runs", "files", "facts")) delete(table, null, null) }

    /** A row of table [t] by its number. */
    data class Row(val t: String, val id: Long)

    companion object {
        private const val GONE = "gone "
        private const val REMEMBERED = 90 * 86_400_000L

        /** Something to remember when record [uid] is deleted, for [gone]. */
        fun wasRow(uid: String, row: Row): Pair<String, String> = GONE + uid to "${System.currentTimeMillis()}|${row.t}|${row.id}"

        /** How far this phone has read. */
        const val SEQ = "seq"
        /** Which business all of this is about. */
        const val BUSINESS = "business"
        /** Set once the phone's records and the server's have been put together. */
        const val JOINED = "joined"
        /** The columns this version of Harpy knew at the last sync. */
        const val COLUMNS = "columns"
        const val SYNCED_AT = "syncedAt"
        const val QUESTION = "question"
        const val LOCKED_YEAR = "lockedYear"
    }
}
