package app.harpy.feature.sync

import androidx.sqlite.db.SupportSQLiteDatabase
import app.harpy.feature.backup.rows
import app.harpy.feature.backup.tables
import app.harpy.feature.backup.texts
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * What the phone and the website swap. The tables, columns and links are read from the database
 * itself, so a new table is synced from the day it exists. What the database can't say about itself
 * is written here, and again in scripts/web-schema.mjs. ShapeTest checks that the two agree.
 */

/** These belong to one device. */
internal val NOT_SYNCED = setOf("deleted_records")

/** Columns that point at another record without the database knowing, and what happens when that goes. */
private val SOFT_LINKS = mapOf(
    "bookings.studentId" to Link("students", "SET NULL"), "bookings.invoiceClientId" to Link("clients", "RESTRICT"), "bookings.packageId" to Link("packages", "SET NULL"),
    "invoices.quoteId" to Link("invoices", "SET NULL"), "payments.creditInvoiceId" to Link("invoices", "SET NULL"),
)

/** Columns with the name of a file, and the folder it is in. */
internal val FILE_COLUMNS = mapOf("expenses.receiptFile" to "receipts", "equipment.receiptFile" to "receipts", "sheets.file" to "sheets", "branding.logoFile" to "brand", "demos.file" to "demos")

/** Every booking of a run has the same number here. It names the run, and points at nothing. */
internal const val GROUPS = "bookings.seriesId"

/** This one points at an invoice or a booking, depending on its kind. */
internal const val FOLLOW_UPS = "follow_ups"
internal fun followedTable(kind: String) = if (kind == "QUOTE") "invoices" else "bookings"

/** What these hold before anyone has filled them in, where the database doesn't say. The same as STARTS in store.js. */
internal val STARTS: Map<String, Map<String, JsonPrimitive>> = mapOf(
    "settings" to mapOf(
        "id" to 1, "paymentTermDays" to 14, "defaultTravelMinutes" to 30, "defaultSetupMinutes" to 45, "remindersOn" to 1, "reminderMinute" to 1020, "nextQuoteNumber" to 1, "nextInvoiceNumber" to 1,
        "packingTemplate" to "Harp and cover\nTuning key\nElectronic tuner\nSpare strings\nMusic stand and light\nSheet music or tablet\nStool\nTrolley\nPerformance clothes\nExtension lead",
    ),
    "branding" to mapOf("id" to 1, "style" to "CLASSIC", "colour" to 0xFF17493F.toInt()),
).mapValues { (_, columns) -> columns.mapValues { (_, value) -> if (value is Int) JsonPrimitive(value) else JsonPrimitive(value as String) } }

/** What a column points at, and what happens to the row when that goes: RESTRICT, CASCADE or SET NULL. */
internal class Link(val to: String, val gone: String)

/**
 * [key] is the columns that name a row, or null when it has a number of its own. Those numbers differ
 * from device to device, so they are never sent. [columns] says what each starts as.
 */
internal class TableShape(val key: List<String>?, val links: Map<String, Link>, val columns: Map<String, JsonPrimitive>)

/** Parents come before the tables that point at them. */
internal class Shape(val tables: Map<String, TableShape>) {
    fun start(table: String, column: String): JsonPrimitive? = tables[table]?.columns?.get(column)
}

/** One row, as every device writes it: links are the names that all of them use. */
internal data class Record(val t: String, val r: Map<String, JsonPrimitive>) {
    operator fun get(column: String): String? = r[column]?.takeIf { it !is JsonNull }?.content
    fun toJson() = JsonObject(mapOf("t" to JsonPrimitive(t), "r" to JsonObject(r)))

    companion object {
        fun from(json: JsonObject) = Record((json.getValue("t") as JsonPrimitive).content, (json.getValue("r") as JsonObject).mapValues { it.value as JsonPrimitive })
    }
}

internal fun SupportSQLiteDatabase.shape(): Shape {
    val made = query("SELECT name, sql FROM sqlite_master WHERE type = 'table'").rows().associate { it[0] as String to it[1] as String? }
    val tables = (tables() - NOT_SYNCED).associateWith { table ->
        val columns = query("PRAGMA table_info(`$table`)").rows()
        val numbered = "AUTOINCREMENT" in made[table].orEmpty()
        val links = query("PRAGMA foreign_key_list(`$table`)").rows().associate { it[3] as String to Link(it[2] as String, it[6] as String) } +
            SOFT_LINKS.filterKeys { it.substringBefore('.') == table }.mapKeys { (name, _) -> name.substringAfter('.') }
        TableShape(
            key = if (numbered) null else columns.filter { it[5] != 0L }.sortedBy { it[5] as Long }.map { it[1] as String },
            links = links,
            columns = columns.filterNot { numbered && it[1] == "id" }.associate { (_, name, type, required, start) -> name as String to startOf(type as String, required != 0L, start as String?) },
        )
    }
    val order = mutableListOf<String>()
    while (order.size < tables.size) {
        val ready = tables.keys.filter { table -> table !in order && tables.getValue(table).links.values.all { it.to == table || it.to in order } }
        check(ready.isNotEmpty()) { "These tables point at each other: ${tables.keys - order.toSet()}" }
        order += ready
    }
    return Shape(order.associateWith(tables::getValue))
}

private fun startOf(type: String, required: Boolean, start: String?): JsonPrimitive = when {
    start != null && start.startsWith("'") -> JsonPrimitive(start.removeSurrounding("'").replace("''", "'"))
    start != null && start != "NULL" -> JsonPrimitive(start.toLong())
    !required -> JsonNull
    type == "TEXT" -> JsonPrimitive("")
    else -> JsonPrimitive(0)
}

/** The files that these records need, as paths inside filesDir. A name that would lead out of its folder is left out. */
internal fun Iterable<Record>.files(): Set<String> = buildSet {
    val byTable = FILE_COLUMNS.entries.groupBy({ it.key.substringBefore('.') }) { it.key.substringAfter('.') to it.value }
    for (record in this@files) for ((column, folder) in byTable[record.t].orEmpty()) {
        val name = record[column] ?: continue
        if (name.isNotEmpty() && name.none { it == '/' || it == '\\' || it.code == 0 } && !name.startsWith(".")) add("$folder/$name")
    }
}
