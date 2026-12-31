package app.harpy.data

import androidx.room.ColumnInfo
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
 *  - a column added after version 1.0 is nullable or has @ColumnInfo(defaultValue), so old records can be carried over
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
    /** What to call them in messages, such as Mia for Mia Hart. Empty means their whole name. */
    @ColumnInfo(defaultValue = "") val greetingName: String = "",
    /** The business they are, or work for. Paper is made out to it, and [name] is who to ask for. See ClientBusiness.kt. */
    @ColumnInfo(defaultValue = "") val businessName: String = "",
    @ColumnInfo(defaultValue = "") val abn: String = "",
    /** Where invoices and receipts go when that isn't [email], such as an accounts department. */
    @ColumnInfo(defaultValue = "") val invoiceEmail: String = "",
    /** The address on invoices and receipts when that isn't [address]. */
    @ColumnInfo(defaultValue = "") val invoiceAddress: String = "",
)

/**
 * Somebody else to reach about a client, or another number or email for the client themselves, which has no [name].
 * The client's own details stay the main ones: they go on paper, and messages are written to them. See Contacts.kt.
 */
@Serializable
@Entity(
    tableName = "client_contacts",
    foreignKeys = [ForeignKey(Client::class, ["id"], ["clientId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("clientId")],
)
data class ClientContact(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val clientId: Long = 0,
    val name: String = "",
    /** Who they are, such as "Groom" or "Planner". Without a [name], what the number or email is, such as "Work". */
    val role: String = "",
    val phone: String = "",
    val email: String = "",
    val position: Int = 0,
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
    indices = [Index("clientId"), Index("date"), Index("seriesId")],
)
data class Booking(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String = "",
    val type: BookingType = BookingType.WEDDING,
    val status: BookingStatus = BookingStatus.CONFIRMED,
    /** Who booked the harpist, and who to talk to about the day. */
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
    /** "Details" on the screen. */
    val runningOrder: String = "",
    val dressCode: String = "",
    /** Stairs, lifts, parking, shade for the harp. */
    val accessNotes: String = "",
    val notes: String = "",
    /** Shared by bookings that were added together as a run. */
    val seriesId: Long? = null,
    /** Whose lesson it is. Not a foreign key, because SQLite can't add one to a table that already has records: StudentDao.delete clears it. */
    val studentId: Long? = null,
    /** Who the invoice goes to when that isn't [clientId], such as the couple whose planner booked. Read it with [payerId]. Not a foreign key either: ClientDao.delete checks it. */
    val invoiceClientId: Long? = null,
    /** There is no car trip to log, such as when someone else drove. Stops the trip log asking. */
    @ColumnInfo(defaultValue = "0") val tripSkipped: Boolean = false,
    /** Played as a gift or a favour, so nothing should ask for an invoice. */
    @ColumnInfo(defaultValue = "0") val noCharge: Boolean = false,
    /** The day it was added, which is how Harpy knows that an enquiry has gone quiet. BookingDao.save fills it in. */
    val addedOn: Long? = null,
    /** What it is, when "Other" is chosen. Read it with OwnWords.kt. */
    @ColumnInfo(defaultValue = "") val otherType: String = "",
    /** What the harpist is paid for playing, not counting travel or [paCents]. Null until someone names a fee. */
    val feeCents: Long? = null,
    /** The client named [feeCents], and the harpist hasn't agreed to it yet. Only means anything while it is an enquiry. */
    @ColumnInfo(defaultValue = "0") val feeProposed: Boolean = false,
    /** The harp it's played on, or null until the harpist says which. Only the pedal and the lever harp are offered. */
    val harp: HarpType? = null,
    /** What it was priced from on the price list. Not a foreign key, for the same reason as [studentId]: InvoiceDao.delete clears it. */
    val packageId: Long? = null,
    /** What the harpist charges for bringing their PA, on top of [feeCents]. 0 when the fee covers it, and null when there is no PA. */
    val paCents: Long? = null,
) {
    /** Who the invoice goes to: whoever booked, unless somebody else was chosen. */
    val payerId: Long? get() = invoiceClientId ?: clientId

    /** Whoever booked, or else whoever gets the invoice, when nobody has said who booked. The quote and the contract go to them, and it goes by their name. */
    val contactId: Long? get() = clientId ?: invoiceClientId

    /** Somebody other than whoever booked gets the invoice. */
    val isPaidByAnother: Boolean get() = payerId != clientId
}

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
    /** The price on any harp. With a price for each harp, this is the first of them, which is what Harpy 1.24 and earlier show. */
    val priceCents: Long = 0,
    /** The price on each harp, where that differs. With only one of them, it isn't offered on the other harp. Read them with priceOn() in Prices.kt. */
    val pedalCents: Long? = null,
    val leverCents: Long? = null,
    /** The harpist's PA, which goes on top of a booking's fee and isn't booked by itself. */
    @ColumnInfo(defaultValue = "0") val isPa: Boolean = false,
)

enum class DocumentKind(val label: String, val numberPrefix: String) {
    QUOTE("Quote", "Q-"), INVOICE("Invoice", "INV-");

    /** "INV-0012". */
    fun number(n: Int): String = numberPrefix + "%04d".format(n)
}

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
    /** Given by InvoiceDao.save, for example INV-0001, or typed for one that was sent before Harpy. */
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
    /** How many calls it is for, which the client sees listed. They have nothing to do with the price. Read these and the times with CallsAndTimes.kt. */
    @ColumnInfo(defaultValue = "0") val rehearsals: Int = 0,
    @ColumnInfo(defaultValue = "0") val shows: Int = 0,
    @ColumnInfo(defaultValue = "0") val otherCalls: Int = 0,
    /** What the [otherCalls] were, such as "recording sessions". */
    @ColumnInfo(defaultValue = "") val otherCallsName: String = "",
    /** When to be there. */
    val callMinute: Int? = null,
    val soundCheckMinute: Int? = null,
    /** When each set starts and ends, such as "1080-1125,1170-1215". */
    @ColumnInfo(defaultValue = "") val setTimes: String = "",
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

/**
 * One of several bookings that an invoice charges for, such as a month of lessons. An invoice for a
 * single booking has [Invoice.bookingId] and needs none of these.
 */
@Serializable
@Entity(
    tableName = "invoice_bookings",
    primaryKeys = ["invoiceId", "bookingId"],
    foreignKeys = [
        ForeignKey(Invoice::class, ["id"], ["invoiceId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("bookingId")],
)
data class InvoiceBooking(val invoiceId: Long, val bookingId: Long)

/** Money received for an invoice. These dates decide which financial year the income falls in (cash basis). */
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
    /**
     * The other invoice, when credit moved from one to the other instead of money coming in. There is a payment
     * on each, one taking the amount off and one putting it on. See Credit.kt. Both invoices have a payment, so
     * neither can be deleted from under this.
     */
    val creditInvoiceId: Long? = null,
)

enum class OtherIncomeKind(val label: String) {
    TIPS("Tips"), ROYALTIES("Royalties"), RECORDINGS("Recordings and downloads"), GRANTS("Grants and prizes"), HIRE("Hiring out a harp"), OTHER("Other income")
}

/** Business income with no invoice behind it. */
@Serializable
@Entity(tableName = "other_income", indices = [Index("date")])
data class OtherIncome(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** The day it was received. */
    val date: Long,
    val kind: OtherIncomeKind = OtherIncomeKind.TIPS,
    val payer: String = "",
    val amountCents: Long = 0,
    /** GST inside [amountCents], owed to the ATO. */
    val gstCents: Long = 0,
    val notes: String = "",
    /** What it is, when "Other" is chosen. Read it with OwnWords.kt. */
    @ColumnInfo(defaultValue = "") val otherKind: String = "",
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
    MUSICIANS("Other musicians and agents"),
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
    @ColumnInfo(defaultValue = "") val supplierAbn: String = "",
    /** What it is, when "Other" is chosen. Read it with OwnWords.kt. */
    @ColumnInfo(defaultValue = "") val otherCategory: String = "",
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
    /** Where it started, as an address or the name of a place. The same goes for [toPlace]. */
    val fromPlace: String = "Home",
    val toPlace: String = "",
    /** Total distance driven for this trip, both ways if it was a return trip. */
    val kmTenths: Long = 0,
    /** The 5,000 km cap applies to each car separately. */
    val car: String = "",
    val bookingId: Long? = null,
    /** Whether they drove back as well, which [kmTenths] already counts. Null when it was logged before Harpy asked. */
    val returnTrip: Boolean? = null,
)

/** Cents-per-kilometre rate that replaces the built-in one for a financial year. */
@Serializable
@Entity(tableName = "km_rates")
data class KmRate(@PrimaryKey val financialYear: Int, val cents: Int)

enum class HomeWork(val label: String) { TEACHING("Teaching"), PRACTICE("Practice"), ADMIN("Paperwork and email"), OTHER("Other work") }

/** Time worked at home on one day. The ATO wants the hours really worked, written down at the time. */
@Serializable
@Entity(
    tableName = "home_hours",
    foreignKeys = [ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("bookingId"), Index("date")],
)
data class HomeHours(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: Long,
    val minutes: Int = 0,
    val work: HomeWork = HomeWork.PRACTICE,
    val notes: String = "",
    /** The lesson it came from, so that it is only offered once. */
    val bookingId: Long? = null,
    /** What it is, when "Other" is chosen. Read it with OwnWords.kt. */
    @ColumnInfo(defaultValue = "") val otherWork: String = "",
)

/** NONE means nobody has said, and Harpy looks for a matching record. */
enum class BankLineAnswer { NONE, NOT_BUSINESS, RECORDED }

/** One line of a bank statement, kept to find what was never written down. It is never counted as income or a cost itself. */
@Serializable
@Entity(tableName = "bank_lines", indices = [Index("date")])
data class BankLine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: Long,
    val description: String = "",
    /** Negative for money going out. */
    val amountCents: Long = 0,
    val answer: BankLineAnswer = BankLineAnswer.NONE,
    /** When its file was loaded, in milliseconds. The same for every line of the file. */
    val loadedAt: Long = 0,
)

/** Something deleted in the last few days, kept so that it can be put back. See Undo.kt. */
@Entity(tableName = "deleted_records")
data class DeletedRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** In milliseconds. */
    val deletedAt: Long,
    val title: String,
    /** The rows that went, as JSON. */
    val rows: String,
    /** Files that go for good along with this, one path inside filesDir to a line. */
    val files: String = "",
)

enum class FollowUpKind { ENQUIRY, QUOTE, THANKS, ANNIVERSARY, DETAILS }

/** When to bring something up again, once it has been dealt with. [recordId] is a booking, or an invoice for QUOTE. */
@Entity(tableName = "follow_ups", primaryKeys = ["kind", "recordId"])
data class FollowUp(
    val kind: FollowUpKind,
    val recordId: Long,
    /** Null means never again. */
    val nextOn: Long? = null,
)

/** Days the harpist isn't working, such as school holidays. Both days are included. */
@Serializable
@Entity(tableName = "time_off", indices = [Index("firstDay")])
data class TimeOff(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val firstDay: Long,
    val lastDay: Long,
    val title: String = "",
)

/**
 * A kind of booking that the harpist added to the list on New booking. A booking of one is an "Other"
 * with the name as its own words, so nothing points here, and removing one leaves its bookings alone.
 */
@Serializable
@Entity(tableName = "own_booking_types")
data class OwnBookingType(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val position: Int = 0,
)

/**
 * What the client was last told about a booking that has since moved or been called off. It goes once
 * the harpist says that they know. See Changes.kt.
 */
@Entity(tableName = "untold_changes", foreignKeys = [ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.CASCADE)])
data class UntoldChange(
    @PrimaryKey val bookingId: Long,
    val date: Long,
    val startMinute: Int,
    val venue: String = "",
)

/** Someone who has lessons. The client is whoever books and pays, often a parent. */
@Serializable
@Entity(
    tableName = "students",
    foreignKeys = [ForeignKey(Client::class, ["id"], ["clientId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("clientId")],
)
data class Student(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val clientId: Long,
    val name: String = "",
    val level: String = "",
    val goals: String = "",
    /** The usual price of a lesson. 0 when it isn't set, and then Harpy goes by the last one. */
    @ColumnInfo(defaultValue = "0") val lessonCents: Long = 0,
)

@Serializable
@Entity(
    tableName = "lesson_notes",
    foreignKeys = [
        ForeignKey(Student::class, ["id"], ["studentId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("studentId"), Index("bookingId")],
)
data class LessonNote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val studentId: Long,
    val bookingId: Long? = null,
    val date: Long,
    val covered: String = "",
    val practice: String = "",
)

/** Sheet music for a song: one PDF or one photo. */
@Serializable
@Entity(
    tableName = "sheets",
    foreignKeys = [ForeignKey(Song::class, ["id"], ["songId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("songId")],
)
data class Sheet(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    /** File name inside filesDir/sheets. */
    val file: String,
    val pages: Int = 1,
    val position: Int = 0,
)

enum class PaperStyle(val label: String) { CLASSIC("Classic"), BAND("Colour band"), CENTRED("Centred"), STRINGS("Harp strings") }

/** How documents look. One row at most, apart from Settings so that saving that form can't overwrite it. */
@Serializable
@Entity(tableName = "branding")
data class Branding(
    @PrimaryKey val id: Int = 1,
    /** File name inside filesDir/brand. */
    val logoFile: String? = null,
    val style: PaperStyle = PaperStyle.CLASSIC,
    /** ARGB. */
    val colour: Int = 0xFF17493F.toInt(),
    val tagline: String = "",
    /** The harpist's own signature, as strokes. */
    val signature: String = "",
)

enum class ContractKind(val label: String) { PERFORMANCE("Performance agreement"), LESSONS("Lesson agreement") }
enum class ContractStatus(val label: String) { DRAFT("Not signed"), SIGNED("Signed"), CANCELLED("Cancelled") }

/** An agreement signed on this phone. Once signed, what it says must not change. */
@Serializable
@Entity(
    tableName = "contracts",
    foreignKeys = [
        ForeignKey(Client::class, ["id"], ["clientId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("clientId"), Index("bookingId")],
)
data class Contract(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val clientId: Long,
    val bookingId: Long? = null,
    val kind: ContractKind = ContractKind.PERFORMANCE,
    val status: ContractStatus = ContractStatus.DRAFT,
    val date: Long,
    val clauses: String = "",
    val signerName: String = "",
    val signature: String = "",
    val signedDate: Long? = null,
    val signedMinute: Int = 0,
    val harpistName: String = "",
    val harpistSignature: String = "",
)

/** The harpist's own standard wording, used for new contracts of that kind. */
@Serializable
@Entity(tableName = "contract_wordings")
data class ContractWording(@PrimaryKey val kind: ContractKind, val clauses: String)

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
    @ColumnInfo(defaultValue = "") val supplierAbn: String = "",
    /** What it is, when "Other" is chosen. Read it with OwnWords.kt. */
    @ColumnInfo(defaultValue = "") val otherKind: String = "",
)

enum class HarpType(val label: String) { PEDAL("Pedal harp"), LEVER("Lever harp"), OTHER("Other harp") }

/** What only a harp has, added to its [Equipment] record. */
@Serializable
@Entity(
    tableName = "harp_profiles",
    foreignKeys = [ForeignKey(Equipment::class, ["id"], ["equipmentId"], onDelete = ForeignKey.CASCADE)],
)
data class HarpProfile(
    @PrimaryKey val equipmentId: Long,
    val type: HarpType = HarpType.PEDAL,
    val topString: Int = 0,
    val bottomString: Int = 46,
    /** Spare strings to order. */
    val toBuy: String = "",
    /** What it is, when "Other" is chosen. Read it with OwnWords.kt. */
    @ColumnInfo(defaultValue = "") val otherType: String = "",
)

enum class CareKind(val label: String) { STRINGS("Strings"), REGULATION("Regulation"), REPAIR("Repair"), OTHER("Other") }

/** Work that comes round again, such as a yearly regulation. */
@Serializable
@Entity(
    tableName = "care_jobs",
    foreignKeys = [ForeignKey(Equipment::class, ["id"], ["equipmentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("equipmentId")],
)
data class CareJob(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val equipmentId: Long,
    val title: String = "",
    val kind: CareKind = CareKind.REGULATION,
    val everyMonths: Int = 12,
    val countFrom: Long,
    val bookedFor: Long? = null,
    val strings: String = "",
)

/** Work done on a harp. */
@Serializable
@Entity(
    tableName = "care_entries",
    foreignKeys = [
        ForeignKey(Equipment::class, ["id"], ["equipmentId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(CareJob::class, ["id"], ["jobId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("equipmentId"), Index("jobId"), Index("date")],
)
data class CareEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val equipmentId: Long,
    val jobId: Long? = null,
    val date: Long,
    val kind: CareKind = CareKind.STRINGS,
    val title: String = "",
    val strings: String = "",
    val doneBy: String = "",
    val notes: String = "",
)

enum class GigKind(val label: String) { FOLK_IN_THE_YARD("Folk in the Yard"), OTHER("Other") }

/**
 * A gig that the harpist puts on, listed under Originals Gigs. Its date, times, venue, set list and
 * packing list belong to its booking, so that it is in the calendar like anything else they play.
 */
@Serializable
@Entity(
    tableName = "gigs",
    foreignKeys = [ForeignKey(Booking::class, ["id"], ["bookingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bookingId")],
)
data class Gig(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookingId: Long,
    val kind: GigKind = GigKind.FOLK_IN_THE_YARD,
    /** What it is, when "Other" is chosen. Read it with OwnWords.kt. */
    val otherKind: String = "",
    /** When people can come in, which the jobs on the day are worked back from. Null is when the music starts. */
    val doorsMinute: Int? = null,
    /** How many tickets there are. 0 when nobody has said. */
    val tickets: Int = 0,
    /** Web addresses of its event or post. */
    val humanitixLink: String = "",
    val facebookLink: String = "",
    val instagramLink: String = "",
    /** Humanitix's own id for the event, once it has been chosen. */
    val humanitixEvent: String = "",
)

enum class GigTaskState { TO_DO, DONE, NOT_NEEDED }

/** The part of a gig that a task is about, so that it can lead there. */
enum class GigPart { NONE, BOOKING, MUSICIANS, SET_LIST, DEMOS, SOUND, PROMOTION }

/** One thing to do for a gig. */
@Serializable
@Entity(
    tableName = "gig_tasks",
    foreignKeys = [ForeignKey(Gig::class, ["id"], ["gigId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("gigId")],
)
data class GigTask(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val gigId: Long = 0,
    val title: String = "",
    /** It should be done this many days before the gig, so it moves when the gig does. The ones with 0 make up the plan for the day. */
    val daysBefore: Int = 0,
    val state: GigTaskState = GigTaskState.TO_DO,
    /** Who is doing it, or who was booked. */
    val who: String = "",
    val notes: String = "",
    /** How long it should take on the day. */
    val minutes: Int = 0,
    /** When it has to start on the day, such as a time of prayer. Null is wherever it fits. */
    val atMinute: Int? = null,
    /** On the day, someone else can do it while the next job is being done. */
    val alongside: Boolean = false,
    val part: GigPart = GigPart.NONE,
    val position: Int = 0,
)

/** Someone who plays at the harpist's own gigs. */
@Serializable
@Entity(tableName = "musicians")
data class Musician(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String = "",
    val instruments: String = "",
    val phone: String = "",
    val email: String = "",
    val notes: String = "",
)

/** Sound gear that a musician brings, or needs the harpist to have there. */
@Serializable
@Entity(
    tableName = "musician_gear",
    foreignKeys = [ForeignKey(Musician::class, ["id"], ["musicianId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("musicianId")],
)
data class MusicianGear(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val musicianId: Long = 0,
    val item: String = "",
    val quantity: Int = 1,
    val brings: Boolean = false,
    val position: Int = 0,
)

/** A musician at a gig. */
@Serializable
@Entity(
    tableName = "gig_musicians",
    primaryKeys = ["gigId", "musicianId"],
    foreignKeys = [
        ForeignKey(Gig::class, ["id"], ["gigId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Musician::class, ["id"], ["musicianId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("musicianId")],
)
data class GigMusician(
    val gigId: Long,
    val musicianId: Long,
    /** False while they have only been asked. */
    val booked: Boolean = false,
    val demosSentOn: Long? = null,
)

/** Sound gear that the harpist needs at a gig. */
@Serializable
@Entity(
    tableName = "gig_gear",
    foreignKeys = [ForeignKey(Gig::class, ["id"], ["gigId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("gigId")],
)
data class GigGear(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val gigId: Long = 0,
    val item: String = "",
    val quantity: Int = 1,
    /** Where it is coming from, such as "Hire" or a person's name. */
    val source: String = "",
    val ready: Boolean = false,
    val position: Int = 0,
)

/** A recording of a song to send to musicians: a file kept in Harpy, a link to one, or both. */
@Serializable
@Entity(
    tableName = "demos",
    foreignKeys = [ForeignKey(Song::class, ["id"], ["songId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("songId")],
)
data class Demo(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long? = null,
    val title: String = "",
    /** File name inside filesDir/demos. */
    val file: String? = null,
    val link: String = "",
    val notes: String = "",
)

enum class CountSource(val label: String) { HUMANITIX("Humanitix"), FACEBOOK("Facebook"), INSTAGRAM("Instagram") }

/** How a gig was going on one day, by one website's numbers. Null is a number that nobody has given. */
@Serializable
@Entity(
    tableName = "gig_counts",
    primaryKeys = ["gigId", "source", "day"],
    foreignKeys = [ForeignKey(Gig::class, ["id"], ["gigId"], onDelete = ForeignKey.CASCADE)],
)
data class GigCount(
    val gigId: Long,
    val source: CountSource,
    val day: Long,
    val sold: Int? = null,
    /** What the tickets sold for. It is only a figure to watch, and never counts as income. */
    val takenCents: Long? = null,
    val checkedIn: Int? = null,
    val going: Int? = null,
    val interested: Int? = null,
    val reach: Int? = null,
    val likes: Int? = null,
    val comments: Int? = null,
    val shares: Int? = null,
)

enum class DepreciationRules(val label: String) {
    SMALL_BUSINESS("Small business rules"), DIMINISHING("Effective life, diminishing value"), PRIME_COST("Effective life, prime cost")
}

/** What only the harpist can tell us about a financial year. */
@Serializable
@Entity(tableName = "tax_years")
data class TaxYearDetails(
    @PrimaryKey val financialYear: Int,
    /** Wages and other taxable income from outside the business. */
    val otherIncomeCents: Long = 0,
    /** PAYG instalments paid so far. */
    val taxPaidCents: Long = 0,
    /** The year is finished. Nothing may change its figures: see YearLock.kt. */
    @ColumnInfo(defaultValue = "0") val locked: Boolean = false,
    /** Working from home rate that replaces the built-in one, in cents an hour. */
    val homeRateCents: Int? = null,
    /** False when home costs are claimed some other way, so the hours are only kept as a record. */
    @ColumnInfo(defaultValue = "1") val claimHomeHours: Boolean = true,
)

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
    /** Written into the phone calendar events Harpy adds, to know them again after a sync or on a new phone. */
    @ColumnInfo(defaultValue = "") val calendarKey: String = "",
    /** How long before leaving to be told. 0 is off. */
    @ColumnInfo(defaultValue = "60") val leaveAlertMinutes: Int = 60,
    @ColumnInfo(defaultValue = "SMALL_BUSINESS") val depreciation: DepreciationRules = DepreciationRules.SMALL_BUSINESS,
    /** Remind about enquiries and quotes that have gone quiet. */
    @ColumnInfo(defaultValue = "1") val followQuiet: Boolean = true,
    /** Suggest a thank-you message after an event. */
    @ColumnInfo(defaultValue = "1") val followThanks: Boolean = true,
    @ColumnInfo(defaultValue = "1") val followAnniversaries: Boolean = true,
    /** Offer a message a week before a wedding, to check the details. */
    @ColumnInfo(defaultValue = "1") val followDetails: Boolean = true,
    /** Where clients can leave a review, for the thank-you message. */
    @ColumnInfo(defaultValue = "") val reviewLink: String = "",
    /** The harpist's own wording for the email that an invoice goes with. Empty is Harpy's wording. */
    @ColumnInfo(defaultValue = "") val invoiceEmail: String = "",
    /** Goes at the end of the emails that Harpy sends itself. */
    @ColumnInfo(defaultValue = "") val emailSignature: String = "",
    /** Where drives start. Kept apart from [address], which is printed on invoices. */
    @ColumnInfo(defaultValue = "") val startAddress: String = "",
    /** The harpist's own key for Google Maps. Never let it into a backup, a log or an error report. */
    @ColumnInfo(defaultValue = "") val mapsKey: String = "",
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
