package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.Client
import app.harpy.data.Contract
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.HomeHours
import app.harpy.data.Invoice
import app.harpy.data.InvoiceLine
import app.harpy.data.Trip
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asDuration
import app.harpy.domain.asKm
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.summarise
import app.harpy.domain.totalCents
import app.harpy.feature.contracts.bookingsUnder
import app.harpy.feature.contracts.contractsCovering
import app.harpy.feature.contracts.refilled
import app.harpy.feature.expenses.following
import app.harpy.feature.homehours.minutes
import app.harpy.feature.invoices.InvoiceForm
import app.harpy.feature.invoices.LineForm
import app.harpy.feature.invoices.LineKind
import app.harpy.feature.invoices.WAYS_TO_COUNT_KM
import app.harpy.feature.invoices.asSentence
import app.harpy.feature.invoices.firstLine
import app.harpy.feature.invoices.following
import app.harpy.feature.invoices.invoiceFormFor
import app.harpy.feature.invoices.timesInSentence
import app.harpy.feature.invoices.withBookings
import app.harpy.feature.invoices.withPrices
import app.harpy.feature.invoices.withTravel
import app.harpy.feature.tax.isLocked

/** The client of a booking whose new client isn't saved yet. */
const val UNSAVED_CLIENT = -1L

/**
 * What was written for a booking and has to change with it, each as it would be saved: balances due
 * around the day and the times on the day, contracts nobody has signed, invoices for several bookings
 * with [dates] on them, [travel] fees for another distance, and [prices] for another harp, package or PA.
 * Those are saved last, in that order, as each has the changes before it in it too.
 * [trips] and [hours] were logged for a booking that has happened, before it was put right.
 * [madeOut] are quotes and invoices, by id, that go to the booking's new client, who is called [client].
 */
data class FollowOn(
    val invoices: List<Invoice> = emptyList(), val contracts: List<Contract> = emptyList(), val dates: List<InvoiceForm> = emptyList(),
    val travel: List<InvoiceForm> = emptyList(), val trips: List<Trip> = emptyList(), val hours: List<HomeHours> = emptyList(),
    val madeOut: Set<Long> = emptySet(), val client: String = "", val prices: List<InvoiceForm> = emptyList(),
) {
    /** The quotes and invoices with other lines on them, in the order to save them. */
    val forms: List<InvoiceForm> get() = dates + travel + prices
    val size: Int get() = (invoices.map { it.id } + forms.map { it.invoice.id } + madeOut).distinct().size + contracts.size + trips.size + hours.size
    val isEmpty: Boolean get() = size == 0
}

/**
 * What should follow [changes], which are bookings before and after. Ones in the past or called off have nothing left to plan.
 * With a [newClient], the bookings after have [UNSAVED_CLIENT].
 */
fun HarpyData.followOn(changes: List<Pair<Booking, Booking>>, today: Long, newClient: Client? = null): FollowOn {
    val ahead = changes.filter { (_, after) -> after.date >= today && after.status != BookingStatus.CANCELLED }
    val balances = movedTimes(changes, ahead.flatMap { (before, after) -> movedBalances(before, after, today) }, today)
    val madeOut = changes.flatMap { (before, after) -> toNewClient(before, changes).map { it to after.clientId!! } }.toMap()
    val dates = movedDates(changes)
    val travel = movedTravel(changes, balances, dates, today)
    val prices = movedPrices(changes, balances, dates + travel, today)
    // A contract gives the whole price, and any deposit.
    val priced = (travel + prices).associateBy { it.invoice.id }
    val changed = copy(
        clients = clients + listOfNotNull(newClient?.copy(id = UNSAVED_CLIENT)),
        bookings = bookings.map { old -> ahead.firstOrNull { it.first.id == old.id }?.second ?: old },
        invoices = invoices.map { old -> (priced[old.id]?.savedInvoice() ?: balances.firstOrNull { it.id == old.id } ?: old).let { it.copy(clientId = madeOut[it.id] ?: it.clientId) } },
        invoiceLines = invoiceLines.filter { it.invoiceId !in priced } + priced.flatMap { (id, form) -> form.savedLines().map { it.copy(invoiceId = id) } },
    )
    val contracts = ahead.flatMap { (before, _) -> contractsCovering(before.id) }.distinct().mapNotNull { contract ->
        val under = bookingsUnder(contract)
        val to = under.map { changed.booking(it.id)?.clientId }.distinct().singleOrNull().takeIf { under.all { it.clientId == contract.clientId } }
        changed.refilled(contract, this, to = to ?: contract.clientId)
    }
    return FollowOn(balances, contracts, dates, travel, movedTrips(changes, today), movedHours(changes, today), madeOut.keys, changed.client(madeOut.values.firstOrNull())?.name.orEmpty(), prices)
}

