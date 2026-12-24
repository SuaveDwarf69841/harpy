package app.harpy.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert

/*
 * One DAO per feature, so features can grow without touching each other's queries.
 * Screens do not query: they read HarpyData, which reloads whenever a table changes.
 * The generated upserts return -1 on update; use the save functions, which always return the id.
 */

@Dao
abstract class ClientDao {
    @Query("SELECT * FROM clients ORDER BY name COLLATE NOCASE") abstract suspend fun all(): List<Client>
    @Upsert protected abstract suspend fun upsert(client: Client): Long
    suspend fun save(client: Client): Long = upsert(client).let { if (client.id == 0L) it else client.id }

    /** Throws if the client still has bookings or invoices, so check first. */
    @Delete abstract suspend fun delete(client: Client)
}

@Dao
abstract class BookingDao {
    @Query("SELECT * FROM bookings ORDER BY date, startMinute") abstract suspend fun all(): List<Booking>
    @Upsert protected abstract suspend fun upsert(booking: Booking): Long
    @Insert protected abstract suspend fun insertPacking(items: List<PackingItem>)
    @Query("SELECT packingTemplate FROM settings WHERE id = 1") protected abstract suspend fun packingTemplate(): String?

    /**
     * Saves the booking. A new one also gets its own copy of the packing checklist, except a lesson
     * with no travel, which has nothing to pack for.
     */
    @Transaction
    open suspend fun save(booking: Booking): Long {
        val row = upsert(booking)
        if (booking.id != 0L) return booking.id
        if (booking.type == BookingType.LESSON && booking.travelMinutes == 0) return row
        val labels = (packingTemplate() ?: DEFAULT_PACKING).lines().map { it.trim() }.filter { it.isNotEmpty() }
        insertPacking(labels.mapIndexed { i, label -> PackingItem(bookingId = row, label = label, position = i) })
        return row
    }

    /** Also removes its packing list and set list. Invoices and trips are kept, without the link. */
    @Delete abstract suspend fun delete(booking: Booking)
}

@Dao
abstract class PackingDao {
    @Query("SELECT * FROM packing_items ORDER BY position, id") abstract suspend fun all(): List<PackingItem>
    @Upsert abstract suspend fun save(item: PackingItem)
    @Delete abstract suspend fun delete(item: PackingItem)
    @Query("UPDATE packing_items SET packed = :packed WHERE id = :id") abstract suspend fun setPacked(id: Long, packed: Boolean)
    @Query("UPDATE packing_items SET packed = 0 WHERE bookingId = :bookingId") abstract suspend fun untickAll(bookingId: Long)
    @Query("SELECT COALESCE(MAX(position), -1) FROM packing_items WHERE bookingId = :bookingId") protected abstract suspend fun lastPosition(bookingId: Long): Int

    /** Adds to the end of the booking's list. */
    @Transaction
    open suspend fun add(bookingId: Long, labels: List<String>) {
        val next = lastPosition(bookingId) + 1
        labels.forEachIndexed { i, label -> save(PackingItem(bookingId = bookingId, label = label, position = next + i)) }
    }
}

@Dao
abstract class MusicDao {
    @Query("SELECT * FROM songs ORDER BY title COLLATE NOCASE") abstract suspend fun songs(): List<Song>
    @Upsert protected abstract suspend fun upsert(song: Song): Long
    @Query("UPDATE set_list_items SET title = :title WHERE songId = :songId") protected abstract suspend fun retitleItems(songId: Long, title: String)

    /** Saves the song. A corrected title also shows on the set lists it is already on. */
    @Transaction
    open suspend fun save(song: Song): Long {
        val row = upsert(song)
        if (song.id == 0L) return row
        retitleItems(song.id, song.title)
        return song.id
    }

    /** Set lists keep the title, without the link. */
    @Delete abstract suspend fun delete(song: Song)

    @Query("SELECT * FROM sheets ORDER BY position, id") abstract suspend fun sheets(): List<Sheet>
    @Insert protected abstract suspend fun insertSheets(sheets: List<Sheet>)
    @Delete abstract suspend fun delete(sheet: Sheet)
    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM sheets WHERE songId = :songId")
    protected abstract suspend fun nextSheetPosition(songId: Long): Int
    @Query("UPDATE sheets SET position = :position WHERE id = :id") protected abstract suspend fun setSheetPosition(id: Long, position: Int)

    /** Puts new [sheets] after the ones the song already has. */
    @Transaction
    open suspend fun addSheets(songId: Long, sheets: List<Sheet>) {
        val first = nextSheetPosition(songId)
        insertSheets(sheets.mapIndexed { i, sheet -> sheet.copy(id = 0, songId = songId, position = first + i) })
    }

    @Transaction
    open suspend fun reorderSheets(sheetIds: List<Long>) = sheetIds.forEachIndexed { i, id -> setSheetPosition(id, i) }

