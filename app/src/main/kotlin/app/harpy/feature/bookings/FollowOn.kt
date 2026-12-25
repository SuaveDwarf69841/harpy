package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.Client
import app.harpy.data.Contract
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.summarise
import app.harpy.feature.contracts.bookingsUnder
import app.harpy.feature.contracts.contractsCovering
import app.harpy.feature.contracts.refilled
import app.harpy.feature.invoices.InvoiceForm
import app.harpy.feature.invoices.invoiceFormFor
import app.harpy.feature.invoices.withBookings

/** The client of a booking whose new client isn't saved yet. */
const val UNSAVED_CLIENT = -1L

/**
 * What was written for a booking and has to change with it, each as it would be saved: balances due
 * around the day, contracts nobody has signed, and invoices for several bookings with [dates] on them.
 * [madeOut] are quotes and invoices, by id, that go to the booking's new client, who is called [client].
 */
data class FollowOn(
    val invoices: List<Invoice> = emptyList(), val contracts: List<Contract> = emptyList(), val dates: List<InvoiceForm> = emptyList(),
    val madeOut: Set<Long> = emptySet(), val client: String = "",
) {
    val size: Int get() = (invoices.map { it.id } + dates.map { it.invoice.id } + madeOut).distinct().size + contracts.size
    val isEmpty: Boolean get() = size == 0
}

/**
 * What should follow [changes], which are bookings before and after. Ones in the past or called off have nothing left to plan.
 * With a [newClient], the bookings after have [UNSAVED_CLIENT].
 */
fun HarpyData.followOn(changes: List<Pair<Booking, Booking>>, today: Long, newClient: Client? = null): FollowOn {
    val ahead = changes.filter { (_, after) -> after.date >= today && after.status != BookingStatus.CANCELLED }
    val balances = ahead.flatMap { (before, after) -> movedBalances(before, after, today) }
    val madeOut = changes.flatMap { (before, after) -> toNewClient(before, changes).map { it to after.clientId!! } }.toMap()
    val changed = copy(
        clients = clients + listOfNotNull(newClient?.copy(id = UNSAVED_CLIENT)),
        bookings = bookings.map { old -> ahead.firstOrNull { it.first.id == old.id }?.second ?: old },
        invoices = invoices.map { old -> (balances.firstOrNull { it.id == old.id } ?: old).let { it.copy(clientId = madeOut[it.id] ?: it.clientId) } },
    )
    val contracts = ahead.flatMap { (before, _) -> contractsCovering(before.id) }.distinct().mapNotNull { contract ->
        val under = bookingsUnder(contract)
        val to = under.map { changed.booking(it.id)?.clientId }.distinct().singleOrNull().takeIf { under.all { it.clientId == contract.clientId } }
        changed.refilled(contract, this, to = to ?: contract.clientId)
    }
    return FollowOn(balances, contracts, movedDates(changes), madeOut.keys, changed.client(madeOut.values.firstOrNull())?.name.orEmpty())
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
            // The harpist may have written the days their own way, and then they are left alone.
            val asWritten = withBookings(old, bookingsOn(invoice.id)).savedLines() == old.savedLines()
            // Only the days may change this way, never what the client pays.
            changed.withBookings(old, changed.bookingsOn(invoice.id)).takeIf { asWritten && it.savedLines() != old.savedLines() && it.totalCents == old.totalCents }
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

/** Says what [change] would do, for asking first. */
fun HarpyData.describe(change: FollowOn): String {
    val balances = change.invoices.map { new ->
        val old = invoice(new.id) ?: new
        "The ${if (new.depositCents > 0) "balance of ${new.number}" else "payment for ${new.number}"} would be due on ${new.dueDate.asLongDate()} instead of ${old.dueDate.asLongDate()}." +
            (if (new.depositDueDate != null && new.depositDueDate != old.depositDueDate) " The deposit would be due on ${new.depositDueDate.asLongDate()}." else "") +
            if (old.status == DocumentStatus.SENT) " You've already sent it, so send it again afterwards." else ""
    }
    val madeOut = change.madeOut.mapNotNull(::invoice).map { invoice ->
        val again = invoice.status == DocumentStatus.SENT && change.invoices.none { it.id == invoice.id } && change.dates.none { it.invoice.id == invoice.id }
        "${invoice.number} would be made out to ${change.client} instead of ${client(invoice.clientId)?.name}." + if (again) " You've already sent it, so send it again afterwards." else ""
    }
    val contracts = when (change.contracts.size) {
        0 -> emptyList()
        1 -> listOf("The contract isn't signed yet, so it can still get the new details.")
        else -> listOf("${change.contracts.size} contracts aren't signed yet, so they can still get the new details.")
    }
    val dates = change.dates.map { form ->
        "${form.invoice.number} lists the days it's for, so it would get the new date." + if (form.invoice.status == DocumentStatus.SENT) " You've already sent it, so send it again afterwards." else ""
    }
    return (madeOut + balances + dates + contracts).joinToString("\n\n")
}

const val STILL_OWED = "The booking was cancelled. Void the invoice if they no longer have to pay it."

fun InvoiceSummary.stillOwed(): String = "${invoice.number} still asks for ${owingCents.asMoney()}"
