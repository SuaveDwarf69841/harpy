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
import java.time.LocalDate

/**
 * Version 1 shipped in Harpy 1.0, version 2 in 1.1, version 3 in 1.6, version 4 in 1.7,
 * version 5 in 1.11, version 6 in 1.12, version 7 in 1.21, version 8 in 1.22, version 9 in 1.23 and version 10 in 1.24. Version 11 is for 1.25. Raising the version needs a migration, because
 * people's tax records live here, and HarpyMigrationTest has to cover it. A version can still change until it ships.
 * Never use a destructive fallback.
 */
@Database(
    entities = [
        Client::class, ClientContact::class, Booking::class, PackingItem::class, Song::class, SetListItem::class,
        ServicePackage::class, Invoice::class, InvoiceLine::class, Payment::class,
        Expense::class, Trip::class, KmRate::class, Settings::class,
        Student::class, LessonNote::class, Sheet::class, Branding::class, Contract::class, ContractWording::class,
        Equipment::class, HarpProfile::class, CareJob::class, CareEntry::class, TaxYearDetails::class,
        OtherIncome::class, HomeHours::class, BankLine::class, DeletedRecord::class, FollowUp::class,
        InvoiceBooking::class, TimeOff::class, UntoldChange::class, OwnBookingType::class,
        Gig::class, GigTask::class, Musician::class, MusicianGear::class, GigMusician::class, GigGear::class, Demo::class, GigCount::class,
    ],
    version = 11,
    autoMigrations = [
        AutoMigration(from = 1, to = 2, spec = To2::class), AutoMigration(from = 2, to = 3, spec = To3::class),
        AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11),
    ],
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
    abstract fun bank(): BankDao
    abstract fun undo(): UndoDao
    abstract fun followUps(): FollowUpDao
    abstract fun gigs(): GigDao

    /** Everything, read in one transaction so the tables always agree with each other. */
    suspend fun load(): HarpyData = withTransaction {
        HarpyData(
            clients = clients().all(),
            clientContacts = clients().contacts(),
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
            otherIncome = tax().otherIncome(),
            homeHours = tax().homeHours(),
            bankLines = bank().lines(),
            deleted = undo().all(),
            followUps = followUps().all(),
            invoiceBookings = invoices().bookings(),
            timeOff = bookings().timeOff(),
            untoldChanges = bookings().untoldChanges(),
            ownBookingTypes = bookings().ownTypes(),
            gigs = gigs().all(),
            gigTasks = gigs().tasks(),
            musicians = gigs().musicians(),
            musicianGear = gigs().musicianGear(),
            gigMusicians = gigs().players(),
            gigGear = gigs().gear(),
            demos = gigs().demos(),
            gigCounts = gigs().counts(),
        )
    }

    fun observe(): Flow<HarpyData> = invalidationTracker.createFlow(*TABLES).conflate().map { load() }

    companion object {
        const val FILE = "harpy.db"

        private val TABLES = arrayOf(
            "clients", "client_contacts", "bookings", "packing_items", "songs", "set_list_items", "packages", "invoices",
            "invoice_lines", "payments", "expenses", "trips", "km_rates", "settings",
            "students", "lesson_notes", "sheets", "branding", "contracts", "contract_wordings",
            "equipment", "harp_profiles", "care_jobs", "care_entries", "tax_years",
            "other_income", "home_hours", "bank_lines", "deleted_records", "follow_ups",
            "invoice_bookings", "time_off", "untold_changes", "own_booking_types",
            "gigs", "gig_tasks", "musicians", "musician_gear", "gig_musicians", "gig_gear", "demos", "gig_counts",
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

/** Nobody knows when an old enquiry came in, so its week of quiet starts now. */
internal class To3 : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE bookings SET addedOn = ${LocalDate.now().toEpochDay()} WHERE status = 'ENQUIRY'")
    }
}
