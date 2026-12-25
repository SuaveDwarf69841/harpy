package app.harpy.feature.sync

import androidx.sqlite.db.SupportSQLiteDatabase
import app.harpy.feature.backup.rows
import app.harpy.feature.undo.asJson
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/*
 * Between the phone's tables and the records that every device shares. On the phone a row has a
 * number and other rows point at that number. Another phone, or the website, would give the same
 * number to something else, so outside this phone a record goes by a long random name (uid).
 */

/** Everything in the phone's tables, by uid. */
internal class Seen(
    /** Just as the rows are. */
    val rows: Map<String, Record>,
    /** The same, together with whatever another device's newer Harpy added that this one can't show. This is what gets merged and sent. */
    val local: Map<String, Record>,
    /** The number of each row that has one. */
    val ids: Map<String, Long>,
    /** The number of each run of bookings. */
    val runs: Map<String, Long>,
)

/**
 * Reads every synced table. A row that isn't in [kept] yet gets a new uid, or the one it had if it was in [gone] and has been put back.
 * @param then the columns that Harpy knew at the last sync. Any newer one still holds what an update to the app put in it, so what the server has wins.
 */
internal fun SupportSQLiteDatabase.read(
    shape: Shape, kept: Map<String, Kept>, runs: Map<String, Long>, then: Map<String, Set<String>> = emptyMap(), gone: Map<String, SyncStore.Row> = emptyMap(), idFor: (String) -> String,
): Seen {
    val uids = mutableMapOf<String, MutableMap<Long, String>>()
    val before = gone.entries.filter { it.key !in kept }.associate { it.value to it.key }
    for ((uid, its) in kept) if (its.id != null) uids.getOrPut(its.t, ::mutableMapOf)[its.id] = uid
    val runUids = runs.entries.associateTo(mutableMapOf()) { it.value to it.key }

    // Every number gets its uid before any link to it is read.
    val tables = shape.tables.mapValues { (table, its) ->
        val names = its.columns.keys.toList()
        val columns = if (its.key == null) listOf("id") + names else names
        query("SELECT ${columns.joinToString { "`$it`" }} FROM `$table` ORDER BY ${if (its.key == null) "id" else its.key.joinToString { "`$it`" }}").rows()
            .map { values -> columns.zip(values).toMap() }
            .onEach { if (its.key == null) uids.getOrPut(table, ::mutableMapOf).getOrPut(it["id"] as Long) { before[SyncStore.Row(table, it["id"] as Long)] ?: newId() } }
    }
    val rows = LinkedHashMap<String, Record>()
    val ids = mutableMapOf<String, Long>()
    for ((table, its) in shape.tables) for (row in tables.getValue(table)) {
        val followed = if (table == FOLLOW_UPS) uids[followedTable(row["kind"] as String)]?.get(row["recordId"] as Long) ?: continue else null
        val values = its.columns.mapValues { (column, _) ->
            val value = row[column]
            val link = its.links[column]
            when {
                value == null -> JsonNull
                link != null -> JsonPrimitive(uids[link.to]?.get(value as Long))
                "$table.$column" == GROUPS -> JsonPrimitive(runUids.getOrPut(value as Long, ::newId))
                followed != null && column == "recordId" -> JsonPrimitive(followed)
                else -> value.asJson()
            }
        }
        val uid = if (its.key == null) uids.getValue(table).getValue(row["id"] as Long).also { ids[it] = row["id"] as Long }
        else idFor("$table|${its.key.joinToString("|") { values.getValue(it).content }}")
        rows[uid] = Record(table, values)
    }
    val local = LinkedHashMap<String, Record>(rows.size)
    for ((uid, row) in rows) {
        val known = then[row.t] ?: shape.tables.getValue(row.t).columns.keys
        val more = kept[uid]?.base?.r.orEmpty().filterKeys { it !in known }
        local[uid] = if (more.isEmpty()) row else row.copy(r = row.r + more)
    }
    for ((uid, its) in kept) if (its.away && its.base != null && uid !in rows) local[uid] = its.base
    return Seen(rows, local, ids, runUids.entries.associate { it.value to it.key })
}

/** Far above any booking's own number. */
private const val SPARE_RUNS = 1_000_000_000L

/** What saving will do to the phone's tables. */
internal class Changes(val new: Map<String, Record>, val changed: Map<String, Record>, val gone: Map<String, Record>) {
    val none get() = new.isEmpty() && changed.isEmpty() && gone.isEmpty()
}

/** What it takes to get from [seen] to [target]. */
internal fun changes(shape: Shape, seen: Seen, target: Map<String, Record>): Changes {
    fun Record.known(column: String) = r[column]?.takeIf { it !is JsonNull } ?: shape.start(t, column)
    return Changes(
        // A note about something that isn't here yet has to wait for it.
        new = target.filter { (uid, record) -> uid !in seen.rows && record.t in shape.tables && (record.t != FOLLOW_UPS || target[record["recordId"]] != null) },
        changed = target.filter { (uid, record) -> seen.rows[uid]?.let { row -> shape.tables.getValue(row.t).columns.keys.any { row.known(it) != record.known(it) } } == true },
        gone = seen.rows.filterKeys { it !in target },
    )
}

