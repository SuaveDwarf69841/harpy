package app.harpy.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/*
 * Storage conventions, used by every table:
 *  - money is a Long in cents; prices and expenses include any GST
 *  - a date is a Long epoch day (LocalDate.toEpochDay()); a time is an Int of minutes after midnight
 *  - distance is a Long in tenths of a kilometre
 *  - id 0 means "not saved yet"
 * Entities are @Serializable so a half-filled form can survive rotation (see ui/Draft.kt).
 */

@Serializable
@Entity(tableName = "clients")
data class Client(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String = "",
    val phone: String = "",
    val email: String = "",
    val address: String = "",
    val notes: String = "",
)

enum class BookingType(val label: String) {
    WEDDING("Wedding"), EVENT("Event"), FUNERAL("Funeral"), LESSON("Lesson"), OTHER("Other")
}

enum class BookingStatus(val label: String) {
    ENQUIRY("Enquiry"), CONFIRMED("Confirmed"), COMPLETED("Completed"), CANCELLED("Cancelled")
}

@Serializable
@Entity(
    tableName = "bookings",
    foreignKeys = [ForeignKey(Client::class, ["id"], ["clientId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("clientId"), Index("date")],
)
data class Booking(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String = "",
    val type: BookingType = BookingType.WEDDING,
    val status: BookingStatus = BookingStatus.CONFIRMED,
    val clientId: Long? = null,
    /** Day the harpist starts playing. */
    val date: Long,
    val startMinute: Int = 15 * 60,
    /** At or before [startMinute] means the booking finishes after midnight. */
    val endMinute: Int = 17 * 60,
    /** One-way travel time. */
    val travelMinutes: Int = 0,
    val setupMinutes: Int = 0,
    val venue: String = "",
    val address: String = "",
    /** Return trip, in tenths of a kilometre. */
    val returnKmTenths: Long = 0,
    val runningOrder: String = "",
    val dressCode: String = "",
    /** Stairs, lifts, parking, shade for the harp. */
    val accessNotes: String = "",
    val notes: String = "",
    /** There is no car trip to log, such as when someone else drove. Stops the trip log asking. */
    val tripSkipped: Boolean = false,
)

@Serializable
@Entity(
    tableName = "packing_items",
    foreignKeys = [ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bookingId")],
)
data class PackingItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookingId: Long,
    val label: String,
    val packed: Boolean = false,
    val position: Int = 0,
)

@Serializable
@Entity(tableName = "songs")
data class Song(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String = "",
    val composer: String = "",
    /** Moods and occasions, comma separated. Read them with [tagList]. */
    val tags: String = "",
    val minutes: Int = 0,
    /** Key, lever or pedal changes, where the music is kept. */
    val notes: String = "",
) {
    val tagList: List<String> get() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}

@Serializable
@Entity(
    tableName = "set_list_items",
    foreignKeys = [
        ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Song::class, ["id"], ["songId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("bookingId"), Index("songId")],
)
data class SetListItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookingId: Long,
    /** Null for a client request that is not in the repertoire. */
    val songId: Long? = null,
    /** Always filled in, so the set list still reads properly if the song is deleted. */
    val title: String,
    /** Where it is played, such as "Processional". */
    val moment: String = "",
    val requestedByClient: Boolean = false,
    val position: Int = 0,
)

/** A price-list entry that can be dropped into a quote or invoice. */
@Serializable
@Entity(tableName = "packages")
data class ServicePackage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String = "",
    val description: String = "",
    val priceCents: Long = 0,
)

enum class DocumentKind(val label: String) { QUOTE("Quote"), INVOICE("Invoice") }

/** ACCEPTED and DECLINED apply to quotes, VOID to invoices. "Paid" and "overdue" are worked out, not stored. */
enum class DocumentStatus(val label: String) {
    DRAFT("Draft"), SENT("Sent"), ACCEPTED("Accepted"), DECLINED("Declined"), VOID("Void")
}

enum class IncomeType(val label: String) { EVENTS("Events"), LESSONS("Lessons") }

/** A quote or an invoice. */
@Serializable
@Entity(
    tableName = "invoices",
    foreignKeys = [
        ForeignKey(Client::class, ["id"], ["clientId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("clientId"), Index("bookingId"), Index("number", unique = true)],
)
data class Invoice(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: DocumentKind = DocumentKind.INVOICE,
    /** Given by InvoiceDao.create, for example INV-0001. */
    val number: String = "",
    val status: DocumentStatus = DocumentStatus.DRAFT,
    val incomeType: IncomeType = IncomeType.EVENTS,
    val clientId: Long,
    val bookingId: Long? = null,
    val issueDate: Long,
    /** Payment due date, or the date a quote expires. */
    val dueDate: Long,
    val depositCents: Long = 0,
    val depositDueDate: Long? = null,
    /** Copied from settings when created, so registering for GST later never rewrites old invoices. */
    val includesGst: Boolean = false,
    val notes: String = "",
    /** The quote this invoice was made from. Not a foreign key: the quote may be deleted later. */
    val quoteId: Long? = null,
)

@Serializable
@Entity(
    tableName = "invoice_lines",
    foreignKeys = [ForeignKey(Invoice::class, ["id"], ["invoiceId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("invoiceId")],
)
data class InvoiceLine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val invoiceId: Long = 0,
    val description: String = "",
    val quantity: Int = 1,
    /** Negative for a discount. */
    val unitCents: Long = 0,
    val position: Int = 0,
)

/** Money received. These dates decide which financial year the income falls in (cash basis). */
@Serializable
@Entity(
    tableName = "payments",
    foreignKeys = [ForeignKey(Invoice::class, ["id"], ["invoiceId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("invoiceId"), Index("date")],
)
data class Payment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val invoiceId: Long,
    val date: Long,
    val amountCents: Long = 0,
    val method: String = "Bank transfer",
)

enum class ExpenseCategory(val label: String) {
    STRINGS("Strings"),
    REPAIRS("Repairs and regulation"),
    INSURANCE("Insurance"),
    SHEET_MUSIC("Sheet music"),
    CLOTHING("Performance clothing"),
    PARKING("Parking and tolls"),
    TRAVEL("Flights and accommodation"),
    ADVERTISING("Advertising"),
    PHONE("Phone and internet"),
    TRAINING("Training"),
    ADMIN("Fees and software"),

    /** Never stored with an expense: the form saves these purchases as [Equipment] instead. */
    EQUIPMENT("Harps and equipment"),
    OTHER("Other"),
}

@Serializable
@Entity(tableName = "expenses", indices = [Index("date")])
data class Expense(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: Long,
    val supplier: String = "",
    val category: ExpenseCategory = ExpenseCategory.STRINGS,
    val amountCents: Long = 0,
    /** GST that can be claimed back. Leave at 0 when not registered for GST. */
    val gstCents: Long = 0,
    val businessPercent: Int = 100,
    /** File name inside Receipts.dir, or null. */
    val receiptFile: String? = null,
    val notes: String = "",
)

enum class EquipmentKind(val label: String) {
    HARP("Harp"), SOUND("Amp or microphone"), COMPUTER("Computer or tablet"), ACCESSORY("Stool, stand or trolley"), OTHER("Other")
}

/**
 * Something the business owns and keeps using, and the only record of buying it. The price, GST and
 * business share mean what they do on [Expense]. Care entries for a harp point here too, so a harp
 * may have no price or date.
 */
@Serializable
@Entity(tableName = "equipment")
data class Equipment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: EquipmentKind = EquipmentKind.HARP,
    val name: String = "",
    val serial: String = "",
    val supplier: String = "",
    /** Null when it isn't known. */
    val boughtDate: Long? = null,
    val amountCents: Long = 0,
    val gstCents: Long = 0,
    val businessPercent: Int = 100,
    /** File name inside Receipts.dir, or null. */
    val receiptFile: String? = null,
    /** First day used for the business, when that is later than [boughtDate]. */
    val businessFrom: Long? = null,
    /** The business part still to be claimed on 30 June [lastValueYear], if an accountant was already depreciating it. */
    val lastValueCents: Long? = null,
    val lastValueYear: Int? = null,
    /** Effective life. Only needed by a business that doesn't use the small business depreciation rules. */
    val lifeYears: Int? = null,
    /** The day it was sold, lost or scrapped. Null while it is still owned. */
    val soldDate: Long? = null,
    val soldCents: Long = 0,
    /** GST inside [soldCents], owed to the ATO. */
    val soldGstCents: Long = 0,
    val notes: String = "",
)

@Serializable
@Entity(
    tableName = "trips",
    foreignKeys = [ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("bookingId"), Index("date")],
)
data class Trip(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: Long,
    val purpose: String = "",
    val fromPlace: String = "Home",
    val toPlace: String = "",
    /** Total distance driven for this trip, both ways if it was a return trip. */
    val kmTenths: Long = 0,
    /** The 5,000 km cap applies to each car separately. */
    val car: String = "",
    val bookingId: Long? = null,
)

/** Cents-per-kilometre rate that replaces the built-in one for a financial year. */
@Serializable
@Entity(tableName = "km_rates")
data class KmRate(@PrimaryKey val financialYear: Int, val cents: Int)

/** Always exactly one row, with id 1. */
@Serializable
@Entity(tableName = "settings")
data class Settings(
    @PrimaryKey val id: Int = 1,
    val businessName: String = "",
    val abn: String = "",
    val phone: String = "",
    val email: String = "",
    val address: String = "",
    /** Bank details and anything else printed at the foot of an invoice. */
    val paymentDetails: String = "",
    val gstRegistered: Boolean = false,
    val paymentTermDays: Int = 14,
    val travelFeeCentsPerKm: Long = 0,
    val defaultTravelMinutes: Int = 30,
    val defaultSetupMinutes: Int = 45,
    val defaultCar: String = "",
    /** One item per line; copied onto each new booking that needs packing for. */
    val packingTemplate: String = DEFAULT_PACKING,
    val remindersOn: Boolean = true,
    val reminderMinute: Int = 17 * 60,
    val nextQuoteNumber: Int = 1,
    val nextInvoiceNumber: Int = 1,
)

const val DEFAULT_PACKING = """Harp and cover
Tuning key
Electronic tuner
Spare strings
Music stand and light
Sheet music or tablet
Stool
Trolley
Performance clothes
Extension lead"""
