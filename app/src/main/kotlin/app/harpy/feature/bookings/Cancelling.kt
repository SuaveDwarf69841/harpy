package app.harpy.feature.bookings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.room.withTransaction
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Contract
import app.harpy.data.ContractStatus
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asMoney
import app.harpy.domain.isActive
import app.harpy.domain.summarise
import app.harpy.feature.contracts.bookingsUnder
import app.harpy.feature.contracts.contractsCovering
import app.harpy.feature.contracts.refilled
import app.harpy.feature.invoices.InvoiceForm
import app.harpy.feature.invoices.PaymentDialog
import app.harpy.feature.invoices.onlyFor
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SectionTitle

/*
 * What is left to settle once a booking is called off. Each is the harpist's own choice, because
 * only they know what was agreed: nothing here is voided, refunded or closed by itself.
 */

enum class LooseEnd { OWED, SHARED, DRAFT, QUOTE, CONTRACT, PAID }

/** [document] is the invoice or quote, for all but a contract. */
data class ToSettle(val what: LooseEnd, val document: InvoiceSummary? = null, val contractId: Long = 0)

/** In the order to deal with them. What was paid comes last, since keeping it means doing nothing. */
fun HarpyData.toSettle(booking: Booking, today: Long): List<ToSettle> {
    if (booking.status != BookingStatus.CANCELLED) return emptyList()
    val documents = invoicesCovering(booking.id).map { summarise(it, today) }
    val steps = documents.mapNotNull { document ->
        val invoice = document.invoice
        val open = invoice.status == DocumentStatus.DRAFT || invoice.status == DocumentStatus.SENT
        val what = when {
            coversOthers(invoice.id) -> LooseEnd.SHARED.takeIf { open }
            invoice.kind == DocumentKind.QUOTE -> LooseEnd.QUOTE.takeIf { invoice.status == DocumentStatus.SENT }
            invoice.status == DocumentStatus.DRAFT -> LooseEnd.DRAFT
            else -> LooseEnd.OWED.takeIf { document.nextDue != null }
        }
        what?.let { ToSettle(it, document) }
    }
    // One for several evenings still stands while any of them is going ahead.
    val signed = contractsFor(booking.id).filter { it.status == ContractStatus.SIGNED && bookingsUnder(it).none { other -> other.isActive } }.map { ToSettle(LooseEnd.CONTRACT, contractId = it.id) }
    val paid = documents.filter { it.paidCents > 0 && !coversOthers(it.invoice.id) }.map { ToSettle(LooseEnd.PAID, it) }
    return (steps + signed + paid).sortedBy { it.what }
}

/** Whether an invoice or quote for several bookings still has one that is going ahead. If it doesn't, the whole invoice is what to settle. */
private fun HarpyData.coversOthers(invoiceId: Long) = bookingsOn(invoiceId).any { it.status != BookingStatus.CANCELLED }

/** [form] is the invoice or quote without them, and [contracts] are the ones that change with it. */
data class TakenOff(val form: InvoiceForm, val contracts: List<Contract>)

/**
 * Keeps an invoice or quote for only the bookings that are going ahead. A contract for all of them goes
 * on for the rest: unsigned it gets the new dates and fee, and signed it keeps its words.
 */
fun HarpyData.takeCancelledOff(document: Invoice): TakenOff {
    val (off, on) = bookingsOn(document.id).partition { !it.isActive }
    val gone = off.map { it.id }
    val form = onlyFor(document, on)
    // The contracts were written while they were all going ahead.
    val before = copy(bookings = bookings.map { if (it.id in gone) it.copy(status = BookingStatus.CONFIRMED) else it })
    val after = copy(
        invoices = invoices.map { if (it.id == document.id) form.savedInvoice() else it },
        invoiceLines = invoiceLines.filter { it.invoiceId != document.id } + form.savedLines().mapIndexed { i, line -> line.copy(invoiceId = document.id, position = i) },
        invoiceBookings = invoiceBookings.filterNot { it.invoiceId == document.id && it.bookingId in gone },
    )
    val contracts = (off + on).flatMap { before.contractsCovering(it.id) }.distinct().filter { it.status != ContractStatus.CANCELLED }.mapNotNull { contract ->
        val under = before.bookingsUnder(contract).map { it.id }
        val left = on.firstOrNull { it.id in under } ?: return@mapNotNull null
        val kept = if (contract.bookingId in gone) contract.copy(bookingId = left.id) else contract
        (after.refilled(kept, before, was = contract.bookingId) ?: kept).takeIf { it != contract }
    }
    return TakenOff(form, contracts)
}

