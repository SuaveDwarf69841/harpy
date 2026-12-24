package app.harpy.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Opens a database made by an earlier release. Room itself fails the test if a table ends up different. */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** Builds the tables of [version] from its exported schema, runs [fill], and opens the result with today's app. */
    private fun upgradeFrom(version: Int, fill: SQLiteDatabase.() -> Unit): HarpyData {
        val file = context.getDatabasePath(HarpyDb.FILE).apply { parentFile!!.mkdirs(); delete() }
        val schema = Json.parseToJsonElement(File("schemas/app.harpy.data.HarpyDb/$version.json").readText()).jsonObject.getValue("database").jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { table ->
                val name = table.getValue("tableName").jsonPrimitive.content
                val indices = table["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
                (listOf(table) + indices).forEach { db.execSQL(it.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", name)) }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.fill()
            db.version = version
        }
        val db = HarpyDb.open(context)
        return try { runBlocking { db.load() } } finally { db.close() }
    }

    @Test fun equipmentMovesOutOfTheExpenses() {
        val data = upgradeFrom(1) {
            fun expense(id: Int, supplier: String, category: String, receipt: String?) = execSQL(
                "INSERT INTO expenses (id, date, supplier, category, amountCents, gstCents, businessPercent, receiptFile, notes) VALUES (?, 20000, ?, ?, 389000, 28291, 80, ?, 'Blue')",
                arrayOf<Any?>(id, supplier, category, receipt),
            )
            expense(1, "Harp Strings Direct", "STRINGS", null)
            expense(2, "Lever Harp Workshop", "EQUIPMENT", "harp.jpg")
            expense(3, "", "EQUIPMENT", null)
            execSQL(
                """INSERT INTO bookings (id, title, type, status, date, startMinute, endMinute, travelMinutes, setupMinutes, venue, address, returnKmTenths,
                   runningOrder, dressCode, accessNotes, notes) VALUES (7, 'Gala', 'EVENT', 'COMPLETED', 20000, 900, 1020, 30, 45, 'Hall', '', 120, '', '', '', '')""",
            )
        }
        assertEquals(listOf("Harp Strings Direct"), data.expenses.map { it.supplier })
        val harp = data.equipment.single { it.supplier == "Lever Harp Workshop" }
        assertEquals(
            Equipment(
                harp.id, EquipmentKind.OTHER, "Bought from Lever Harp Workshop", "", "Lever Harp Workshop", 20_000, 389_000, 28_291, 80, "harp.jpg", notes = "Blue",
            ),
            harp,
        )
        assertEquals(setOf("Bought from Lever Harp Workshop", "Equipment"), data.equipment.map { it.name }.toSet())
        assertEquals(Booking(7, "Gala", BookingType.EVENT, BookingStatus.COMPLETED, null, 20_000, 900, 1020, 30, 45, "Hall", returnKmTenths = 120), data.bookings.single())
    }
}
