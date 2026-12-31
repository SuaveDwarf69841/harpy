package app.harpy.data

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import java.time.LocalDate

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

    @Query("SELECT * FROM client_contacts ORDER BY position, id") abstract suspend fun contacts(): List<ClientContact>
    @Upsert protected abstract suspend fun upsertContacts(contacts: List<ClientContact>)
    @Query("DELETE FROM client_contacts WHERE clientId = :clientId AND id NOT IN (:kept)") protected abstract suspend fun removeOtherContacts(clientId: Long, kept: List<Long>)

    /** Saves the client with their [contacts], which is all of them: any others they had go. */
    @Transaction
    open suspend fun save(client: Client, contacts: List<ClientContact>): Long {
        val id = save(client)
        removeOtherContacts(id, contacts.map { it.id })
        upsertContacts(contacts.mapIndexed { i, contact -> contact.copy(clientId = id, position = i) })
        return id
    }

    @Delete protected abstract suspend fun remove(client: Client)
    @Query("SELECT COUNT(*) FROM bookings WHERE invoiceClientId = :clientId") protected abstract suspend fun bookingsBilledTo(clientId: Long): Int

    /** Takes their contacts too. Throws if the client still has bookings or invoices, so check first. */
    @Transaction
    open suspend fun delete(client: Client) {
        // The database doesn't know about this link, so it can't refuse by itself.
        if (bookingsBilledTo(client.id) > 0) throw SQLiteConstraintException("The invoice for a booking goes to this client")
        remove(client)
    }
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
        val row = upsert(if (booking.id == 0L) booking.copy(addedOn = LocalDate.now().toEpochDay()) else booking)
        if (booking.id != 0L) return booking.id
        if (booking.type == BookingType.LESSON && booking.travelMinutes == 0) return row
        val labels = (packingTemplate() ?: DEFAULT_PACKING).lines().map { it.trim() }.filter { it.isNotEmpty() }
        insertPacking(labels.mapIndexed { i, label -> PackingItem(bookingId = row, label = label, position = i) })
        return row
    }

    /** Also removes its packing list and set list. Invoices and trips are kept, without the link. */
    @Delete abstract suspend fun delete(booking: Booking)

    /** For ones that were free or paid for some other way, so that nothing asks for an invoice. */
    @Query("UPDATE bookings SET noCharge = :noCharge WHERE id IN (:ids)") abstract suspend fun setNoCharge(ids: List<Long>, noCharge: Boolean)

    @Query("SELECT * FROM time_off ORDER BY firstDay, id") abstract suspend fun timeOff(): List<TimeOff>
    @Upsert abstract suspend fun save(timeOff: TimeOff)
    @Delete abstract suspend fun delete(timeOff: TimeOff)

    /** The name comes before the id, because two devices can both add one at the same place and their ids differ. */
    @Query("SELECT * FROM own_booking_types ORDER BY position, name COLLATE NOCASE, id") abstract suspend fun ownTypes(): List<OwnBookingType>
    @Upsert abstract suspend fun saveOwnTypes(types: List<OwnBookingType>)
    @Delete abstract suspend fun deleteOwnTypes(types: List<OwnBookingType>)

    @Query("SELECT * FROM untold_changes") abstract suspend fun untoldChanges(): List<UntoldChange>
    /** Keeps the first one, because that is still what the client knows after a second change. */
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun remember(change: UntoldChange)
    @Query("DELETE FROM untold_changes WHERE bookingId IN (:bookingIds)") abstract suspend fun forgetChanges(bookingIds: List<Long>)
}

@Dao
abstract class PackingDao {
    @Query("SELECT * FROM packing_items ORDER BY position, id") abstract suspend fun all(): List<PackingItem>
    @Upsert abstract suspend fun save(item: PackingItem)
    @Delete abstract suspend fun delete(item: PackingItem)
    @Query("UPDATE packing_items SET packed = :packed WHERE id = :id") abstract suspend fun setPacked(id: Long, packed: Boolean)
    @Query("UPDATE packing_items SET packed = 0 WHERE bookingId = :bookingId") abstract suspend fun untickAll(bookingId: Long)
    @Query("SELECT COALESCE(MAX(position), -1) FROM packing_items WHERE bookingId = :bookingId") protected abstract suspend fun lastPosition(bookingId: Long): Int

