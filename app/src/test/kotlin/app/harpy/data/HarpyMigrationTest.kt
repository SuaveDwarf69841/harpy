package app.harpy.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.harpy.domain.byCar
import app.harpy.feature.bookings.adding
import app.harpy.feature.bookings.changeOwnGenres
import app.harpy.feature.bookings.changeOwnTypes
import app.harpy.feature.clients.addressLines
import app.harpy.feature.invoices.workFacts
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Opens a database exactly as a released version left it, and checks nothing is lost. */
@RunWith(RobolectricTestRunner::class)
class HarpyMigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private companion object {
        /** Not the app's own file, which the app opens by itself. */
        const val OLD = "old.db"

        /** In each table: more than a solo harpist is likely to collect in ten years. */
        const val ROWS = 3_000L

        /** Text that no two rows can share. */
        val ONE_OF_EACH = setOf("number", "kind")

        /** The schemas people have on their phones, which must never change. */
        val RELEASED = mapOf(1 to "702e805cc6dd84e00fe5418d0716d896", 2 to "2457510090e06a8cd2fe2535173e4fa4", 3 to "afaf1190f601f2187b3c0907aeb3fc61", 4 to "2aeb8e5b702d87638e0739985ceef156", 5 to "581c5e5cd76b4ac6a33c28434f81dc2f", 6 to "025009ee30a2242d50c1d9f04a284406", 7 to "dd99dd5d230f4866c580b597b1047849", 8 to "9a5726575d809345885443a72ec8fb69", 9 to "459ba55700220f2c01aeb9bdb3faf566", 10 to "53fc910a779aef2e7b9421b358e871af")
    }

    /** Builds the tables from the schema Room exported for [version]. */
    private fun oldDatabase(version: Int, fill: SQLiteDatabase.() -> Unit) {
        val schema = Json.parseToJsonElement(File("schemas/app.harpy.data.HarpyDb/$version.json").readText()).jsonObject.getValue("database").jsonObject
        // The old database is built from this file, so a change to it would hide a broken update.
        RELEASED[version]?.let { assertEquals(it, schema.getValue("identityHash").jsonPrimitive.content) }
        val file = context.getDatabasePath(OLD).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { table ->
                val name = table.getValue("tableName").jsonPrimitive.content
                fun run(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", name))
                run(table.getValue("createSql").jsonPrimitive.content)
                table["indices"]?.jsonArray?.forEach { run(it.jsonObject.getValue("createSql").jsonPrimitive.content) }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.fill()
            db.version = version
        }
    }

    @Test fun version1KeepsEverything() = runBlocking {
        oldDatabase(1) {
            execSQL("INSERT INTO clients VALUES (1, 'Priya', '04', 'p@example.com', '', 'likes Debussy')")
            execSQL("INSERT INTO bookings VALUES (7, 'Wedding', 'WEDDING', 'CONFIRMED', 1, 20812, 900, 1020, 45, 45, 'Estate', '', 620, '', '', '', '')")
            execSQL("INSERT INTO invoices (id, kind, number, status, incomeType, clientId, bookingId, issueDate, dueDate, depositCents, includesGst, notes) VALUES (3, 'INVOICE', 'INV-0001', 'SENT', 'EVENTS', 1, 7, 20800, 20814, 0, 0, '')")
            execSQL("INSERT INTO payments VALUES (1, 3, 20801, 30000, 'Cash')")
            execSQL("INSERT INTO expenses VALUES (1, 20800, 'Strings Direct', 'STRINGS', 18450, 0, 100, NULL, '')")
            execSQL("INSERT INTO expenses VALUES (2, 20700, 'Harp shop', 'EQUIPMENT', 2500000, 0, 90, 'r.jpg', 'Lyon & Healy 85')")
            execSQL(
                "INSERT INTO settings VALUES (1, 'Willow Harp', '', '', '', '', '', 1, 14, 150, 30, 45, '', 'Harp', 1, 1020, 2, 5)",
            )
        }
        val db = HarpyDb.open(context, OLD)
        val data = db.load()
        db.close()
        assertEquals("likes Debussy", data.client(1)!!.notes)
        assertEquals(620L, data.booking(7)!!.returnKmTenths)
        assertNull(data.booking(7)!!.studentId)
        assertEquals(30_000L, data.paymentsOf(3).single().amountCents)
        assertEquals("Willow Harp", data.settings.businessName)
        assertEquals(5, data.settings.nextInvoiceNumber)
        assertEquals(60, data.settings.leaveAlertMinutes)
        assertEquals(DepreciationRules.SMALL_BUSINESS, data.settings.depreciation)
        // The harp is now in the register and the strings are still an expense.
        assertEquals(listOf(1L), data.expenses.map { it.id })
        val harp = data.equipment.single()
        assertEquals(listOf("Bought from Harp shop", "Harp shop", 2_500_000L, 90, "r.jpg"), listOf(harp.name, harp.supplier, harp.amountCents, harp.businessPercent, harp.receiptFile))
        assertEquals(20700L, harp.boughtDate)
    }

    @Test fun version2KeepsEveryColumn() = keepsEveryColumn(version = 2, tables = 24)
    @Test fun version3KeepsEveryColumn() = keepsEveryColumn(version = 3, tables = 30)
    @Test fun version4KeepsEveryColumn() = keepsEveryColumn(version = 4, tables = 32)
    @Test fun version5KeepsEveryColumn() = keepsEveryColumn(version = 5, tables = 32)
    @Test fun version6KeepsEveryColumn() = keepsEveryColumn(version = 6, tables = 32)
    @Test fun version7KeepsEveryColumn() = keepsEveryColumn(version = 7, tables = 32)
    @Test fun version8KeepsEveryColumn() = keepsEveryColumn(version = 8, tables = 40)
    @Test fun version9KeepsEveryColumn() = keepsEveryColumn(version = 9, tables = 40)
    @Test fun version10KeepsEveryColumn() = keepsEveryColumn(version = 10, tables = 41)

    /** Years of records in every table, so that a table the update forgets or rebuilds wrongly is noticed whatever it holds. */
    private fun keepsEveryColumn(version: Int, tables: Int) {
        lateinit var before: Map<String, List<List<Any?>>>
        lateinit var columns: Map<String, List<String>>
        oldDatabase(version) {
            columns = rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('room_master_table', 'android_metadata')", null).use { tables ->
                generateSequence { if (tables.moveToNext()) tables.getString(0) else null }.toList()
            }.associateWith { table -> rawQuery("SELECT * FROM `$table`", null).use { it.columnNames.toList() } }
            columns.forEach { (table, names) ->
                val info = rawQuery("PRAGMA table_info(`$table`)", null).use { info -> names.map { info.moveToNext(); info.getString(2) to (info.getInt(3) == 0) } }
                val insert = compileStatement("INSERT INTO `$table` VALUES (${names.joinToString { "?" }})")
                beginTransaction()
                // Every number in a row is that row's own, so every link between tables is a good one.
                for (row in 1L..ROWS) {
                    insert.clearBindings()
                    info.forEachIndexed { i, (type, nullable) ->
                        if (nullable && (row + i) % 3 == 0L) insert.bindNull(i + 1)
                        else if (type == "INTEGER") insert.bindLong(i + 1, row)
                        else insert.bindString(i + 1, if (row % 5 == 0L && names[i] !in ONE_OF_EACH) "" else "${names[i]} $row, \"it's\" café\n\uD83C\uDFB5")
                    }
                    insert.executeInsert()
                }
                setTransactionSuccessful()
                endTransaction()
            }
            before = columns.mapValues { (table, names) -> rows(table, names) }
        }
        assertEquals("tables in version $version", tables, columns.size)
        HarpyDb.open(context, OLD).run { openHelper.writableDatabase; close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(OLD).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            columns.forEach { (table, names) -> assertEquals(table, before.getValue(table), db.rows(table, names)) }
            assertEquals("broken links", 0, db.rawQuery("PRAGMA foreign_key_check", null).use { it.count })
            assertEquals("ok", db.rawQuery("PRAGMA integrity_check", null).use { it.moveToFirst(); it.getString(0) })
        }
    }

    private fun SQLiteDatabase.rows(table: String, names: List<String>): List<List<Any?>> = rawQuery("SELECT ${names.joinToString { "`$it`" }} FROM `$table` ORDER BY rowid", null).use { rows ->
        assertEquals(table, ROWS, rows.count.toLong())
        List(rows.count) {
            rows.moveToNext()
            names.indices.map { if (rows.getType(it) == android.database.Cursor.FIELD_TYPE_INTEGER) rows.getLong(it) else rows.getString(it) }
        }
    }

    @Test fun version2GetsSensibleStartingValues() = runBlocking {
        oldDatabase(2) {
            execSQL("INSERT INTO clients (id, name, phone, email, address, notes) VALUES (1, 'Priya', '', '', '', '')")
            fun booking(id: Int, status: String) = execSQL(
                "INSERT INTO bookings (id, title, type, status, clientId, date, startMinute, endMinute, travelMinutes, setupMinutes, venue, address, returnKmTenths, runningOrder, dressCode, accessNotes, notes) " +
                    "VALUES ($id, '', 'WEDDING', '$status', 1, 20812, 900, 1020, 45, 45, 'Estate', '', 620, '', '', '', '')",
            )
            booking(1, "ENQUIRY")
            booking(2, "CONFIRMED")
            execSQL("INSERT INTO expenses (id, date, supplier, category, amountCents, gstCents, businessPercent, notes) VALUES (1, 20800, 'Strings Direct', 'STRINGS', 18450, 0, 100, '')")
            execSQL("INSERT INTO tax_years (financialYear, otherIncomeCents, taxPaidCents) VALUES (2027, 3000000, 150000)")
        }
        val db = HarpyDb.open(context, OLD)
        val data = db.load()
        db.close()
        assertEquals("an enquiry's week starts at the update", java.time.LocalDate.now().toEpochDay(), data.booking(1)!!.addedOn)
        assertNull(data.booking(2)!!.addedOn)
        assertEquals(false, data.booking(2)!!.noCharge)
        assertEquals("", data.expenses.single().supplierAbn)
        assertEquals("", data.client(1)!!.greetingName)
        assertEquals(TaxYearDetails(2027, 3_000_000, 150_000), data.taxYearDetails.single())
        assertEquals(listOf(true, true, true, ""), data.settings.let { listOf(it.followQuiet, it.followThanks, it.followAnniversaries, it.reviewLink) })
    }

    @Test fun version3GetsSensibleStartingValues() = runBlocking {
        oldDatabase(3) {
            execSQL("INSERT INTO clients (id, name, phone, email, address, notes, greetingName) VALUES (1, 'Tom', '', '', '', '', '')")
            execSQL("INSERT INTO students (id, clientId, name, level, goals) VALUES (1, 1, 'Isla', '', '')")
            execSQL("INSERT INTO invoices (id, kind, number, status, incomeType, clientId, issueDate, dueDate, depositCents, includesGst, notes) VALUES (3, 'INVOICE', 'INV-0001', 'SENT', 'LESSONS', 1, 20800, 20814, 0, 0, '')")
            execSQL("INSERT INTO payments VALUES (1, 3, 20801, 30000, 'Cash')")
        }
        val db = HarpyDb.open(context, OLD)
        val data = db.load()
        db.close()
        assertEquals(0L, data.student(1)!!.lessonCents)
        assertNull("no payment is taken for credit", data.payments.single().creditInvoiceId)
        assertEquals(true, data.settings.followDetails)
        assertEquals(emptyList<Any>(), data.timeOff + data.untoldChanges)
    }

    /** Harpy 1.7 to 1.10 had no way to say what an "Other" was. */
    @Test fun version4KeepsCallingThemOther() = runBlocking {
        oldDatabase(4) {
            execSQL("INSERT INTO bookings (id, title, type, status, date, startMinute, endMinute, travelMinutes, setupMinutes, venue, address, returnKmTenths, runningOrder, dressCode, accessNotes, notes) VALUES (1, '', 'OTHER', 'CONFIRMED', 20812, 900, 1020, 45, 45, '', '', 0, '', '', '', '')")
            execSQL("INSERT INTO expenses (id, date, supplier, category, amountCents, gstCents, businessPercent, notes) VALUES (1, 20800, 'Ute Hire Co', 'OTHER', 18450, 0, 100, '')")
            execSQL("INSERT INTO equipment (id, kind, name, serial, supplier, amountCents, gstCents, businessPercent, soldCents, soldGstCents, notes) VALUES (1, 'OTHER', 'Clip-on', '', '', 0, 0, 100, 0, 0, '')")
            execSQL("INSERT INTO harp_profiles (equipmentId, type, topString, bottomString, toBuy) VALUES (1, 'OTHER', 0, 46, '')")
            execSQL("INSERT INTO other_income (id, date, kind, payer, amountCents, gstCents, notes) VALUES (1, 20800, 'OTHER', '', 500, 0, '')")
            execSQL("INSERT INTO home_hours (id, date, minutes, work, notes) VALUES (1, 20800, 60, 'OTHER', '')")
        }
        val db = HarpyDb.open(context, OLD)
        val data = db.load()
        db.close()
        assertEquals(
            listOf("Other", "Other", "Other", "Other harp", "Other income", "Other work"),
            data.run { listOf(bookings.single().typeName, expenses.single().categoryName, equipment.single().kindName, harpProfiles.single().typeName, otherIncome.single().kindName, homeHours.single().workName) },
        )
    }

    /** Harpy 1.11 and earlier didn't ask whether a trip was there and back. What was claimed for it must stay as it was. */
    @Test fun version5TripsKeepTheirDistance() = runBlocking {
        oldDatabase(5) { execSQL("INSERT INTO trips VALUES (1, 20800, 'Rehearsal', 'Home', 'Fremantle', 215, 'Outback', NULL)") }
        val db = HarpyDb.open(context, OLD)
        val data = db.load()
        db.close()
        assertEquals(Trip(1, 20_800, "Rehearsal", "Home", "Fremantle", 215, "Outback", null, returnTrip = null), data.trips.single())
        assertEquals(215L, data.trips.byCar().single().tenths)
    }

    /** Harpy 1.20 and earlier had no calls or times on an invoice. */
    @Test fun version6InvoicesHaveNoCallsOrTimes() = runBlocking {
        oldDatabase(6) {
            execSQL("INSERT INTO clients VALUES (1, 'Priya', '', '', '', '', '')")
            execSQL("INSERT INTO invoices VALUES (1, 'INVOICE', 'INV-0001', 'SENT', 'EVENTS', 1, NULL, 20440, 20454, 0, NULL, 0, 'Thank you', NULL)")
        }
        val db = HarpyDb.open(context, OLD)
        val data = db.load()
        db.close()
        assertEquals(Invoice(1, DocumentKind.INVOICE, "INV-0001", DocumentStatus.SENT, IncomeType.EVENTS, 1, null, 20440, 20454, notes = "Thank you"), data.invoices.single())
        assertEquals(emptyList<Any>(), data.invoices.single().workFacts())
    }

    /** Harpy 1.21 and earlier had no gigs. A booking from then can be planned as one. */
    @Test fun version7BookingsCanBecomeGigs() = runBlocking {
        oldDatabase(7) { execSQL("INSERT INTO bookings (id, title, type, status, date, startMinute, endMinute, travelMinutes, setupMinutes, venue, address, returnKmTenths, runningOrder, dressCode, accessNotes, notes) VALUES (1, 'Folk in the Yard', 'EVENT', 'CONFIRMED', 20500, 1080, 1260, 0, 0, 'The Yard', '', 0, '', '', '', '')") }
        val db = HarpyDb.open(context, OLD)
        val before = db.load()
        assertEquals(listOf(0, 0, 0, 0), listOf(before.gigs, before.gigTasks, before.musicians, before.demos).map { it.size })
        val id = db.gigs().save(Gig(bookingId = 1))
        db.gigs().save(GigTask(gigId = id, title = "Book the sound guy", daysBefore = 56))
        val after = db.load()
        db.bookings().delete(after.booking(1)!!)
        val gone = db.load()
        db.close()
        assertEquals(listOf("Book the sound guy"), after.tasksFor(after.gigOf(1)!!.id).map { it.title })
        assertEquals("a gig goes with its booking", 0 to 0, gone.gigs.size to gone.gigTasks.size)
    }

    /** Harpy 1.23 and earlier had no list of gig types. What was typed under "Other" can be put in it. */
    @Test fun version9HasNoGigTypesOfItsOwn() = runBlocking {
        oldDatabase(9) { execSQL("INSERT INTO bookings (id, title, type, status, date, startMinute, endMinute, travelMinutes, setupMinutes, venue, address, returnKmTenths, runningOrder, dressCode, accessNotes, notes, otherType) VALUES (1, '', 'OTHER', 'CONFIRMED', 20500, 1080, 1260, 0, 0, '', '', 0, '', '', '', '', 'vow renewal')") }
        val db = HarpyDb.open(context, OLD)
        val before = db.load()
        db.changeOwnTypes { adding("vow renewal") }
        val after = db.load()
        db.close()
        assertEquals(emptyList<OwnBookingType>() to listOf("vow renewal"), before.ownBookingTypes to before.pastBookingTypes())
        assertEquals(listOf(OwnBookingType(1, "vow renewal")) to emptyList<String>(), after.ownBookingTypes to after.pastBookingTypes())
        assertEquals("Vow renewal", after.ownBookingTypes.typeChoices().choiceOf(after.booking(1)!!).name)
    }

    /** Harpy 1.24 and earlier had one price for each package, and nowhere to say which harp a booking is on. */
    @Test fun version10PackagesCostTheSameOnAnyHarp() = runBlocking {
        oldDatabase(10) {
            execSQL("INSERT INTO packages (id, name, description, priceCents) VALUES (1, 'Ceremony', 'Up to 1 hour', 65000)")
            execSQL("INSERT INTO bookings (id, title, type, status, date, startMinute, endMinute, travelMinutes, setupMinutes, venue, address, returnKmTenths, runningOrder, dressCode, accessNotes, notes, feeCents) VALUES (1, '', 'WEDDING', 'CONFIRMED', 20500, 900, 1020, 45, 45, '', '', 0, '', '', '', '', 65000)")
        }
        val db = HarpyDb.open(context, OLD)
        val before = db.load()
        db.bookings().save(before.booking(1)!!.copy(harp = HarpType.LEVER, packageId = 1, paCents = 15_000))
        db.invoices().save(before.packages.single().copy(pedalCents = 65_000, leverCents = 50_000))
        val after = db.load()
        db.close()
        assertEquals(ServicePackage(1, "Ceremony", "Up to 1 hour", 65_000), before.packages.single())
        before.booking(1)!!.let { assertEquals(listOf(null, null, null, 65_000L), listOf(it.harp, it.packageId, it.paCents, it.feeCents)) }
        after.booking(1)!!.let { assertEquals(listOf(HarpType.LEVER, 1L, 15_000L), listOf(it.harp, it.packageId, it.paCents)) }
        after.packages.single().let { assertEquals(listOf(65_000L, 65_000L, 50_000L), listOf(it.priceCents, it.pedalCents, it.leverCents)) }
    }

    /** Harpy 1.24 and earlier had one client on a booking, who got the invoice as well. */
    @Test fun version10BookingsAreInvoicedToWhoeverBooked() = runBlocking {
        oldDatabase(10) {
            execSQL("INSERT INTO clients (id, name, phone, email, address, notes) VALUES (1, 'Jo Lim', '', '', '', ''), (2, 'Mia Hart', '', '', '', '')")
            execSQL("INSERT INTO bookings (id, clientId, title, type, status, date, startMinute, endMinute, travelMinutes, setupMinutes, venue, address, returnKmTenths, runningOrder, dressCode, accessNotes, notes) VALUES (1, 1, '', 'WEDDING', 'CONFIRMED', 20500, 900, 1020, 45, 45, '', '', 0, '', '', '', '')")
        }
        val db = HarpyDb.open(context, OLD)
        val before = db.load().booking(1)!!
        db.bookings().save(before.copy(invoiceClientId = 2))
        val after = db.load().booking(1)!!
        db.close()
        assertEquals(Triple(1L, null, 1L), Triple(before.clientId, before.invoiceClientId, before.payerId))
        assertEquals(1L to 2L, after.clientId to after.payerId)
    }

    /** Harpy 1.24 and earlier didn't say which genres of music a client asked for. */
    @Test fun version10BookingsHaveNoGenre() = runBlocking {
        oldDatabase(10) { execSQL("INSERT INTO bookings (id, title, type, status, date, startMinute, endMinute, travelMinutes, setupMinutes, venue, address, returnKmTenths, runningOrder, dressCode, accessNotes, notes) VALUES (1, '', 'WEDDING', 'CONFIRMED', 20500, 900, 1020, 45, 45, '', '', 0, '', '', '', 'Loves Clair de Lune')") }
        val db = HarpyDb.open(context, OLD)
        val before = db.load()
        db.changeOwnGenres { adding("Bossa nova") }
        db.bookings().save(before.booking(1)!!.copy(genres = "Classical\nBossa nova"))
        val after = db.load()
        db.close()
        assertEquals(emptyList<OwnGenre>() to emptyList<String>(), before.ownGenres to before.booking(1)!!.genreList)
        assertEquals(listOf(OwnGenre(1, "Bossa nova")), after.ownGenres)
        assertEquals(before.booking(1)!!.copy(genres = "Classical\nBossa nova"), after.booking(1))
    }

    /** Harpy 1.20 and earlier had no fee on a booking. */
    @Test fun version6BookingsHaveNoFee() = runBlocking {
        oldDatabase(6) {
            execSQL("INSERT INTO bookings (id, title, type, status, date, startMinute, endMinute, travelMinutes, setupMinutes, venue, address, returnKmTenths, runningOrder, dressCode, accessNotes, notes) VALUES (1, '', 'WEDDING', 'ENQUIRY', 20812, 900, 1020, 45, 45, '', '', 0, '3 pm guests', '', '', '')")
        }
        val db = HarpyDb.open(context, OLD)
        val booking = db.load().bookings.single()
        db.close()
        assertEquals(listOf(null, false, "3 pm guests"), listOf(booking.feeCents, booking.feeProposed, booking.runningOrder))
    }

    /** Harpy 1.20 and earlier had nowhere to put a client's business. */
    @Test fun version6ClientsHaveNoBusiness() = runBlocking {
        oldDatabase(6) { execSQL("INSERT INTO clients VALUES (1, 'Priya', '04', 'p@example.com', '1 Example Street', 'likes Debussy', 'Pri')") }
        val db = HarpyDb.open(context, OLD)
        val data = db.load()
        db.close()
        assertEquals(Client(1, "Priya", "04", "p@example.com", "1 Example Street", "likes Debussy", "Pri"), data.clients.single())
        assertEquals(listOf("Priya", "1 Example Street", "p@example.com"), data.client(1).addressLines(forInvoice = true))
    }
}