/** Everything left over from a cancelled booking, each with a button to settle it. */
@Composable
internal fun HarpyScope.Settling(booking: Booking) {
    val steps = data.toSettle(booking, today)
    if (steps.isEmpty()) return
    var refunding by rememberSaveable { mutableStateOf<Long?>(null) }
    SectionTitle("Now it's cancelled")
    // A second booking would look as if nobody had been charged for it.
    steps.firstNotNullOfOrNull { step -> step.document?.invoice?.takeIf { it.kind == DocumentKind.INVOICE && it.status != DocumentStatus.VOID } }?.let { invoice ->
        Step(
            if (booking.type == BookingType.LESSON) "Making it up another day?" else "Only moving to another day?",
            "Give this one its new day instead of adding another booking, and ${invoice.number} goes on charging for it.", "Choose a day", { go(Routes.newDayFor(booking.id)) },
        ) { go(Routes.newDayFor(booking.id)) }
    }
    steps.forEach { step ->
        val document = step.document
        val invoice = document?.invoice
        when (step.what) {
            LooseEnd.OWED -> Step(document!!.stillOwed(), "Void it if they no longer have to pay. Leave it if you're charging them for cancelling.", "Void it", { go(Routes.invoice(invoice!!.id)) }) {
                write<Unit> { invoices().update(invoice!!.copy(status = DocumentStatus.VOID)) }
            }
            LooseEnd.SHARED -> {
                // A holiday often takes several off the same invoice.
                val (off, on) = data.bookingsOn(invoice!!.id).partition { !it.isActive }
                val (form, contracts) = remember(data, invoice) { data.takeCancelledOff(invoice) }
                Step(
                    "${invoice.number} ${if (invoice.kind == DocumentKind.QUOTE) "is" else "charges"} for this one too",
                    "It covers ${off.size + on.size} bookings" + (if (off.size > 1) ", and ${off.size} are cancelled. You can take those off and leave the rest." else ". You can take this one off and leave the rest.") +
                        (if (invoice.status == DocumentStatus.SENT) " You've already sent it, so your client then needs the new one." else "") +
                        if (contracts.any { it.status == ContractStatus.DRAFT }) " The contract isn't signed yet, so it changes to match." else "",
                    if (off.size > 1) "Take the ${off.size} off" else "Take it off", { go(Routes.invoice(invoice.id)) },
                ) {
                    // With lines the harpist wrote by hand, only they can say what comes off.
                    val byHand = form.totalCents == document.totalCents
                    write(then = { _: Long ->
                        if (invoice.status == DocumentStatus.SENT) go(Routes.invoice(invoice.id))
                        if (byHand) go(Routes.editInvoice(invoice.id))
                    }) {
                        withTransaction {
                            contracts.forEach { contracts().save(it) }
                            invoices().save(form.savedInvoice(), form.savedLines(), form.covers)
                        }
                    }
                }
            }
            LooseEnd.DRAFT -> Step("${invoice!!.number} was never sent", "Delete it, unless you're charging them for cancelling.", "Delete it", { go(Routes.invoice(invoice.id)) }) {
                delete("Invoice ${invoice.number}, ${data.client(invoice.clientId)?.name.orEmpty()}") { invoices().delete(invoice) }
            }
            LooseEnd.QUOTE -> Step("${invoice!!.number} is still open", "Close it, so that Harpy stops waiting for an answer.", "Close it", { go(Routes.invoice(invoice.id)) }) {
                write<Unit> { invoices().update(invoice.copy(status = DocumentStatus.DECLINED)) }
            }
            LooseEnd.CONTRACT -> Step("The contract is still signed", "It stays in your records if you mark it as cancelled.", "Mark as cancelled", { go(Routes.contract(step.contractId)) }) {
                data.contract(step.contractId)?.let { write<Long> { contracts().save(it.copy(status = ContractStatus.CANCELLED)) } }
            }
            LooseEnd.PAID -> Step(
                "They've paid you ${document!!.paidCents.asMoney()}",
                "If you're keeping it, there's nothing to do: it counts as income. If you give any back, record it here. " +
                    if (invoice!!.status == DocumentStatus.VOID) "Harpy also offers it on their other invoices." else "You can also void ${invoice.number} and put the money towards another invoice.",
                "Record a refund", { go(Routes.invoice(invoice.id)) },
                other = if (invoice.status == DocumentStatus.VOID) null else "Void it and keep the credit" to { write<Unit> { invoices().update(invoice.copy(status = DocumentStatus.VOID)) } },
            ) { refunding = invoice.id }
        }
    }
    steps.firstOrNull { it.what == LooseEnd.PAID && it.document?.invoice?.id == refunding }?.document?.let { PaymentDialog(it, null, refund = true) { refunding = null } }
}

@Composable
private fun Step(title: String, detail: String, action: String, onOpen: () -> Unit, other: Pair<String, () -> Unit>? = null, onAction: () -> Unit) = Panel(onClick = onOpen) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    Text(detail, style = MaterialTheme.typography.bodyMedium)
    FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End) {
        if (other != null) TextButton(other.second) { Text(other.first) }
        TextButton(onAction) { Text(action) }
    }
}
