package app.harpy.feature.undo

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import app.harpy.data.DeletedRecord
import app.harpy.data.HarpyDb
import app.harpy.feature.backup.parentsFirst
import app.harpy.feature.backup.rows
import app.harpy.feature.backup.tables
import app.harpy.feature.invoices.isOverdrawn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import java.io.File

/*
 * Putting back what was deleted. A deletion often reaches further than the record itself: a student
 * takes their lesson notes, and lets go of their lessons. So Harpy looks at every table before and
 * after, and keeps the rows that went and the links that were cut. It reads the tables from the
 * database itself, so a new table needs no work here.
 *
 * Files stay where they are until the record can no longer be put back.
 */

const val UNDO_DAYS = 7

/** For the question asked before something is deleted. */
const val DELETED_NOTE = "You can put it back for $UNDO_DAYS days, from Settings."
private const val KEEP_MILLIS = UNDO_DAYS * 86_400_000L

/** Android can't read back a row of more than 2 MB. Only years of bank statements could come near it. */
private const val MOST_KEPT = 1_800_000

private typealias Row = Map<String, JsonPrimitive>

@Serializable
private class CutLink(val table: String, val key: Row, val column: String, val before: JsonPrimitive, val after: JsonPrimitive)

@Serializable
private class Removal(val rows: Map<String, List<Row>>, val links: List<CutLink>)

/** Why something can't be put back, in words to show. */
class CantPutBack(message: String, cause: Exception? = null) : Exception(message, cause)

/** Rows of every table by primary key. The list of deletions itself is left out. */
private class Snapshot(val tables: Map<String, Map<Row, Row>>)

private class Column(val name: String, val inKey: Boolean, val required: Boolean)
private class Link(val column: String, val parent: String, val parentColumn: String)

private fun SupportSQLiteDatabase.columnsOf(table: String): List<Column> =
    query("PRAGMA table_info(`$table`)").rows().map { Column(it[1] as String, inKey = it[5] != 0L, required = it[3] != 0L) }

private fun SupportSQLiteDatabase.linksOf(table: String): List<Link> =
    query("PRAGMA foreign_key_list(`$table`)").rows().map { Link(it[3] as String, it[2] as String, it[4] as String) }

private fun SupportSQLiteDatabase.snapshot(): Snapshot = Snapshot(
    (tables() - "deleted_records").associateWith { table ->
        val columns = columnsOf(table)
        query("SELECT ${columns.joinToString { "`${it.name}`" }} FROM `$table`").rows().associate { values ->
            val row = columns.indices.associate { columns[it].name to values[it].asJson() }
            row.filterKeys { name -> columns.any { it.inKey && it.name == name } } to row
        }
    },
)

internal fun Any?.asJson(): JsonPrimitive = when (this) {
    null -> JsonNull
    is Number -> JsonPrimitive(this)
    is String -> JsonPrimitive(this)
    else -> error("Undo can't keep a ${this::class}")
}

private fun JsonPrimitive.asValue(): Any? = when {
    this is JsonNull -> null
    isString -> content
    else -> long
}

/**
 * Runs [block], which deletes something, and keeps what went so that [putBack] can undo it.
 * [title] names it in the list, and [files] are paths inside filesDir that belonged to it and
 * must not be deleted here. Returns null if nothing was deleted, or more than can be kept.
 */
suspend fun HarpyDb.deleting(title: String, files: List<String> = emptyList(), now: Long = System.currentTimeMillis(), block: suspend HarpyDb.() -> Unit): DeletedRecord? =
    keeping(title, files, now, block) { _, _, _ -> true }

/** The same for a [file] taken off a record that stays. Nothing else that [block] changes comes back with it. */
suspend fun HarpyDb.droppingFile(title: String, file: String, now: Long = System.currentTimeMillis(), block: suspend HarpyDb.() -> Unit): DeletedRecord? =
    keeping(title, listOf(file), now, block) { _, before, _ -> before.content == File(file).name }

/** The same when [block] also makes other changes, such as everything that came from the website at once. Only what went comes back, and what pointed at it. */
internal suspend fun HarpyDb.deletingAmongChanges(title: String, files: List<String>, now: Long = System.currentTimeMillis(), block: suspend HarpyDb.() -> Unit): DeletedRecord? =
    keeping(title, files, now, block) { column, _, after -> after is JsonNull && column.endsWith("Id") }

private suspend fun HarpyDb.keeping(
    title: String, files: List<String>, now: Long, block: suspend HarpyDb.() -> Unit, wanted: (column: String, before: JsonPrimitive, after: JsonPrimitive) -> Boolean,
): DeletedRecord? = withTransaction {
    val db = openHelper.writableDatabase
    val before = db.snapshot()
    block()
    val after = db.snapshot()
    val gone = before.tables.mapValues { (table, rows) -> rows.filterKeys { it !in after.tables.getValue(table) }.values.toList() }.filterValues { it.isNotEmpty() }
    val links = before.tables.flatMap { (table, rows) ->
        rows.flatMap { (key, row) ->
            val now = after.tables.getValue(table)[key] ?: return@flatMap emptyList()
            if (now == row) emptyList()
            else row.filter { (column, value) -> now[column] != value && wanted(column, value, now[column] ?: JsonNull) }.map { (column, value) -> CutLink(table, key, column, value, now[column] ?: JsonNull) }
        }
    }
    if (gone.isEmpty() && links.isEmpty()) return@withTransaction null
    val rows = Json.encodeToString(Removal(gone, links))
    if (rows.encodeToByteArray().size > MOST_KEPT) return@withTransaction null
    val record = DeletedRecord(deletedAt = now, title = title, rows = rows, files = files.joinToString("\n"))
    record.copy(id = undo().add(record))
}

