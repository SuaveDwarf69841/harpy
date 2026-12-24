package app.harpy.feature.expenses

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.Expense
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.Trip
import app.harpy.domain.FinancialYear
import app.harpy.domain.businessCents
import app.harpy.domain.gstIn
import app.harpy.domain.toDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

/** "December 2026" */
fun Long.monthLabel(): String = toDate().format(MONTH)

/** Financial years with something recorded, and this one, newest first. */
fun yearsWith(days: List<Long>, today: Long): List<FinancialYear> =
    (days + today).map { FinancialYear.of(it) }.distinct().sortedByDescending { it.endYear }

/** How much of the price has GST in it. Food, some insurance and small suppliers often have none. */
enum class GstOnReceipt(val label: String) { ALL("In the whole price"), SOME("On some items"), NONE("No GST") }

/** Works back from what is stored, so an expense opens the way it was entered. */
fun Expense.gstOnReceipt(): GstOnReceipt = when (gstCents) {
    0L -> GstOnReceipt.NONE
    gstIn(businessCents) -> GstOnReceipt.ALL
    else -> GstOnReceipt.SOME
}

/** The GST printed on the receipt, before the business share is taken. */
fun Expense.receiptGstCents(): Long = if (businessPercent == 0) 0 else Math.floorDiv(gstCents * 200 + businessPercent, 2L * businessPercent)

/** Stores the GST that can be claimed back: the business share of what was on the receipt. */
fun Expense.withGst(gst: GstOnReceipt, receiptGstCents: Long): Expense = copy(
    gstCents = when (gst) {
        GstOnReceipt.ALL -> gstIn(businessCents)
        GstOnReceipt.SOME -> Math.floorDiv(receiptGstCents * businessPercent * 2 + 100, 200L)
        GstOnReceipt.NONE -> 0
    },
)

/** What the ATO says about the categories people most often get wrong. Blank for the rest. */
val ExpenseCategory.hint: String
    get() = when (this) {
        ExpenseCategory.CLOTHING -> "Costumes can be claimed. Everyday clothes usually can't, even plain concert black."
        ExpenseCategory.INSURANCE -> "For your harp and your business. Car insurance is already part of a cents per km claim."
        ExpenseCategory.PARKING -> "Parking and tolls on business trips can be claimed as well as the kilometres."
        ExpenseCategory.PHONE -> "Keep something that shows how you worked out the business share, such as an itemised bill."
        ExpenseCategory.EQUIPMENT -> "Costly gear may have to be claimed over several years, so it is totalled separately for your accountant."
        ExpenseCategory.OTHER -> "Leave out fuel, servicing and rego if you claim by the kilometre. The trip log covers them."
        else -> ""
    }

/** The latest expense from up to three suppliers that match what is being typed. */
fun HarpyData.pastSuppliers(typed: String): List<Expense> = expenses
    .filter { it.supplier.isNotBlank() && it.supplier.contains(typed.trim(), ignoreCase = true) }
    .distinctBy { it.supplier.trim().lowercase() }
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

/** Bookings that have happened, were probably driven to, and have no trip yet. Newest first. */
fun HarpyData.bookingsWithoutTrip(today: Long): List<Booking> {
    val logged = trips.mapNotNull { it.bookingId }.toSet()
    return bookings.filter {
        it.date <= today && it.id !in logged && (it.status == BookingStatus.CONFIRMED || it.status == BookingStatus.COMPLETED) &&
            (it.returnKmTenths > 0 || it.venue.isNotBlank() || it.address.isNotBlank())
    }.sortedByDescending { it.date }
}

fun HarpyData.tripFrom(booking: Booking) = Trip(
    date = booking.date,
    purpose = titleOf(booking),
    toPlace = listOf(booking.venue, booking.address).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "),
    kmTenths = booking.returnKmTenths,
    car = knownCars().firstOrNull().orEmpty(),
    bookingId = booking.id,
)