    @Query("UPDATE packing_items SET position = :position WHERE id = :id") protected abstract suspend fun setPosition(id: Long, position: Int)

    /** Changes the order only, so it can't bring back an item removed in the meantime. */
    @Transaction
    open suspend fun reorder(itemIds: List<Long>) = itemIds.forEachIndexed { i, id -> setPosition(id, i) }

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

    @Insert protected abstract suspend fun insertSheets(sheets: List<Sheet>)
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

    @Query("SELECT * FROM sheets ORDER BY position, id") abstract suspend fun sheets(): List<Sheet>
    @Query("UPDATE sheets SET pages = :pages WHERE file = :file AND pages != :pages") abstract suspend fun setPages(file: String, pages: Int)
    @Upsert protected abstract suspend fun upsert(sheet: Sheet): Long
    suspend fun save(sheet: Sheet): Long = upsert(sheet).let { if (sheet.id == 0L) it else sheet.id }
    @Delete abstract suspend fun delete(sheet: Sheet)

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
    @Query("UPDATE invoices SET clientId = :clientId WHERE id IN (:ids)") abstract suspend fun makeOut(ids: Collection<Long>, clientId: Long)
    @Insert protected abstract suspend fun insertLines(lines: List<InvoiceLine>)
    @Query("DELETE FROM invoice_lines WHERE invoiceId = :invoiceId") protected abstract suspend fun clearLines(invoiceId: Long)
    @Query("SELECT * FROM settings WHERE id = 1") protected abstract suspend fun settings(): Settings?
    @Upsert protected abstract suspend fun saveSettings(settings: Settings)

    /** Saves a quote or invoice with all its lines. A new one without a number is given the next. */
    @Transaction
    open suspend fun save(invoice: Invoice, lines: List<InvoiceLine>): Long {
        val id = if (invoice.id == 0L) insert(if (invoice.number.isBlank()) invoice.copy(number = takeNumber(invoice.kind)) else invoice) else {
            update(invoice)
            clearLines(invoice.id)
            invoice.id
        }
        insertLines(lines.mapIndexed { i, line -> line.copy(id = 0, invoiceId = id, position = i) })
        return id
    }

    @Query("SELECT * FROM invoice_bookings") abstract suspend fun bookings(): List<InvoiceBooking>
    @Insert protected abstract suspend fun insertBookings(bookings: List<InvoiceBooking>)
    @Query("DELETE FROM invoice_bookings WHERE invoiceId = :invoiceId") protected abstract suspend fun clearBookings(invoiceId: Long)

    /** Says which bookings an invoice for several of them charges for, in place of any it had. */
    @Transaction
    open suspend fun cover(invoiceId: Long, bookingIds: List<Long>) {
        clearBookings(invoiceId)
        insertBookings(bookingIds.distinct().map { InvoiceBooking(invoiceId, it) })
    }

    /** Saves it along with the bookings it covers. */
    @Transaction
    open suspend fun save(invoice: Invoice, lines: List<InvoiceLine>, bookingIds: List<Long>): Long = save(invoice, lines).also { cover(it, bookingIds) }

    @Query("SELECT EXISTS (SELECT 1 FROM invoices WHERE number = :number)") protected abstract suspend fun isTaken(number: String): Boolean

    private suspend fun takeNumber(kind: DocumentKind): String {
        val settings = settings() ?: Settings()
        var next = when (kind) { DocumentKind.QUOTE -> settings.nextQuoteNumber; DocumentKind.INVOICE -> settings.nextInvoiceNumber }
        // One made on the website can have it already.
        while (isTaken(kind.number(next))) next++
        saveSettings(when (kind) { DocumentKind.QUOTE -> settings.copy(nextQuoteNumber = next + 1); DocumentKind.INVOICE -> settings.copy(nextInvoiceNumber = next + 1) })
        return kind.number(next)
    }

