package app.harpy.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map

/**
 * Version 1 shipped in Harpy 1.0. Raising the version needs a migration, because people's tax records
 * live here, and HarpyMigrationTest has to cover it. A version can still change until it ships.
 * Never use a destructive fallback.
 */
@Database(
    entities = [
        Client::class, Booking::class, PackingItem::class, Song::class, SetListItem::class,
        ServicePackage::class, Invoice::class, InvoiceLine::class, Payment::class,
        Expense::class, Trip::class, KmRate::class, Settings::class,
        Student::class, LessonNote::class, Sheet::class, Branding::class, Contract::class, ContractWording::class,
        Equipment::class, HarpProfile::class, CareJob::class, CareEntry::class, TaxYearDetails::class,
    ],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2, spec = To2::class)],
)
abstract class HarpyDb : RoomDatabase() {
    abstract fun clients(): ClientDao
    abstract fun bookings(): BookingDao
    abstract fun packing(): PackingDao
    abstract fun music(): MusicDao
    abstract fun invoices(): InvoiceDao
    abstract fun expenses(): ExpenseDao
    abstract fun tax(): TaxDao
    abstract fun settings(): SettingsDao
    abstract fun students(): StudentDao
    abstract fun contracts(): ContractDao
    abstract fun harps(): HarpDao

    /** Everything, read in one transaction so the tables always agree with each other. */
    suspend fun load(): HarpyData = withTransaction {
        HarpyData(
            clients = clients().all(),
            bookings = bookings().all(),
            packing = packing().all(),
            songs = music().songs(),
            setListItems = music().setListItems(),
            packages = invoices().packages(),
            invoices = invoices().all(),
            invoiceLines = invoices().lines(),
            payments = invoices().payments(),
            expenses = expenses().expenses(),
            trips = expenses().trips(),
            kmRates = tax().kmRates(),
            settings = settings().get() ?: Settings(),
            branding = contracts().branding() ?: Branding(),
            students = students().students(),
            lessonNotes = students().notes(),
            sheets = music().sheets(),
            contracts = contracts().all(),
            contractWordings = contracts().wordings(),
            equipment = expenses().equipment(),
            harpProfiles = harps().profiles(),
            careJobs = harps().jobs(),
            careEntries = harps().entries(),
            taxYearDetails = tax().taxYears(),
        )
    }

    fun observe(): Flow<HarpyData> = invalidationTracker.createFlow(*TABLES).conflate().map { load() }

    companion object {
        const val FILE = "harpy.db"

        private val TABLES = arrayOf(
            "clients", "bookings", "packing_items", "songs", "set_list_items", "packages", "invoices",
            "invoice_lines", "payments", "expenses", "trips", "km_rates", "settings",
            "students", "lesson_notes", "sheets", "branding", "contracts", "contract_wordings",
            "equipment", "harp_profiles", "care_jobs", "care_entries", "tax_years",
        )

        fun open(context: Context, file: String = FILE): HarpyDb =
            Room.databaseBuilder(context, HarpyDb::class.java, file)
                // Keeps the database in a single file, which makes a future backup a simple copy.
                .setJournalMode(JournalMode.TRUNCATE)
                .build()
    }
}

/** Harps and gear move out of expenses into their own register, so each purchase is counted once. */
internal class To2 : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """INSERT INTO equipment (kind, name, serial, supplier, boughtDate, amountCents, gstCents, businessPercent, receiptFile, soldCents, soldGstCents, notes)
               SELECT 'OTHER', CASE WHEN supplier = '' THEN 'Equipment' ELSE 'Bought from ' || supplier END, '', supplier, date,
                      amountCents, gstCents, businessPercent, receiptFile, 0, 0, notes
               FROM expenses WHERE category = 'EQUIPMENT' ORDER BY id""",
        )
        db.execSQL("DELETE FROM expenses WHERE category = 'EQUIPMENT'")
    }
}