    @Query("SELECT * FROM set_list_items ORDER BY position, id") abstract suspend fun setListItems(): List<SetListItem>
    @Upsert abstract suspend fun saveItems(items: List<SetListItem>)
    @Delete abstract suspend fun delete(item: SetListItem)

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM set_list_items WHERE bookingId = :bookingId")
    protected abstract suspend fun nextPosition(bookingId: Long): Int

    /** Puts new [items] at the end of a booking's set list, in the order given. */
    @Transaction
    open suspend fun addItems(bookingId: Long, items: List<SetListItem>) {
        val first = nextPosition(bookingId)
        saveItems(items.mapIndexed { i, item -> item.copy(id = 0, bookingId = bookingId, position = first + i) })
    }

    @Query("UPDATE set_list_items SET position = :position WHERE id = :id") protected abstract suspend fun setPosition(id: Long, position: Int)

    /** Changes the order only, so it can't bring back an item removed in the meantime. */
    @Transaction
    open suspend fun reorder(itemIds: List<Long>) = itemIds.forEachIndexed { i, id -> setPosition(id, i) }

    /** Makes a new song from a request, links the two, and returns the song's id. */
    @Transaction
    open suspend fun addToRepertoire(item: SetListItem): Long =
        upsert(Song(title = item.title)).also { saveItems(listOf(item.copy(songId = it))) }
}

@Dao
abstract class InvoiceDao {
    @Query("SELECT * FROM invoices ORDER BY issueDate DESC, id DESC") abstract suspend fun all(): List<Invoice>
    @Query("SELECT * FROM invoice_lines ORDER BY position, id") abstract suspend fun lines(): List<InvoiceLine>
    @Query("SELECT * FROM payments ORDER BY date, id") abstract suspend fun payments(): List<Payment>
    @Query("SELECT * FROM packages ORDER BY name COLLATE NOCASE") abstract suspend fun packages(): List<ServicePackage>

    @Insert protected abstract suspend fun insert(invoice: Invoice): Long
    @Update abstract suspend fun update(invoice: Invoice)
    @Insert protected abstract suspend fun insertLines(lines: List<InvoiceLine>)
    @Query("DELETE FROM invoice_lines WHERE invoiceId = :invoiceId") protected abstract suspend fun clearLines(invoiceId: Long)
    @Query("SELECT * FROM settings WHERE id = 1") protected abstract suspend fun settings(): Settings?
    @Upsert protected abstract suspend fun saveSettings(settings: Settings)

    /** Saves a quote or invoice with all its lines. A new one is given the next number. */
    @Transaction
    open suspend fun save(invoice: Invoice, lines: List<InvoiceLine>): Long {
        val id = if (invoice.id == 0L) insert(invoice.copy(number = takeNumber(invoice.kind))) else {
            update(invoice)
            clearLines(invoice.id)
            invoice.id
        }
        insertLines(lines.mapIndexed { i, line -> line.copy(id = 0, invoiceId = id, position = i) })
        return id
    }

    private suspend fun takeNumber(kind: DocumentKind): String {
        val settings = settings() ?: Settings()
        return when (kind) {
            DocumentKind.QUOTE -> {
                saveSettings(settings.copy(nextQuoteNumber = settings.nextQuoteNumber + 1))
                "Q-%04d".format(settings.nextQuoteNumber)
            }
            DocumentKind.INVOICE -> {
                saveSettings(settings.copy(nextInvoiceNumber = settings.nextInvoiceNumber + 1))
                "INV-%04d".format(settings.nextInvoiceNumber)
            }
        }
    }

    /** For drafts and quotes. An invoice that was sent is a tax record: set it to VOID instead. */
    @Delete abstract suspend fun delete(invoice: Invoice)

    @Upsert abstract suspend fun save(payment: Payment)
    @Delete abstract suspend fun delete(payment: Payment)
    @Upsert abstract suspend fun save(servicePackage: ServicePackage)
    @Delete abstract suspend fun delete(servicePackage: ServicePackage)
}

@Dao
abstract class ExpenseDao {
    @Query("SELECT * FROM expenses ORDER BY date DESC, id DESC") abstract suspend fun expenses(): List<Expense>
    @Upsert protected abstract suspend fun upsert(expense: Expense): Long
    suspend fun save(expense: Expense): Long = upsert(expense).let { if (expense.id == 0L) it else expense.id }
    @Delete abstract suspend fun delete(expense: Expense)

    @Query("SELECT * FROM trips ORDER BY date DESC, id DESC") abstract suspend fun trips(): List<Trip>
    @Upsert abstract suspend fun save(trip: Trip)
    @Upsert abstract suspend fun saveTrips(trips: List<Trip>)
    @Delete abstract suspend fun delete(trip: Trip)
}

@Dao
abstract class TaxDao {
    @Query("SELECT * FROM km_rates") abstract suspend fun kmRates(): List<KmRate>
    @Upsert abstract suspend fun save(rate: KmRate)
    @Delete abstract suspend fun delete(rate: KmRate)
}

@Dao
abstract class SettingsDao {
    @Query("SELECT * FROM settings WHERE id = 1") abstract suspend fun get(): Settings?
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertIfMissing(settings: Settings)
    @Update abstract suspend fun update(settings: Settings)
}