    /** Once it has gone by email. Leaves one that is already further along as it is. */
    @Query("UPDATE invoices SET status = 'SENT' WHERE id = :id AND status = 'DRAFT'") abstract suspend fun markSent(id: Long)

    /** For drafts and quotes. An invoice that was sent is a tax record: set it to VOID instead. */
    @Transaction
    open suspend fun delete(invoice: Invoice) {
        // A draft can have credit put towards it, which goes back to the invoice it came from.
        returnCredit(invoice.id)
        remove(invoice)
    }

    @Delete protected abstract suspend fun remove(invoice: Invoice)
    @Query("DELETE FROM payments WHERE creditInvoiceId = :id OR (invoiceId = :id AND creditInvoiceId IS NOT NULL)") protected abstract suspend fun returnCredit(id: Long)

    @Upsert protected abstract suspend fun upsert(payment: Payment): Long
    suspend fun save(payment: Payment): Long = upsert(payment).let { if (payment.id == 0L) it else payment.id }
    @Delete abstract suspend fun delete(payment: Payment)
    @Upsert protected abstract suspend fun upsert(servicePackage: ServicePackage): Long
    suspend fun save(servicePackage: ServicePackage): Long = upsert(servicePackage).let { if (servicePackage.id == 0L) it else servicePackage.id }
    @Delete protected abstract suspend fun remove(servicePackage: ServicePackage)
    @Query("UPDATE bookings SET packageId = NULL WHERE packageId = :packageId") protected abstract suspend fun unlinkBookings(packageId: Long)

    /** Bookings that were priced from it keep their fee. */
    @Transaction
    open suspend fun delete(servicePackage: ServicePackage) {
        unlinkBookings(servicePackage.id)
        remove(servicePackage)
    }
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

    /** The trip log stops asking about this booking. */
    @Query("UPDATE bookings SET tripSkipped = 1 WHERE id = :bookingId") abstract suspend fun skipTrip(bookingId: Long)
    @Delete abstract suspend fun delete(trip: Trip)

    @Query("SELECT * FROM equipment ORDER BY name COLLATE NOCASE, id") abstract suspend fun equipment(): List<Equipment>
    @Upsert protected abstract suspend fun upsert(equipment: Equipment): Long
    suspend fun save(equipment: Equipment): Long = upsert(equipment).let { if (equipment.id == 0L) it else equipment.id }
    @Delete abstract suspend fun delete(equipment: Equipment)

    /** Files a purchase in the equipment register instead, so it is never counted in both. */
    @Transaction
    open suspend fun moveToEquipment(expense: Expense, kind: EquipmentKind, name: String, otherKind: String = ""): Long {
        if (expense.id != 0L) delete(expense)
        return save(
            Equipment(
                kind = kind, name = name, supplier = expense.supplier, boughtDate = expense.date, amountCents = expense.amountCents,
                gstCents = expense.gstCents, businessPercent = expense.businessPercent, receiptFile = expense.receiptFile, notes = expense.notes,
                supplierAbn = expense.supplierAbn, otherKind = otherKind,
            ),
        )
    }
}

@Dao
abstract class StudentDao {
    @Query("SELECT * FROM students ORDER BY name COLLATE NOCASE") abstract suspend fun students(): List<Student>
    @Upsert protected abstract suspend fun upsert(student: Student): Long
    suspend fun save(student: Student): Long = upsert(student).let { if (student.id == 0L) it else student.id }
    @Delete protected abstract suspend fun remove(student: Student)
    @Query("UPDATE bookings SET studentId = NULL WHERE studentId = :studentId") protected abstract suspend fun unlinkBookings(studentId: Long)

