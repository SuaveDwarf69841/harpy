package app.harpy.feature.expenses

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.Trip
import app.harpy.data.ownWords
import app.harpy.domain.FinancialYear
import app.harpy.domain.gstIn
import app.harpy.domain.percentOf
import app.harpy.domain.toDate
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable

private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

/** "December 2026" */
fun Long.monthLabel(): String = toDate().format(MONTH)

/** Financial years with something recorded, and this one, newest first. */
fun yearsWith(days: List<Long>, today: Long): List<FinancialYear> =
    (days + today).map { FinancialYear.of(it) }.distinct().sortedByDescending { it.endYear }

/** How much of the price has GST in it. Food, some insurance and small suppliers often have none. */
enum class GstOnReceipt(val label: String) { ALL("In the whole price"), SOME("On some items"), NONE("No GST") }

/**
 * What the GST part of a form holds. Only the GST that can be claimed back is stored, which is the
 * business share of what was on the receipt, so this converts between the two.
 */
@Serializable
data class GstDraft(val on: GstOnReceipt, val receiptCents: Long = 0) {
    fun claimable(amountCents: Long, percent: Int): Long = when (on) {
        GstOnReceipt.ALL -> gstIn(percentOf(amountCents, percent))
        GstOnReceipt.SOME -> percentOf(receiptCents, percent)
        GstOnReceipt.NONE -> 0
    }

    fun tooMuch(amountCents: Long): Boolean = on == GstOnReceipt.SOME && receiptCents > gstIn(amountCents)

    companion object {
        /** From the amount of GST printed on a receipt. A cent or two of difference is only rounding. */
        fun printed(amountCents: Long, gstCents: Long): GstDraft = when {
            gstCents == 0L -> GstDraft(GstOnReceipt.NONE)
            gstCents >= gstIn(amountCents) - 2 -> GstDraft(GstOnReceipt.ALL)
            else -> GstDraft(GstOnReceipt.SOME, gstCents)
        }

        /** Works back from what is stored, so a purchase opens the way it was entered. */
        fun from(amountCents: Long, percent: Int, gstCents: Long): GstDraft {
            val receipt = if (percent == 0) 0 else Math.floorDiv(gstCents * 200 + percent, 2L * percent)
            return when (gstCents) {
                0L -> GstDraft(GstOnReceipt.NONE)
                gstIn(percentOf(amountCents, percent)) -> GstDraft(GstOnReceipt.ALL, receipt)
                else -> GstDraft(GstOnReceipt.SOME, receipt)
            }
        }
    }
}

/** What the ATO says about the categories people most often get wrong. Blank for the rest. */
val ExpenseCategory.hint: String
    get() = when (this) {
        ExpenseCategory.CLOTHING -> "Costumes can be claimed. Everyday clothes usually can't, even plain concert black."
        ExpenseCategory.INSURANCE -> "For your harp and your business. Car insurance is already part of a cents per km claim."
        ExpenseCategory.PARKING -> "Parking and tolls on business trips can be claimed as well as the kilometres."
        ExpenseCategory.PHONE -> "Keep something that shows how you worked out the business share, such as an itemised bill."
        ExpenseCategory.MUSICIANS -> "If you hire a musician yourself, you may have to pay super for them as well, even when they have an ABN. It must reach their fund within 7 business days of paying them. Over $75, make sure their invoice shows their ABN."
        ExpenseCategory.EQUIPMENT -> "This is saved in your equipment register, because costly gear may have to be claimed over several years."
        ExpenseCategory.OTHER -> "Leave out fuel, servicing and rego if you claim by the kilometre. The trip log covers them."
        else -> ""
    }

/** The latest expense from each supplier used before, newest first. */
fun HarpyData.suppliers(): List<Expense> = expenses.filter { it.supplier.isNotBlank() }.distinctBy { it.supplier.trim().lowercase() }

/** The business share of the last purchase from [supplier], or all of it. */
fun HarpyData.usualShare(supplier: String?): Int =
    if (supplier.isNullOrBlank()) 100 else suppliers().firstOrNull { it.supplier.trim().equals(supplier.trim(), ignoreCase = true) }?.businessPercent ?: 100

/** What was typed for "Other" the last time something came from [supplier], or an empty text. */
fun HarpyData.otherCategoryOf(supplier: String?): String =
    if (supplier.isNullOrBlank()) "" else suppliers().firstOrNull { it.supplier.trim().equals(supplier.trim(), ignoreCase = true) }?.let { ownWords(it.category == ExpenseCategory.OTHER, it.otherCategory) }.orEmpty()