/**
 * Puts everything from [record] back under the ids it had. All or nothing.
 * @throws CantPutBack when something it can't do without has gone too
 */
suspend fun HarpyDb.putBack(record: DeletedRecord): Unit = try {
    withTransaction {
        val db = openHelper.writableDatabase
        val removal = Json.decodeFromString<Removal>(record.rows)
        db.parentsFirst().forEach { table -> removal.rows[table]?.forEach { if (!db.isBack(table, it)) db.insert(table, it) } }
        // Whoever a booking's invoice went to may have been deleted since, and the database doesn't know about that link.
        db.execSQL("UPDATE bookings SET invoiceClientId = NULL WHERE invoiceClientId NOT IN (SELECT id FROM clients)")
        val known = db.tables()
        removal.links.filter { link -> link.table in known && db.columnsOf(link.table).any { it.name == link.column } }.forEach { link ->
            // Left alone if it was changed again in the meantime.
            val key = link.key.keys.joinToString(" AND ") { "`$it` = ?" }
            db.execSQL(
                "UPDATE `${link.table}` SET `${link.column}` = ? WHERE $key AND `${link.column}` IS ?",
                (listOf(link.before) + link.key.values + link.after).map { it.asValue() }.toTypedArray(),
            )
        }
        val creditFrom = removal.rows["payments"].orEmpty().filter { it["creditInvoiceId"]?.longOrNull != null && it.getValue("amountCents").long < 0 }.map { it.getValue("invoiceId").long }
        if (creditFrom.isNotEmpty()) load().run { invoices.firstOrNull { it.id in creditFrom && isOverdrawn(it) } }?.let {
            throw CantPutBack("The credit it used from ${it.number} has gone to something else since then. Put that back first.")
        }
        undo().forget(listOf(record))
    }
} catch (e: SQLiteConstraintException) {
    throw CantPutBack("Something newer has taken its place, so it can't be put back.", e)
}

/**
 * Whether [row] is here again already, because it was changed on the website while it was being deleted here.
 * No other row is ever given its number. One that goes by something else, such as a year, may be a newer one.
 */
private fun SupportSQLiteDatabase.isBack(table: String, row: Row): Boolean {
    val columns = columnsOf(table)
    val key = columns.filter { it.inKey }.map { it.name }
    val same = if (key == listOf("id")) key else columns.map { it.name }.filter { it in row }
    return same.isNotEmpty() && query("SELECT 1 FROM `$table` WHERE ${same.joinToString(" AND ") { "`$it` IS ?" }}", same.map { row.getValue(it).asValue() }.toTypedArray()).use { it.count > 0 }
}

/** What there is nothing left to put back of. */
internal suspend fun HarpyDb.alreadyBack(): List<DeletedRecord> {
    val db = openHelper.writableDatabase
    return undo().all().filter { record ->
        val rows = Json.decodeFromString<Removal>(record.rows).rows
        rows.isNotEmpty() && rows.all { (table, its) -> its.all { db.isBack(table, it) } }
    }
}

/** An update to the app may have added columns since, which then get their usual starting values. */
private fun SupportSQLiteDatabase.insert(table: String, row: Row) {
    val columns = columnsOf(table).filter { it.name in row }
    val links = linksOf(table).associateBy { it.column }
    val values = columns.map { column ->
        val value = row.getValue(column.name).asValue()
        val link = links[column.name]
        when {
            value == null || link == null || query("SELECT 1 FROM `${link.parent}` WHERE `${link.parentColumn}` = ?", arrayOf(value)).use { it.count > 0 } -> value
            // A row that only links two records is no loss once one of them has gone.
            columnsOf(table).all { it.inKey } -> return
            column.required || column.inKey -> throw CantPutBack("It belongs to something else that was deleted. Put that back first.")
            else -> null
        }
    }
    execSQL("INSERT INTO `$table` (${columns.joinToString { "`${it.name}`" }}) VALUES (${columns.joinToString { "?" }})", values.toTypedArray())
}

/** Lets go of deletions from more than a week ago, and of any in [also], with their files. */
suspend fun HarpyDb.forgetDeleted(context: Context, also: List<DeletedRecord> = emptyList(), now: Long = System.currentTimeMillis()) {
    // A clock that was wrong when something was deleted must not keep it for ever.
    val old = undo().all().filter { it.deletedAt < now - KEEP_MILLIS || it.deletedAt > now + KEEP_MILLIS }
    val gone = (old + also).distinctBy { it.id }
    if (gone.isEmpty()) return
    undo().forget(gone)
    val inUse = load().run { (expenses.map { it.receiptFile } + equipment.map { it.receiptFile } + sheets.map { it.file } + demos.map { it.file }).filterNotNull().toSet() }
    val files = gone.flatMap { it.files.split('\n') }.filter { it.isNotBlank() && File(it).name !in inUse }
    withContext(Dispatchers.IO) { files.forEach { deleteWithNotes(File(context.filesDir, it)) } }
}

/** Pencil marks are kept beside the page they are on, in files that start with its name. */
private fun deleteWithNotes(file: File) {
    file.parentFile?.listFiles().orEmpty().filter { it.name == file.name || it.name.startsWith("${file.name}.") }.forEach { it.delete() }
}