    /** Their lesson notes go too. Their lessons stay, without the name. */
    @Transaction
    open suspend fun delete(student: Student) {
        unlinkBookings(student.id)
        remove(student)
    }

    @Query("SELECT * FROM lesson_notes ORDER BY date DESC, id DESC") abstract suspend fun notes(): List<LessonNote>
    @Upsert protected abstract suspend fun upsert(lessonNote: LessonNote): Long
    suspend fun save(lessonNote: LessonNote): Long = upsert(lessonNote).let { if (lessonNote.id == 0L) it else lessonNote.id }
    @Delete abstract suspend fun delete(lessonNote: LessonNote)
}

@Dao
abstract class ContractDao {
    @Query("SELECT * FROM contracts ORDER BY date DESC, id DESC") abstract suspend fun all(): List<Contract>
    @Upsert protected abstract suspend fun upsert(contract: Contract): Long
    suspend fun save(contract: Contract): Long = upsert(contract).let { if (contract.id == 0L) it else contract.id }
    /** Only for one that isn't signed. A signed contract is a record: set it to CANCELLED instead. */
    @Delete abstract suspend fun delete(contract: Contract)

    @Query("SELECT * FROM contract_wordings") abstract suspend fun wordings(): List<ContractWording>
    @Upsert abstract suspend fun save(wording: ContractWording)
    @Query("DELETE FROM contract_wordings WHERE kind = :kind") abstract suspend fun forgetWording(kind: ContractKind)

    @Query("SELECT * FROM branding WHERE id = 1") abstract suspend fun branding(): Branding?
    @Upsert abstract suspend fun save(branding: Branding)

    /** Keeps the harpist's signature for next time and leaves the rest of the branding as it is. */
    @Transaction
    open suspend fun saveSignature(signature: String) = save((branding() ?: Branding()).copy(signature = signature))
}

@Dao
abstract class HarpDao {
    @Query("SELECT * FROM harp_profiles") abstract suspend fun profiles(): List<HarpProfile>
    @Upsert abstract suspend fun save(profile: HarpProfile)
    @Query("UPDATE harp_profiles SET toBuy = :strings WHERE equipmentId = :equipmentId") abstract suspend fun setToBuy(equipmentId: Long, strings: String)

    @Query("SELECT * FROM care_jobs ORDER BY id") abstract suspend fun jobs(): List<CareJob>
    @Upsert protected abstract suspend fun upsert(careJob: CareJob): Long
    suspend fun save(careJob: CareJob): Long = upsert(careJob).let { if (careJob.id == 0L) it else careJob.id }
    @Query("UPDATE care_jobs SET bookedFor = NULL WHERE id = :id") protected abstract suspend fun clearVisit(id: Long)

    /** What was done for it stays in the log. */
    @Delete abstract suspend fun delete(careJob: CareJob)

    @Query("SELECT * FROM care_entries ORDER BY date DESC, id DESC") abstract suspend fun entries(): List<CareEntry>
    @Upsert protected abstract suspend fun upsert(careEntry: CareEntry): Long

    /** Saves the entry. Logging a job for the first time also means its visit has happened. */
    @Transaction
    open suspend fun save(careEntry: CareEntry): Long {
        val row = upsert(careEntry)
        if (careEntry.id != 0L) return careEntry.id
        careEntry.jobId?.let { clearVisit(it) }
        return row
    }

    @Delete abstract suspend fun delete(careEntry: CareEntry)

    /** First-time setup: the harp's strings and the work that comes round. */
    @Transaction
    open suspend fun setUp(profile: HarpProfile, jobs: List<CareJob>) {
        save(profile)
        jobs.forEach { save(it) }
    }
}

@Dao
abstract class TaxDao {
    @Query("SELECT * FROM km_rates") abstract suspend fun kmRates(): List<KmRate>
    @Upsert abstract suspend fun save(rate: KmRate)
    @Delete abstract suspend fun delete(rate: KmRate)