/** The latest expense from up to three suppliers that match what is being typed. */
fun HarpyData.pastSuppliers(typed: String): List<Expense> = suppliers()
    .filter { it.supplier.contains(typed.trim(), ignoreCase = true) }
    .filterNot { it.supplier.trim().equals(typed.trim(), ignoreCase = true) }
    .take(3)

/** Up to three different trips that were not for a booking, such as a regular rehearsal, newest first. */
fun HarpyData.pastTrips(typed: String): List<Trip> = trips
    .filter { it.bookingId == null && it.purpose.contains(typed.trim(), ignoreCase = true) }
    .distinctBy { it.purpose.trim().lowercase() to it.toPlace.trim().lowercase() }
    .take(3)

/** Every car named so far, the usual one first. */
fun HarpyData.knownCars(): List<String> =
    (listOf(settings.defaultCar) + trips.map { it.car }).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

/** Bookings that have happened, were probably driven to, and have no trip yet. Newest first. [skipped] brings back the ones marked as not driven. */
fun HarpyData.bookingsWithoutTrip(today: Long, skipped: Boolean = false): List<Booking> {
    val logged = trips.mapNotNull { it.bookingId }.toSet()
    return bookings.filter {
        it.date <= today && it.id !in logged && (skipped || !it.tripSkipped) && (it.status == BookingStatus.CONFIRMED || it.status == BookingStatus.COMPLETED) &&
            (it.returnKmTenths > 0 || it.venue.isNotBlank() || it.address.isNotBlank())
    }.sortedByDescending { it.date }
}

/** The latest trip to the same place, for a booking that doesn't say how far away it is. */
fun HarpyData.earlierTripTo(booking: Booking): Trip? {
    if (booking.place.isBlank()) return null
    return trips.firstOrNull { trip -> trip.kmTenths > 0 && listOf(booking.place, booking.venue, booking.address).any { it.isNotBlank() && it.isSame(trip.toPlace) } }
}

private fun String.isSame(other: String) = trim().equals(other.trim(), ignoreCase = true)

private val Booking.place: String get() = listOf(venue, address).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")

fun HarpyData.tripFrom(booking: Booking) = Trip(
    date = booking.date,
    purpose = titleOf(booking),
    toPlace = booking.place,
    kmTenths = if (booking.returnKmTenths > 0) booking.returnKmTenths else earlierTripTo(booking)?.kmTenths ?: 0,
    car = knownCars().firstOrNull().orEmpty(),
    bookingId = booking.id,
)

/** How often something is paid for, and how many days either side still count. */
enum class HowOften(val label: String, val days: Long, private val slack: Long, val next: (LocalDate) -> LocalDate) {
    MONTHLY("Usually monthly", 30, 5, { it.plusMonths(1) }),
    QUARTERLY("Usually every 3 months", 91, 12, { it.plusMonths(3) }),
    YEARLY("Usually yearly", 365, 25, { it.plusYears(1) });

    fun fits(gap: Long): Boolean = gap in days - slack..days + slack
}

/** @property last the most recent one, which the next can be copied from. */
data class RegularBill(val last: Expense, val howOften: HowOften, val due: Long)

/** After this long without paying, it has probably been cancelled. */
private const val FORGET_AFTER_DAYS = 60

/**
 * Bills that come around regularly and should have arrived by now, longest overdue first. Two in a
 * row is enough for a yearly bill. Anything more often needs three, so that a few trips to the same
 * shop aren't taken for a bill.
 */
fun HarpyData.billsDue(today: Long): List<RegularBill> = expenses
    .filter { it.supplier.isNotBlank() && it.date <= today }
    .groupBy { it.supplier.trim().lowercase() to it.category }.values
    .mapNotNull { bills ->
        val latest = bills.sortedByDescending { it.date }
        val gaps = latest.zipWithNext { newer, older -> newer.date - older.date }.take(2)
        val howOften = HowOften.entries.firstOrNull { often ->
            gaps.isNotEmpty() && gaps.all(often::fits) && (gaps.size == 2 || often == HowOften.YEARLY)
        } ?: return@mapNotNull null
        RegularBill(latest.first(), howOften, howOften.next(latest.first().date.toDate()).toEpochDay())
    }
    .filter { today in it.due..it.due + FORGET_AFTER_DAYS }
    .sortedBy { it.due }
