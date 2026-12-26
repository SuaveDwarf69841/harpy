package app.harpy.feature.sync

import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.data.Branding
import app.harpy.data.Settings
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The phone's side of everything that it and the website have to do the same way. */
@RunWith(RobolectricTestRunner::class)
class MergeTest {
    private val app: HarpyApp = ApplicationProvider.getApplicationContext()
    private val shape = app.db.openHelper.writableDatabase.shape()
    private fun website(path: String) = File("../web/$path").readText()

    @Test fun theWebsiteKnowsTheSameTables() {
        val schema = website("site/js/schema.js")
        assertEquals("Run node scripts/web-schema.mjs", app.db.openHelper.writableDatabase.version, Regex("VERSION = (\\d+)").find(schema)!!.groupValues[1].toInt())
        val theirs = Regex("^ {2}(\\w+): (\\{.*\\}),$", RegexOption.MULTILINE).findAll(schema).associate { it.groupValues[1] to Json.parseToJsonElement(it.groupValues[2]).jsonObject }
        assertEquals(theirs.keys, shape.tables.keys)
        for ((table, ours) in shape.tables) {
            val their = theirs.getValue(table)
            assertEquals(table, (their["key"] as? JsonArray)?.map { it.jsonPrimitive.content }, ours.key)
            assertEquals(table, their.getValue("links").jsonObject.mapValues { (_, l) -> l.jsonObject.values.map { it.jsonPrimitive.content } }, ours.links.mapValues { listOf(it.value.to, it.value.gone) })
            assertEquals(table, their.getValue("columns").jsonObject.toMap(), ours.columns)
        }
    }

    /** A new column that points at something, or names a file, has to be added to Shape.kt and web-schema.mjs. */
    @Test fun everyLinkAndFileIsKnown() {
        for ((table, its) in shape.tables) for (column in its.columns.keys) {
            val name = "$table.$column"
            if (column.endsWith("Id")) assertTrue("$name points at something", column in its.links || name in setOf(GROUPS, "follow_ups.recordId"))
            if (column.endsWith("File") || column == "file") assertTrue("$name is a file", name in FILE_COLUMNS)
        }
    }

    @Test fun whatIsntFilledInYetIsTheSameEverywhere() = runBlocking {
        STARTS.keys.forEach { app.db.openHelper.writableDatabase.execSQL("DELETE FROM `$it`") }
        app.db.settings().insertIfMissing(Settings())
        app.db.contracts().save(Branding())
        val seen = app.db.openHelper.writableDatabase.read(shape, emptyMap(), emptyMap(), idFor = { it })
        for ((table, starts) in STARTS) {
            val record = seen.local.values.first { it.t == table }
            // Harpy makes up its calendar key in the background as it starts, which may be before or after this.
            assertEquals(shape.tables.getValue(table).columns + starts - "calendarKey", record.r - "calendarKey")
        }
        val text = website("site/js/store.js").substringAfter("export const STARTS").substringBefore("};")
        for ((table, starts) in STARTS) for ((column, value) in starts) {
            val there = Regex("$column: ('[^']*'|0x[^,]*|\\d+)").find(text.substringAfter("  $table: {"))!!.groupValues[1]
            if (column != "colour") assertEquals(column, value.content, there.trim('\'').replace("\\n", "\n"))
        }
    }

    private fun records(given: JsonElement): Map<String, Record?> = given.jsonObject.mapValues { (_, record) ->
        (record as? JsonArray)?.let { Record(it[0].jsonPrimitive.content, it[1].jsonObject.mapValues { (_, value) -> value.jsonPrimitive }) }
    }