    @Query("SELECT * FROM tax_years") abstract suspend fun taxYears(): List<TaxYearDetails>
    @Upsert abstract suspend fun save(details: TaxYearDetails)

    @Query("SELECT * FROM other_income ORDER BY date DESC, id DESC") abstract suspend fun otherIncome(): List<OtherIncome>
    @Upsert abstract suspend fun save(income: OtherIncome)
    @Delete abstract suspend fun delete(income: OtherIncome)

    @Query("SELECT * FROM home_hours ORDER BY date DESC, id DESC") abstract suspend fun homeHours(): List<HomeHours>
    @Upsert abstract suspend fun saveHours(hours: List<HomeHours>)
    @Delete abstract suspend fun delete(hours: HomeHours)
}

@Dao
abstract class BankDao {
    @Query("SELECT * FROM bank_lines ORDER BY date DESC, id DESC") abstract suspend fun lines(): List<BankLine>
    @Insert abstract suspend fun add(lines: List<BankLine>)
    @Query("UPDATE bank_lines SET answer = :answer WHERE id IN (:ids)") protected abstract suspend fun answer(ids: List<Long>, answer: BankLineAnswer)

    /** In parts, because older phones only allow 999 values in one question. */
    @Transaction
    open suspend fun answerAll(ids: List<Long>, answer: BankLineAnswer) = ids.chunked(500).forEach { answer(it, answer) }
    @Query("DELETE FROM bank_lines WHERE loadedAt = :loadedAt") abstract suspend fun removeFile(loadedAt: Long)
    @Query("DELETE FROM bank_lines WHERE date BETWEEN :from AND :to") abstract suspend fun remove(from: Long, to: Long)
}

/** Only for Undo.kt, which keeps these rows and their files in step. */
@Dao
abstract class UndoDao {
    @Query("SELECT * FROM deleted_records ORDER BY deletedAt DESC, id DESC") abstract suspend fun all(): List<DeletedRecord>
    @Insert abstract suspend fun add(record: DeletedRecord): Long
    @Delete abstract suspend fun forget(records: List<DeletedRecord>)
}

@Dao
abstract class FollowUpDao {
    @Query("SELECT * FROM follow_ups") abstract suspend fun all(): List<FollowUp>
    @Upsert abstract suspend fun save(followUp: FollowUp)
    @Delete abstract suspend fun delete(followUp: FollowUp)
}

@Dao
abstract class GigDao {
    @Query("SELECT * FROM gigs ORDER BY id") abstract suspend fun all(): List<Gig>
    @Upsert protected abstract suspend fun upsert(gig: Gig): Long
    suspend fun save(gig: Gig): Long = upsert(gig).let { if (gig.id == 0L) it else gig.id }

    @Query("SELECT * FROM gig_tasks ORDER BY position, id") abstract suspend fun tasks(): List<GigTask>
    @Upsert abstract suspend fun saveTasks(tasks: List<GigTask>)
    @Delete abstract suspend fun delete(task: GigTask)
    @Query("UPDATE gig_tasks SET state = :state WHERE id = :id") abstract suspend fun setState(id: Long, state: GigTaskState)
    @Query("UPDATE gig_tasks SET daysBefore = :daysBefore WHERE id = :id") protected abstract suspend fun setDaysBefore(id: Long, daysBefore: Int)
    @Query("UPDATE gig_tasks SET position = :position WHERE id = :id") protected abstract suspend fun setPosition(id: Long, position: Int)
    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM gig_tasks WHERE gigId = :gigId") protected abstract suspend fun nextPosition(gigId: Long): Int

    /** Saves the task. A new one goes after the others. */
    @Transaction
    open suspend fun save(task: GigTask) = saveTasks(listOf(if (task.id == 0L) task.copy(position = nextPosition(task.gigId)) else task))

    /** Changes when tasks are due and nothing else, by id. */
    @Transaction
    open suspend fun moveTasks(daysBefore: Map<Long, Int>) = daysBefore.forEach { (id, days) -> setDaysBefore(id, days) }

