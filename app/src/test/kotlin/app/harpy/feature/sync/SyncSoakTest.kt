package app.harpy.feature.sync

import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import app.harpy.TestHarpyApp
import app.harpy.data.*
import app.harpy.insert
import app.harpy.ui.dataForEveryScreen
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Hundreds of random changes on the phone and in two browsers, over a connection that keeps dropping
 * before or just after something is done. In the end all of them must hold the same, and nothing that
 * nobody deleted may be missing.
 */
@RunWith(RobolectricTestRunner::class)
class SyncSoakTest {
    private val app: TestHarpyApp = ApplicationProvider.getApplicationContext()
    private val website = app.website.setUp()
    private val live get() = app.db.openHelper.writableDatabase
    private val shape = live.shape()

    @Test fun nothingIsLostOverABadConnection() = repeat(4) { soak(seed = 100 + it) }

    /** Columns that anything can be written in. */
    private val words = mapOf("clients" to "notes", "bookings" to "venue", "invoices" to "notes", "expenses" to "supplier", "songs" to "composer", "trips" to "purpose", "settings" to "phone", "students" to "goals")
    private val numbers = mapOf("bookings" to "date", "expenses" to "amountCents", "trips" to "kmTenths", "payments" to "amountCents", "invoice_lines" to "unitCents")

