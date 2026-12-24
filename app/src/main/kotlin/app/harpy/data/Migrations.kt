package app.harpy.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/*
 * Each step takes the database from one released version to the next, so an update keeps every
 * record. Copy new CREATE statements from the exported file in app/schemas: Room compares the two.
 */

/** Adds the equipment register, and moves purchases recorded as "Harps and equipment" expenses into it. */
private val EQUIPMENT_REGISTER = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `bookings` ADD COLUMN `tripSkipped` INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS `equipment` (
               `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, `name` TEXT NOT NULL, `serial` TEXT NOT NULL,
               `supplier` TEXT NOT NULL, `boughtDate` INTEGER, `amountCents` INTEGER NOT NULL, `gstCents` INTEGER NOT NULL,
               `businessPercent` INTEGER NOT NULL, `receiptFile` TEXT, `businessFrom` INTEGER, `lastValueCents` INTEGER, `lastValueYear` INTEGER,
               `lifeYears` INTEGER, `soldDate` INTEGER, `soldCents` INTEGER NOT NULL, `soldGstCents` INTEGER NOT NULL, `notes` TEXT NOT NULL)""",
        )
        db.execSQL(
            """INSERT INTO equipment (kind, name, serial, supplier, boughtDate, amountCents, gstCents, businessPercent, receiptFile, soldCents, soldGstCents, notes)
               SELECT 'OTHER', CASE WHEN supplier = '' THEN 'Equipment' ELSE 'Bought from ' || supplier END, '', supplier, date, amountCents, gstCents,
               businessPercent, receiptFile, 0, 0, notes FROM expenses WHERE category = 'EQUIPMENT' ORDER BY id""",
        )
        db.execSQL("DELETE FROM expenses WHERE category = 'EQUIPMENT'")
    }
}

val MIGRATIONS = arrayOf(EQUIPMENT_REGISTER)