    @Test fun mergingComesOutTheSameAsOnTheWebsite() {
        val merge = Merge(shape)
        val cases = Json.parseToJsonElement(website("test/merge-cases.json")).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.size > 10)
        for (case in cases) {
            val name = case.getValue("name").jsonPrimitive.content
            fun given(which: String) = records(case.getValue(which)).mapValues { it.value!! }
            val got = merge.merge(given("base"), given("local"), records(case.getValue("incoming")))
            val wanted = given("target")
            assertEquals(name, wanted.keys, got.target.keys)
            for ((id, record) in wanted) assertTrue("$name, $id: ${got.target[id]}", merge.same(got.target.getValue(id), record))
            assertEquals(name, case["unplaced"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }.toSet(), got.unplaced)
        }
    }

    @Test fun theSameCodeOpensTheSameThings() {
        val made = Json.parseToJsonElement(website("test/vectors.json")).jsonObject
        fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
        val keys = SyncKeys(made.text("code"))
        assertEquals(made.text("business"), keys.business)
        assertEquals(made.text("token"), keys.token)
        assertEquals(made.text("idForKmRates2027"), keys.idFor("km_rates|2027"))
        val record = made.getValue("record").jsonObject
        val opened = keys.openRecord(record.text("id"), record.text("sealed"))
        assertEquals(Record.from(record.getValue("opened").jsonObject), opened)
        assertEquals(2027, opened.r.getValue("financialYear").int)
        val file = made.getValue("file").jsonObject
        assertEquals(file.text("opened"), String(keys.openPart(file.text("id"), 0, 1, java.util.Base64.getDecoder().decode(file.text("sealed")))))

        assertEquals(opened, keys.openRecord("a", keys.sealRecord("a", opened)))
        // It can't be passed off as another record, or opened with another code.
        assertThrows(Unreadable::class.java) { keys.openRecord("b", keys.sealRecord("a", opened)) }
        assertThrows(Unreadable::class.java) { SyncKeys("A".repeat(24)).openRecord("a", keys.sealRecord("a", opened)) }
        assertThrows(Unreadable::class.java) { keys.openRecord("a", "nonsense") }
        assertThrows(Unreadable::class.java) { keys.openPart("a", 0, 1, ByteArray(3)) }
    }

    @Test fun codesAndAddressesAreReadHoweverTheyAreTyped() {
        val code = "HARPYSYNCTESTCDE23456789"
        listOf(code, "harp-ysyn-ctes-tcde-2345-6789", " HARP YSYN CTES TCDE 2345 6789 ", "https://harpy.example.workers.dev/#join/$code", "https://harpy.example.workers.dev/#/join/$code").forEach { assertEquals(it, code, readCode(it)) }
        listOf("", "HARPY", code + "A", code.replace('A', '0')).forEach { assertNull(it, readCode(it)) }
        assertEquals("HARP-YSYN-CTES-TCDE-2345-6789", showCode(code))
        listOf("harpy.example.workers.dev", " Harpy.example.workers.dev/ ", "https://harpy.example.workers.dev/#join/$code").forEach { assertEquals(it, "harpy.example.workers.dev", readAddress(it)) }
        listOf("", "harpy", "harpy example.com", "a@b.com", "-.com").forEach { assertNull(it, readAddress(it)) }
        assertEquals("localhost:8799", readAddress("localhost:8799"))
    }

    @Test fun newNamesNeverRepeatAndSortByAge() {
        val names = List(2_000) { newId() }
        assertEquals(names, names.sorted().distinct())
        assertTrue(names.all { it.matches(Regex("[0-9a-f]{32}")) })
    }

    @Test fun onlyFilesInTheirOwnFolderAreTouched() {
        fun receipt(name: String?) = Record("expenses", mapOf("receiptFile" to JsonPrimitive(name)))
        assertEquals(setOf("receipts/a.jpg"), listOf(receipt("a.jpg"), receipt("../x.jpg"), receipt(".."), receipt("a/b"), receipt(""), receipt(null), Record("sheets", mapOf("file" to JsonNull))).files())
        assertEquals(setOf("brand/logo.png", "sheets/s.pdf"), listOf(Record("branding", mapOf("logoFile" to JsonPrimitive("logo.png"))), Record("sheets", mapOf("file" to JsonPrimitive("s.pdf")))).files())
    }
}