/** Open quotes and invoices that were made out to the client a booking had. One that has been paid towards stays with whoever paid. */
private fun HarpyData.toNewClient(before: Booking, changes: List<Pair<Booking, Booking>>): List<Long> {
    val after = changes.associate { it.first.id to it.second }
    val to = after.getValue(before.id)
    if (before.clientId == null || to.clientId == null || before.clientId == to.clientId || to.status == BookingStatus.CANCELLED) return emptyList()
    return invoicesCovering(before.id).filter { invoice ->
        invoice.clientId == before.clientId && (invoice.status == DocumentStatus.DRAFT || invoice.status == DocumentStatus.SENT) && paymentsOf(invoice.id).isEmpty() &&
            bookingsFor(invoice).all { (after[it.id] ?: it).clientId == to.clientId }
    }.map { it.id }
}

/** Invoices for several bookings, such as a term of lessons, that print the day of one that moved. */
private fun HarpyData.movedDates(changes: List<Pair<Booking, Booking>>): List<InvoiceForm> {
    val moved = changes.filter { (before, after) -> before.date != after.date && after.status != BookingStatus.CANCELLED }.associate { (before, after) -> before.id to after }
    val changed = copy(bookings = bookings.map { moved[it.id] ?: it })
    return invoices.filter { it.status == DocumentStatus.DRAFT || it.status == DocumentStatus.SENT }
        .filter { invoice -> bookingsOn(invoice.id).any { it.id in moved } }
        .mapNotNull { invoice ->
            val old = invoiceFormFor(invoice)
            // Travel stays as it is, even if this takes another drive.
            fun HarpyData.withItemsNow(): InvoiceForm {
                val now = withBookings(old, bookingsOn(invoice.id)).lines.filter { it.kind != LineKind.TRAVEL }
                fun LineForm.isNow(other: LineForm) = key == other.key || group.isNotEmpty() && group == other.group
                return old.copy(lines = old.lines.mapNotNull { line -> if (line.kind == LineKind.TRAVEL) line else now.firstOrNull(line::isNow) } + now.filter { line -> old.lines.none(line::isNow) })
            }
            // The harpist may have written the days their own way, and then they are left alone.
            val asWritten = withItemsNow().savedLines() == old.savedLines()
            // Only the days may change this way, never what the client pays.
            changed.withItemsNow().takeIf { asWritten && it.savedLines() != old.savedLines() && it.totalCents == old.totalCents }
        }
}

/**
 * Open quotes and invoices that charge for the distance a booking had, such as before a wedding moved to
 * another venue. A travel fee in the harpist's own words is left alone, and so is what has been paid for.
 */
private fun HarpyData.movedTravel(changes: List<Pair<Booking, Booking>>, balances: List<Invoice>, dates: List<InvoiceForm>, today: Long): List<InvoiceForm> {
    val after = changes.filter { (before, after) -> before.returnKmTenths != after.returnKmTenths && after.status != BookingStatus.CANCELLED }.associate { (before, after) -> before.id to after }
    return openFor(after.keys, today).mapNotNull { invoice ->
        val covered = bookingsFor(invoice)
        val form = dates.firstOrNull { it.invoice.id == invoice.id } ?: invoiceFormFor(balances.firstOrNull { it.id == invoice.id } ?: invoice)
        WAYS_TO_COUNT_KM.firstNotNullOfOrNull { way -> form.withTravel(way(covered), way(covered.map { after[it.id] ?: it })) }
    }
}

/** Quotes and invoices for these bookings that can still change what they charge. */
private fun HarpyData.openFor(bookings: Set<Long>, today: Long): List<Invoice> = bookings.flatMap(::invoicesCovering).distinct()
    .filter { it.status == DocumentStatus.DRAFT || it.status == DocumentStatus.SENT }
    .filter { it.kind == DocumentKind.QUOTE || summarise(it, today).owingCents > 0 }

/**
 * Open quotes and invoices that charge for the harp, the package or the PA that a booking had. A fee that was
 * only typed on the booking changes nothing here: they start with it, and go by their own lines from then on.
 */