    @Transaction
    open suspend fun reorder(taskIds: List<Long>) = taskIds.forEachIndexed { i, id -> setPosition(id, i) }

    @Query("SELECT * FROM musicians ORDER BY name COLLATE NOCASE") abstract suspend fun musicians(): List<Musician>
    @Upsert protected abstract suspend fun upsert(musician: Musician): Long
    @Query("SELECT * FROM musician_gear ORDER BY position, id") abstract suspend fun musicianGear(): List<MusicianGear>
    @Upsert protected abstract suspend fun upsertMusicianGear(gear: List<MusicianGear>)
    @Query("DELETE FROM musician_gear WHERE musicianId = :musicianId AND id NOT IN (:kept)") protected abstract suspend fun removeOtherGear(musicianId: Long, kept: List<Long>)

    /** Saves the musician with their [gear], which is all of it: anything else they had goes. */
    @Transaction
    open suspend fun save(musician: Musician, gear: List<MusicianGear>): Long {
        val id = upsert(musician).let { if (musician.id == 0L) it else musician.id }
        removeOtherGear(id, gear.map { it.id })
        upsertMusicianGear(gear.mapIndexed { i, item -> item.copy(musicianId = id, position = i) })
        return id
    }

    /** Takes them off every gig too. */
    @Delete abstract suspend fun delete(musician: Musician)

    @Query("SELECT * FROM gig_musicians ORDER BY gigId, musicianId") abstract suspend fun players(): List<GigMusician>
    @Upsert abstract suspend fun savePlayers(players: List<GigMusician>)
    @Delete abstract suspend fun delete(player: GigMusician)

    @Query("SELECT * FROM gig_gear ORDER BY position, id") abstract suspend fun gear(): List<GigGear>
    @Upsert protected abstract suspend fun upsertGear(gear: List<GigGear>)
    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM gig_gear WHERE gigId = :gigId") protected abstract suspend fun nextGearPosition(gigId: Long): Int
    @Query("UPDATE gig_gear SET ready = :ready WHERE id = :id") abstract suspend fun setReady(id: Long, ready: Boolean)
    @Delete abstract suspend fun delete(gear: GigGear)

    /** Saves [gear] for one gig. What is new goes after the rest. */
    @Transaction
    open suspend fun saveGear(gigId: Long, gear: List<GigGear>) {
        val next = nextGearPosition(gigId)
        upsertGear(gear.mapIndexed { i, item -> if (item.id == 0L) item.copy(gigId = gigId, position = next + i) else item })
    }

    @Query("SELECT * FROM demos ORDER BY title COLLATE NOCASE, id") abstract suspend fun demos(): List<Demo>
    @Upsert protected abstract suspend fun upsert(demo: Demo): Long
    suspend fun save(demo: Demo): Long = upsert(demo).let { if (demo.id == 0L) it else demo.id }
    @Delete abstract suspend fun delete(demo: Demo)

    @Query("SELECT * FROM gig_counts ORDER BY day") abstract suspend fun counts(): List<GigCount>
    @Upsert abstract suspend fun save(count: GigCount)
    @Delete abstract suspend fun delete(count: GigCount)
}

@Dao
abstract class SettingsDao {
    @Query("SELECT * FROM settings WHERE id = 1") abstract suspend fun get(): Settings?
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertIfMissing(settings: Settings)
    @Update abstract suspend fun update(settings: Settings)

    /** Does nothing once there is a key. */
    @Query("UPDATE settings SET calendarKey = :key WHERE id = 1 AND calendarKey = ''") abstract suspend fun setCalendarKey(key: String)

    @Query("UPDATE settings SET mapsKey = :key WHERE id = 1") abstract suspend fun setMapsKey(key: String)
    @Query("UPDATE settings SET startAddress = :address WHERE id = 1") abstract suspend fun setStartAddress(address: String)
}
