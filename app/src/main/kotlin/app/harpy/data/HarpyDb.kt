package app.harpy.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map

/**
 * Raising the version needs a Migration, because people's tax records live here.
 * Never use a destructive fallback.
 */
@Database(
    entities = [
        Client::class, Booking::class, PackingItem::class, Song::class, SetListItem::class,
        ServicePackage::class, Invoice::class, InvoiceLine::class, Payment::class,
        Expense::class, Trip::class, Equipment::class, KmRate::class, Settings::class,
    ],
    version = 2,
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
            equipment = expenses().equipment(),
            kmRates = tax().kmRates(),
            settings = settings().get() ?: Settings(),
        )
    }

    fun observe(): Flow<HarpyData> = invalidationTracker.createFlow(*TABLES).conflate().map { load() }

    companion object {
        const val FILE = "harpy.db"

        private val TABLES = arrayOf(
            "clients", "bookings", "packing_items", "songs", "set_list_items", "packages", "invoices",
            "invoice_lines", "payments", "expenses", "trips", "equipment", "km_rates", "settings",
        )

        fun open(context: Context): HarpyDb =
            Room.databaseBuilder(context, HarpyDb::class.java, FILE)
                // Keeps the database in a single file, which makes a future backup a simple copy.
                .setJournalMode(JournalMode.TRUNCATE)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