private fun HarpyData.movedPrices(changes: List<Pair<Booking, Booking>>, balances: List<Invoice>, soFar: List<InvoiceForm>, today: Long): List<InvoiceForm> {
    fun Booking.costs() = listOf(harp, packageId, paCents)
    val after = changes.filter { (before, after) -> before.costs() != after.costs() && after.status != BookingStatus.CANCELLED }.associate { (before, after) -> before.id to after }
    return openFor(after.keys, today).mapNotNull { invoice ->
        val covered = bookingsFor(invoice)
        val form = soFar.lastOrNull { it.invoice.id == invoice.id } ?: invoiceFormFor(balances.firstOrNull { it.id == invoice.id } ?: invoice)
        withPrices(form, covered, covered.map { after[it.id] ?: it })
    }
}

/** "Ceremony, lever harp ($500.00) and PA system ($150.00)" */
private fun List<InvoiceLine>.named(): String = map { line ->
    val price = (if (line.quantity > 1) "${line.quantity} × " else "") + line.unitCents.asMoney()
    line.description.firstLine() + if (line.unitCents == 0L) "" else " ($price)"
}.asSentence()

/**
 * Invoices whose balance keeps its place beside the day of the booking, such as on the day or a week
 * before. Payment counted from the invoice date has nothing to do with the booking, so it stays.
 */
private fun HarpyData.movedBalances(before: Booking, after: Booking, today: Long): List<Invoice> {
    if (before.date == after.date) return emptyList()
    return invoicesFor(before.id).mapNotNull { invoice ->
        val open = invoice.kind == DocumentKind.INVOICE && (invoice.status == DocumentStatus.DRAFT || invoice.status == DocumentStatus.SENT)
        if (!open || summarise(invoice, today).owingCents <= 0) return@mapNotNull null
        if (invoice.depositCents == 0L && invoice.dueDate != before.date) return@mapNotNull null
        val due = maxOf(invoice.dueDate + after.date - before.date, today)
        val deposit = invoice.depositDueDate
        when {
            due == invoice.dueDate || due < invoice.issueDate -> null
            deposit == null || deposit < due -> invoice.copy(dueDate = due)
            // Too soon for the usual wait, so the deposit is due at once, as it is on a new invoice.
            invoice.issueDate < due -> invoice.copy(dueDate = due, depositDueDate = invoice.issueDate)
            else -> null
        }
    }
}

/** [balances], and open quotes and invoices with the call time, sound check or sets of a booking whose time changed. */
private fun HarpyData.movedTimes(changes: List<Pair<Booking, Booking>>, balances: List<Invoice>, today: Long): List<Invoice> {
    val moved = changes.filter { (_, after) -> after.status != BookingStatus.CANCELLED }.flatMap { (before, after) ->
        invoicesFor(before.id).filter { it.status == DocumentStatus.DRAFT || it.status == DocumentStatus.SENT }
            .filter { it.kind == DocumentKind.QUOTE || summarise(it, today).owingCents > 0 }
            .map { invoice -> balances.firstOrNull { it.id == invoice.id } ?: invoice }
            .mapNotNull { invoice -> invoice.following(before, after).takeIf { it != invoice } }
    }
    return balances.filter { balance -> moved.none { it.id == balance.id } } + moved
}

/** Bookings that have happened, so a drive or some hours may have been logged for them. A locked year keeps what it was lodged with. */
private fun HarpyData.putRight(changes: List<Pair<Booking, Booking>>, today: Long) =
    changes.filter { (before, after) -> after.status != BookingStatus.CANCELLED && after.date <= today && !isLocked(before.date) && !isLocked(after.date) }

/** Drives with the day, place or distance their booking had. Whatever the harpist changed on them stays. */
private fun HarpyData.movedTrips(changes: List<Pair<Booking, Booking>>, today: Long): List<Trip> = putRight(changes, today).flatMap { (before, after) ->
    trips.filter { it.bookingId == before.id && !isLocked(it.date) }.mapNotNull { trip -> trip.following(before, after).takeIf { it != trip } }
}

private fun HarpyData.movedHours(changes: List<Pair<Booking, Booking>>, today: Long): List<HomeHours> = putRight(changes, today).flatMap { (before, after) ->
    homeHours.filter { it.bookingId == before.id && it.minutes > 0 && !isLocked(it.date) }.mapNotNull { hours ->
        hours.copy(date = if (hours.date == before.date) after.date else hours.date, minutes = if (hours.minutes == before.minutes) after.minutes else hours.minutes).takeIf { it != hours }
    }
}