    private fun soak(seed: Int) = runBlocking {
        val random = Random(seed)
        app.sync.state.first { it.ready }
        app.sync.disconnect(everywhere = true)
        website.setUp()
        shape.tables.keys.reversed().forEach { live.execSQL("DELETE FROM `$it`") }
        // The sample records expect to be numbered from 1.
        live.execSQL("DELETE FROM sqlite_sequence")
        app.db.insert(dataForEveryScreen())
        website.drops = { _, _ -> false }
        assertNull(app.sync.connect(website.host, website.code))
        app.sync.now().join()
        val browsers = List(2) { FakeBrowser(website, shape).also { b -> assertTrue(b.sync()) } }

        // Every client added has a mark that is never edited.
        val added = mutableSetOf<String>()
        val removed = mutableSetOf<String>()
        fun mark() = "mark ${added.size}".also { added += it }

        suspend fun onPhone() {
            val table = words.keys.random(random)
            val row = live.query("SELECT ${if (shape.tables.getValue(table).key == null) "id" else "1"} FROM `$table` ORDER BY random() LIMIT 1").use { if (it.moveToFirst()) it.getLong(0) else null }
            when (random.nextInt(12)) {
                0 -> app.db.clients().save(Client(name = "New", address = mark()))
                1 -> app.db.run { bookings().save(Booking(title = "Phone", type = BookingType.WEDDING, clientId = clients().all().random(random).id, date = 20_900, startMinute = 600, endMinute = 660)) }
                2 -> app.db.run {
                    val client = clients().all().random(random).id
                    // Now and then it is one that was sent before Harpy, with a number that the other device may type too.
                    val number = "2026/${random.nextInt(9)}".takeIf { old -> random.nextInt(3) == 0 && invoices().all().none { it.number == old } }.orEmpty()
                    invoices().save(Invoice(0, DocumentKind.INVOICE, number, DocumentStatus.entries.random(random), IncomeType.EVENTS, client, null, 20_900, 20_914), List(random.nextInt(3)) { InvoiceLine(0, 0, "Line", 1, 100) })
                }
                3 -> app.db.run { invoices().all().randomOrNull(random)?.let { invoices().save(it, List(1 + random.nextInt(3)) { i -> InvoiceLine(0, 0, "Phone $i", 1, random.nextLong(500)) }) } }
                4 -> {
                    val gone = listOf("clients", "bookings", "invoices", "songs", "equipment", "students").random(random)
                    val (id, address) = live.query("SELECT id, ${if (gone == "clients") "address" else "''"} FROM $gone ORDER BY random() LIMIT 1").use { if (it.moveToFirst()) it.getLong(0) to it.getString(1) else return }
                    try { live.execSQL("DELETE FROM $gone WHERE id = $id"); removed += address } catch (_: SQLiteConstraintException) { }
                }
                5, 6 -> numbers.entries.random(random).let { (t, column) -> live.execSQL("UPDATE `$t` SET `$column` = ${20_000 + random.nextInt(1_000)} WHERE id = (SELECT id FROM `$t` ORDER BY random() LIMIT 1)") }
                else -> if (row != null) live.execSQL("UPDATE `$table` SET `${words[table]}` = ? WHERE ${if (shape.tables.getValue(table).key == null) "id = $row" else "1"}", arrayOf("phone ${random.nextInt(100)}"))
            }
        }

        fun inBrowser(browser: FakeBrowser) = browser.run {
            fun any(table: String) = find(table).randomOrNull(random)
            when (random.nextInt(12)) {
                0 -> put(Record("clients", mapOf("name" to JsonPrimitive("New"), "address" to JsonPrimitive(mark()))))
                1 -> put(any("bookings")?.second?.let { it.copy(r = it.r + ("title" to JsonPrimitive("Browser"))) } ?: return@run)
                2 -> {
                    val like = any("invoices")?.second ?: return@run
                    val number = "2026/${random.nextInt(9)}".takeIf { old -> random.nextInt(3) == 0 && find("invoices").none { it.second["number"] == old } }
                        ?: find("settings").single().second.let { DocumentKind.INVOICE.number((it["nextInvoiceNumber"] ?: "1").toInt()) }
                    val id = put(like.copy(r = like.r + mapOf("kind" to JsonPrimitive("INVOICE"), "number" to JsonPrimitive(number), "quoteId" to kotlinx.serialization.json.JsonNull)))
                    put(Record("invoice_lines", mapOf("invoiceId" to JsonPrimitive(id), "description" to JsonPrimitive("Browser"))))
                }
                3 -> any("invoices")?.let { (id, _) ->
                    find("invoice_lines").filter { it.second["invoiceId"] == id }.forEach { remove(it.first) }
                    repeat(1 + random.nextInt(3)) { put(Record("invoice_lines", mapOf("invoiceId" to JsonPrimitive(id), "description" to JsonPrimitive("Browser $it"), "position" to JsonPrimitive(it)))) }
                }
                4 -> any(listOf("clients", "bookings", "invoices", "songs", "equipment", "students").random(random))?.let { (id, was) -> if (remove(id)) was["address"]?.let { removed += it } }
                5, 6 -> numbers.entries.random(random).let { (t, column) -> any(t)?.let { edit(it.first, column, 20_000 + random.nextInt(1_000)) } }
                else -> words.entries.random(random).let { (t, column) -> any(t)?.let { edit(it.first, column, "browser ${random.nextInt(100)}") } }
            }
            Unit
        }

        website.drops = { _, _ -> random.nextInt(6) == 0 }
        website.page = 5
        repeat(250) {
            when (random.nextInt(9)) {
                0, 1, 2 -> onPhone()
                3, 4 -> inBrowser(browsers[0])
                5 -> inBrowser(browsers[1])
                6 -> { app.sync.markChanged(); app.sync.now().join() }
                else -> browsers.random(random).sync()
            }
        }
        website.drops = { _, _ -> false }
        repeat(3) { app.sync.markChanged(); app.sync.now().join(); browsers.forEach { it.sync() } }

        val about = "seed $seed"
        assertNull(about, app.sync.state.value.trouble)
        assertNull(about, app.sync.state.value.question)
        val merge = Merge(shape)
        val there = website.records()
        val phone = SyncStore(app).use { live.read(shape, it.records(), it.runs(), idFor = website.keys::idFor) }.rows
        for ((who, here) in listOf("phone" to phone, "first browser" to browsers[0].local, "second browser" to browsers[1].local)) {
            assertEquals("$about, $who", there.keys, here.keys)
            for ((id, record) in there) assertTrue("$about, $who: $record\n${here[id]}", merge.same(record, here.getValue(id)))
        }
        assertEquals(about, 0, live.query("PRAGMA foreign_key_check").use { it.count })
        val left = there.values.filter { it.t == "clients" }.mapNotNull { it["address"] }.toSet()
        assertEquals(about, emptySet<String>(), added - removed - left)
        val numbers = there.values.filter { it.t == "invoices" }.map { it["number"] }
        assertEquals(about, numbers.size, numbers.toSet().size)
        // Everything still opens.
        app.db.load()
        Unit
    }
}
