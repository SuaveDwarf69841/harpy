package app.harpy.feature.backup

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import app.harpy.data.HarpyDb
import java.io.File
import java.nio.ByteBuffer

/*
 * Copies and compares whole databases without knowing their tables: names, columns and links are
 * read from the database itself, so a new table is backed up, compared and restored from the day it exists.
 */

/** One table on this phone next to the same table in a backup. */
data class TableComparison(
    val table: String,
    val here: Int,
    val there: Int,
    /** Rows on this phone that the backup lacks, or has a different version of. */
    val onlyHere: Int,
    val onlyThere: Int,
)

internal fun SupportSQLiteDatabase.texts(sql: String, column: Int = 0): List<String> =
    query(sql).use { row -> buildList { while (row.moveToNext()) add(row.getString(column)) } }

private fun SupportSQLiteDatabase.number(sql: String): Int = query(sql).use { it.moveToFirst(); it.getInt(0) }

internal fun SupportSQLiteDatabase.tables(): List<String> =
    texts("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")
        .filter { !it.startsWith("sqlite_") && it != "android_metadata" && it != "room_master_table" }

/** Quoted and in a fixed order. Two databases can hold the same columns in a different order after a migration. */
private fun SupportSQLiteDatabase.columns(table: String): List<String> = texts("PRAGMA table_info(`$table`)", 1).sorted().map { "`$it`" }

/** Parents before the tables that point at them. */
internal fun SupportSQLiteDatabase.parentsFirst(): List<String> {
    val parents = tables().associateWith { table -> texts("PRAGMA foreign_key_list(`$table`)", 2).toSet() - table }
    val order = mutableListOf<String>()
    while (order.size < parents.size) {
        val ready = parents.keys.filter { it !in order && order.containsAll(parents.getValue(it)) }
        check(ready.isNotEmpty()) { "These tables point at each other: ${parents.keys - order.toSet()}" }
        order += ready
    }
    return order
}

internal fun SupportSQLiteDatabase.countRows(): Map<String, Int> = tables().associateWith { number("SELECT COUNT(*) FROM `$it`") }

/** False if the file is damaged, or a row points at one that isn't there. */
internal fun SupportSQLiteDatabase.isSound(): Boolean =
    texts("PRAGMA integrity_check") == listOf("ok") && query("PRAGMA foreign_key_check").use { it.count == 0 }

/** Copies the database file. The transaction keeps writers out, and it is a single file because HarpyDb doesn't use a write-ahead log. */
internal suspend fun HarpyDb.copyTo(target: File) = withTransaction {
    File(checkNotNull(openHelper.writableDatabase.path)).copyTo(target, overwrite = true)
}

/**
 * Reads a backup's database by itself. It is never attached to the live one: when Android meets a
 * damaged page it deletes every file on that connection, which would take the live records too.
 */
private fun <T> reading(file: File, work: (SQLiteDatabase) -> T): T =
    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY) { /* Leave a damaged file alone. The read still fails. */ }.use(work)

/** Whole rows, with each value as a Long, Double, String, ByteBuffer or null, so that equal rows are equal here too. */
internal fun Cursor.rows(): List<List<Any?>> = use {
    buildList {
        while (moveToNext()) add(
            List(columnCount) { i ->
                when (getType(i)) {
                    Cursor.FIELD_TYPE_NULL -> null
                    Cursor.FIELD_TYPE_INTEGER -> getLong(i)
                    Cursor.FIELD_TYPE_FLOAT -> getDouble(i)
                    Cursor.FIELD_TYPE_BLOB -> ByteBuffer.wrap(getBlob(i))
                    else -> getString(i)
                }
            },
        )
    }
}

/** Compares with the database in [file], which must already be at this version. */
internal suspend fun HarpyDb.compareWith(file: File): List<TableComparison> = withTransaction {
    val live = openHelper.writableDatabase
    reading(file) { other ->
        live.tables().map { table ->
            val select = "SELECT ${live.columns(table).joinToString()} FROM `$table`"
            val here = live.query(select).rows()
            val there = other.rawQuery(select, null).rows()
            TableComparison(table, here.size, there.size, (here - there.toHashSet()).size, (there - here.toHashSet()).size)
        }
    }
}

/** Swaps every record for the ones in [file], after putting a copy of the current database in [keep]. All or nothing. */
internal suspend fun HarpyDb.replaceWith(file: File, keep: File) = withTransaction {
    val live = openHelper.writableDatabase
    val tables = live.parentsFirst()
    val columns = tables.associateWith { live.columns(it) }
    // The last one holds the highest id used so far, so that the id of a deleted record is never given to a new one.
    val sequence = "sqlite_sequence" to listOf("name", "seq")
    val new = reading(file) { other -> (columns.toList() + sequence).map { (table, names) -> Triple(table, names, other.rawQuery("SELECT ${names.joinToString()} FROM `$table`", null).rows()) } }

    copyTo(keep)
    tables.asReversed().forEach { live.execSQL("DELETE FROM `$it`") }
    new.forEach { (table, names, rows) ->
        // Filling the tables has already put its own guesses in here.
        if (table == sequence.first) live.execSQL("DELETE FROM `$table`")
        val insert = "INSERT INTO `$table` (${names.joinToString()}) VALUES (${names.joinToString { "?" }})"
        rows.forEach { row -> live.execSQL(insert, Array(row.size) { i -> row[i].let { if (it is ByteBuffer) it.array() else it } }) }
    }
    check(live.query("PRAGMA foreign_key_check").use { it.count == 0 }) { "Restored records don't match up" }
}