/** The numbers that new rows were given, and the numbers of the runs. */
internal class Written(val ids: Map<String, Long>, val runs: Map<String, Long>)

/**
 * Makes [changes], which lead to [target]. Call it inside a transaction. A record that was here
 * [before] gets the same number again, so that Recently deleted knows it is back.
 */
internal fun SupportSQLiteDatabase.write(shape: Shape, seen: Seen, changes: Changes, target: Map<String, Record>, before: Map<String, Long> = emptyMap()): Written {
    val fresh = mutableMapOf<String, Long>()
    changes.new.entries.groupBy({ it.value.t }) { it.key }.forEach { (table, new) ->
        if (shape.tables.getValue(table).key != null) return@forEach
        // The sequence remembers the numbers of deleted rows too, which are never used again.
        val last = query("SELECT max(coalesce((SELECT max(id) FROM `$table`), 0), coalesce((SELECT seq FROM sqlite_sequence WHERE name = ?), 0))", arrayOf(table)).rows().single().single() as Long
        val back = new.filter { uid -> before[uid]?.let { id -> query("SELECT 1 FROM `$table` WHERE id = ?", arrayOf<Any>(id)).use { it.count == 0 } } == true }.associateWith(before::getValue)
        fresh += back
        // In the order they were made, on whichever device.
        val next = maxOf(last, back.values.maxOrNull() ?: 0) + 1
        (new - back.keys).sorted().forEachIndexed { i, uid -> fresh[uid] = next + i }
    }
    fun idOf(uid: String?): Long? = uid?.let { seen.ids[it] ?: fresh[it] }

    // A run goes by the number of a booking in it, as it does when it is made here.
    val runs = seen.runs.toMutableMap()
    target.entries.filter { it.value.t == "bookings" }.groupBy({ it.value["seriesId"] }) { idOf(it.key) }.forEach { (run, bookings) ->
        if (run != null && run !in runs) runs[run] = bookings.filterNotNull().sorted().firstOrNull { it !in runs.values } ?: (SPARE_RUNS + runs.size)
    }

    fun value(record: Record, column: String): Any? {
        val its = shape.tables.getValue(record.t)
        val start = its.columns.getValue(column)
        val given = record.r[column]?.takeIf { it !is JsonNull } ?: start
        return when {
            given is JsonNull -> null
            column in its.links -> idOf(given.content)
            "${record.t}.$column" == GROUPS -> runs[given.content]
            record.t == FOLLOW_UPS && column == "recordId" -> idOf(given.content)
            start.isString || start is JsonNull && given.isString -> given.content
            else -> given.longOrNull ?: given.doubleOrNull?.roundToLong() ?: if (given.content == "true") 1L else 0L
        }
    }

    // Two invoices can swap numbers, or a new one can take the number of one that goes, and no two may have the same at any moment.
    (changes.changed + changes.gone).forEach { (uid, record) -> if (record.t == "invoices") execSQL("UPDATE invoices SET number = ? WHERE id = ?", arrayOf<Any>("~$uid", seen.ids.getValue(uid))) }

    fun where(uid: String, record: Record): Pair<String, List<Any?>> {
        val key = shape.tables.getValue(record.t).key ?: return "id = ?" to listOf(seen.ids.getValue(uid))
        return key.joinToString(" AND ") { "`$it` = ?" } to key.map { value(record, it) }
    }
    val newByTable = changes.new.entries.groupBy { it.value.t }
    val changedByTable = changes.changed.entries.groupBy { it.value.t }
    for ((table, its) in shape.tables) {
        val columns = its.columns.keys.toList()
        for ((uid, record) in newByTable[table].orEmpty()) {
            val names = if (its.key == null) listOf("id") + columns else columns
            val values = (if (its.key == null) listOf(fresh.getValue(uid)) else emptyList()) + columns.map { value(record, it) }
            execSQL("INSERT INTO `$table` (${names.joinToString { "`$it`" }}) VALUES (${names.joinToString { "?" }})", values.toTypedArray())
        }
        for ((uid, record) in changedByTable[table].orEmpty()) {
            val (which, keys) = where(uid, record)
            execSQL("UPDATE `$table` SET ${columns.joinToString { "`$it` = ?" }} WHERE $which", (columns.map { value(record, it) } + keys).toTypedArray())
        }
    }
    // Children first. The database refuses to delete a client who still has bookings.
    val goneByTable = changes.gone.entries.groupBy { it.value.t }
    for (table in shape.tables.keys.reversed()) for ((uid, record) in goneByTable[table].orEmpty()) {
        val (which, keys) = where(uid, record)
        execSQL("DELETE FROM `$table` WHERE $which", keys.toTypedArray())
    }
    return Written(fresh, runs)
}