/** Says what [change] would do, for asking first. */
fun HarpyData.describe(change: FollowOn): String {
    val madeOut = change.madeOut.mapNotNull(::invoice).map { it.id to "${it.number} would be made out to ${change.client} instead of ${client(it.clientId)?.name}." }
    val balances = change.invoices.filter { it.dueDate != invoice(it.id)?.dueDate }.map { new ->
        val old = invoice(new.id) ?: new
        new.id to "The ${if (new.depositCents > 0) "balance of ${new.number}" else "payment for ${new.number}"} would be due on ${new.dueDate.asLongDate()} instead of ${old.dueDate.asLongDate()}." +
            if (new.depositDueDate != null && new.depositDueDate != old.depositDueDate) " The deposit would be due on ${new.depositDueDate.asLongDate()}." else ""
    }
    val times = change.invoices.filter { it.timesInSentence() != invoice(it.id)?.timesInSentence() }.map { it.id to "The times on ${it.number} would move with it: ${it.timesInSentence()}." }
    val dates = change.dates.map { it.invoice.id to "${it.invoice.number} lists the days it's for, so it would get the new date." }
    val travel = change.travel.map { form ->
        val fee = form.lines.filter { it.kind == LineKind.TRAVEL }.sumOf { it.totalCents }
        val was = fee + linesOf(form.invoice.id).totalCents() - form.totalCents
        form.invoice.id to (if (fee == 0L) "The ${was.asMoney()} for travel would come off ${form.invoice.number}" else "Travel on ${form.invoice.number} would be ${fee.asMoney()} instead of ${was.asMoney()}") +
            ", which makes it ${form.totalCents.asMoney()} altogether."
    }
    val prices = change.prices.map { form ->
        val (id, number) = form.invoice.id to form.invoice.number
        val before = (change.dates + change.travel).lastOrNull { it.invoice.id == id } ?: invoiceFormFor(invoice(id)!!)
        val (gone, new) = before.savedLines() - form.savedLines().toSet() to form.savedLines() - before.savedLines().toSet()
        val lines = when {
            gone.isEmpty() -> "$number would have ${new.named()} as well"
            new.isEmpty() -> "$number would no longer have ${gone.named()}"
            else -> "$number would have ${new.named()} instead of ${gone.named()}"
        }
        val deposit = form.savedInvoice().depositCents
        id to "$lines, which makes it ${form.totalCents.asMoney()} altogether." + if (deposit != before.savedInvoice().depositCents) " The deposit would be ${deposit.asMoney()}." else ""
    }
    val documents = madeOut + balances + times + dates + travel + prices
    // Once for each, however much of it changes.
    val again = documents.withIndex().associate { (at, it) -> it.first to at }.filterKeys { invoice(it)?.status == DocumentStatus.SENT }.values
    val contracts = when (change.contracts.size) {
        0 -> emptyList()
        1 -> listOf("The contract isn't signed yet, so it can still get the new details.")
        else -> listOf("${change.contracts.size} contracts aren't signed yet, so they can still get the new details.")
    }
    val trips = change.trips.singleOrNull()?.let { new ->
        val old = trips.first { it.id == new.id }
        "The drive in your trip log would change to " + listOfNotNull(
            new.date.asLongDate().takeIf { new.date != old.date }, new.toPlace.takeIf { it != old.toPlace }, new.kmTenths.asKm().takeIf { new.kmTenths != old.kmTenths },
        ).joinToString(", ") + "."
    } ?: "${change.trips.size} drives in your trip log would change to match.".takeIf { change.trips.isNotEmpty() }
    val hours = change.hours.singleOrNull()?.let { new ->
        val old = homeHours.first { it.id == new.id }
        "The time in your hours at home would change to " + listOfNotNull(new.date.asLongDate().takeIf { new.date != old.date }, new.minutes.asDuration().takeIf { new.minutes != old.minutes }).joinToString(", ") + "."
    } ?: "${change.hours.size} lessons in your hours at home would change to match.".takeIf { change.hours.isNotEmpty() }
    return (documents.mapIndexed { at, (_, text) -> if (at in again) "$text You've already sent it, so send it again afterwards." else text } + contracts + listOfNotNull(trips, hours)).joinToString("\n\n")
}

const val STILL_OWED = "The booking was cancelled. Void the invoice if they no longer have to pay it."

fun InvoiceSummary.stillOwed(): String = "${invoice.number} still asks for ${owingCents.asMoney()}"
