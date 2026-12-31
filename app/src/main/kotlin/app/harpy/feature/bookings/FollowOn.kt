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
import app.harpy.feature.invoices.following
import app.harpy.feature.invoices.invoiceFormFor
import app.harpy.feature.invoices.timesInSentence
import app.harpy.feature.invoices.withBookings
import app.harpy.feature.invoices.withTravel
import app.harpy.feature.tax.isLocked

/**
 * What was written for a booking and has to change with it, each as it would be saved: balances due
 * around the day and the times on the day, contracts nobody has signed, invoices for several bookings
 * with [dates] on them, and [travel] fees for another distance. Those are saved last, as they have the
 * other changes in them too.
 * [trips] and [hours] were logged for a booking that has happened, before it was put right.
 * [madeOut] is who a quote or an invoice, by id, goes to from now on.
 */
data class FollowOn(
    val invoices: List<Invoice> = emptyList(), val contracts: List<Contract> = emptyList(), val dates: List<InvoiceForm> = emptyList(),
    val travel: List<InvoiceForm> = emptyList(), val trips: List<Trip> = emptyList(), val hours: List<HomeHours> = emptyList(),
    val madeOut: Map<Long, Client> = emptyMap(),
) {
    val size: Int get() = (invoices.map { it.id } + (dates + travel).map { it.invoice.id } + madeOut.keys).distinct().size + contracts.size + trips.size + hours.size
    val isEmpty: Boolean get() = size == 0
}

/**
 * What should follow [changes], which are bookings before and after. Ones in the past or called off have nothing left to plan.
 * With a [newClient] or a [newPayer], the bookings after have [UNSAVED_CLIENT] or [UNSAVED_PAYER].
 */
fun HarpyData.followOn(changes: List<Pair<Booking, Booking>>, today: Long, newClient: Client? = null, newPayer: Client? = null): FollowOn {
    val ahead = changes.filter { (_, after) -> after.date >= today && after.status != BookingStatus.CANCELLED }
    val balances = movedTimes(changes, ahead.flatMap { (before, after) -> movedBalances(before, after, today) }, today)
    val madeOut = changes.flatMap { (before, _) -> toNewClient(before, changes) }.toMap()
    val dates = movedDates(changes)
    val travel = movedTravel(changes, balances, dates, today)
    val changed = copy(
        clients = clients + listOfNotNull(newClient?.copy(id = UNSAVED_CLIENT), newPayer?.copy(id = UNSAVED_PAYER)),
        bookings = bookings.map { old -> ahead.firstOrNull { it.first.id == old.id }?.second ?: old },
        invoices = invoices.map { old -> (balances.firstOrNull { it.id == old.id } ?: old).let { it.copy(clientId = madeOut[it.id] ?: it.clientId) } },
        // A contract gives the fee, and that includes travel.
        invoiceLines = invoiceLines.filter { line -> travel.none { it.invoice.id == line.invoiceId } } + travel.flatMap { form -> form.savedLines().map { it.copy(invoiceId = form.invoice.id) } },
    )
    val contracts = ahead.flatMap { (before, _) -> contractsCovering(before.id) }.distinct().mapNotNull { contract ->
        val under = bookingsUnder(contract)
        val place = BOOKER_FIRST.firstOrNull { place -> under.all { place(it) == contract.clientId } }
        val to = place?.let { under.map { booking -> changed.booking(booking.id)?.let(it) }.distinct().singleOrNull() }
        changed.refilled(contract, this, to = to ?: contract.clientId)
    }
    return FollowOn(
        balances, contracts, dates, travel, movedTrips(changes, today), movedHours(changes, today), madeOut.mapNotNull { (id, to) -> changed.client(to)?.let { id to it } }.toMap(),
    )
}

/** The places that a client can have on a booking, in the order to look for whoever a quote or a contract is for. For an invoice it's the other way round. */
private val BOOKER_FIRST = listOf(Booking::contactId, Booking::payerId)

/**
 * Open quotes and invoices, by id, that were made out to someone who had a place on a booking, and who has that
 * place now: whoever booked, or whoever the invoice goes to. One that has been paid towards stays with whoever paid.
 */
private fun HarpyData.toNewClient(before: Booking, changes: List<Pair<Booking, Booking>>): List<Pair<Long, Long>> {
    val after = changes.associate { it.first.id to it.second }
    val now = after.getValue(before.id)
    if (now.status == BookingStatus.CANCELLED) return emptyList()
    return invoicesCovering(before.id).filter { (it.status == DocumentStatus.DRAFT || it.status == DocumentStatus.SENT) && paymentsOf(it.id).isEmpty() }.mapNotNull { document ->
        val place = (if (document.kind == DocumentKind.QUOTE) BOOKER_FIRST else BOOKER_FIRST.reversed()).firstOrNull { it(before) == document.clientId } ?: return@mapNotNull null
        val to = place(now)?.takeIf { it != document.clientId } ?: return@mapNotNull null
        (document.id to to).takeIf { bookingsFor(document).all { place(after[it.id] ?: it) == to } }
    }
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
    return after.keys.flatMap(::invoicesCovering).distinct()
        .filter { it.status == DocumentStatus.DRAFT || it.status == DocumentStatus.SENT }
        .filter { it.kind == DocumentKind.QUOTE || summarise(it, today).owingCents > 0 }
        .mapNotNull { invoice ->
            val covered = bookingsFor(invoice)
            val form = dates.firstOrNull { it.invoice.id == invoice.id } ?: invoiceFormFor(balances.firstOrNull { it.id == invoice.id } ?: invoice)
            WAYS_TO_COUNT_KM.firstNotNullOfOrNull { way -> form.withTravel(way(covered), way(covered.map { after[it.id] ?: it })) }
        }
}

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
    val madeOut = change.madeOut.mapNotNull { (id, to) -> invoice(id)?.let { id to "${it.number} would be made out to ${to.name.trim()} instead of ${client(it.clientId)?.name}." } }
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
    val documents = madeOut + balances + times + dates + travel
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
