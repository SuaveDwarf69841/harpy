package app.harpy.feature.invoices

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.OTHER_METHOD
import app.harpy.data.Payment
import app.harpy.domain.AmountDue
import app.harpy.domain.amountDue
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.gstIn
import app.harpy.domain.summarise
import app.harpy.domain.totalCents
import app.harpy.feature.clients.emailFor
import app.harpy.feature.email.canEmail
import app.harpy.feature.email.paperEmailer
import app.harpy.feature.paper.Paper
import app.harpy.feature.paper.PaperFact
import app.harpy.feature.paper.PaperScreen
import app.harpy.feature.paper.PaperSection
import app.harpy.feature.paper.paperBrand
import app.harpy.feature.paper.sendPaper
import app.harpy.ui.HarpyScope
import app.harpy.ui.Routes
import kotlin.math.abs
import kotlinx.coroutines.launch

/*
 * A receipt is for one payment, or one refund. An invoice sent once it's paid shows all of them, but
 * a client who has paid a deposit wants something for that deposit.
 */

/** Payments where money really came in or went out. Credit moved from another invoice has nothing to give a receipt for. */
fun HarpyData.receiptsFor(invoiceId: Long): List<Payment> = paymentsOf(invoiceId).filter { it.creditInvoiceId == null }

/** What had been paid once [payment] was in, so that a receipt still says the same after later payments. */
private fun HarpyData.paidBy(payment: Payment): List<Payment> = paymentsOf(payment.invoiceId).let { all -> all.take(all.indexOfFirst { it.id == payment.id } + 1) }

/** What was still to pay after a payment: the next of it, and [balance] after that when the next is only the rest of a deposit. */
private class Left(val next: AmountDue, val balance: Long)

/** What was left to pay after [payment]. Nothing for a refund, or on a void invoice, which asks for nothing more. */
private fun HarpyData.leftAfter(payment: Payment): Left? {
    val invoice = invoice(payment.invoiceId)
    if (invoice == null || payment.amountCents < 0 || invoice.status == DocumentStatus.VOID) return null
    val total = linesOf(invoice.id).totalCents()
    val paid = paidBy(payment).sumOf { it.amountCents }
    return invoice.amountDue(total, paid, payment.date)?.let { Left(it, total - paid - it.cents) }
}

fun HarpyData.receiptPaper(payment: Payment): Paper? {
    val invoice = invoice(payment.invoiceId) ?: return null
    val refund = payment.amountCents < 0
    val void = invoice.status == DocumentStatus.VOID
    val left = leftAfter(payment)
    // The invoice has the words, the client and the items. A receipt only says something else about the money.
    val base = paperFor(invoice)
    val total = linesOf(invoice.id).totalCents()
    fun label(it: Payment) = creditLabel(it) ?: "${if (it.amountCents < 0) "Refunded" else "Paid"} ${it.date.asLongDate()}"
    return base.copy(
        title = if (refund) "Refund receipt" else "Receipt",
        number = "",
        receiptFor = invoice.number,
        // Those were for planning the day, and a receipt is about the money.
        work = emptyList(),
        facts = listOfNotNull(
            PaperFact("Date", payment.date.asLongDate()),
            payment.method.trim().takeIf { it.isNotEmpty() && it != OTHER_METHOD }?.let { PaperFact(if (refund) "Refunded by" else "Paid by", it) },
            PaperFact("Invoice", invoice.number + if (void) " (void)" else ""),
        ),
        totals = buildList {
            add(PaperFact("Total", total.asMoney()))
            if (invoice.includesGst) add(PaperFact("Includes GST of", gstIn(total).asMoney()))
            paidBy(payment).dropLast(1).forEach { add(PaperFact(label(it), it.amountCents.asMoney())) }
            add(PaperFact(label(payment), payment.amountCents.asMoney(), strong = true))
            if (!refund && !void) add(PaperFact("Still to pay", (left?.run { next.cents + balance } ?: 0).asMoney()))
        },
        sections = buildList {
            when {
                left != null -> add(
                    PaperSection(
                        "What's left to pay",
                        if (left.next.isDeposit) "${left.next.cents.asMoney()} of the deposit by ${left.next.date.asLongDate()}\nBalance of ${left.balance.asMoney()} by ${invoice.dueDate.asLongDate()}"
                        else "${left.next.cents.asMoney()} by ${left.next.date.asLongDate()}",
                    ),
                )
                !refund && !void -> add(PaperSection("Paid in full", "Thank you."))
            }
            add(PaperSection("", if (invoice.includesGst) "Your tax invoice is ${invoice.number}, dated ${invoice.issueDate.asLongDate()}." else "No GST has been charged."))
        },
    )
}

/** What goes in the email with a receipt. */
fun HarpyData.receiptMessage(payment: Payment): String {
    val invoice = invoice(payment.invoiceId) ?: return ""
    val amount = abs(payment.amountCents).asMoney()
    val about = forWhat(invoice)
    val left = leftAfter(payment)
    val body = when {
        payment.amountCents < 0 -> "I've refunded $amount$about. The receipt is attached."
        left != null -> "Thank you for your payment of $amount$about. Your receipt is attached. The ${left.next.cents.asMoney()} left ${if (left.next.isDeposit) "of the deposit" else "to pay"} " +
            "${if (left.next.date < payment.date) "was" else "is"} due by ${left.next.date.asLongDate()}${if (left.next.isDeposit) ", and the balance of ${left.balance.asMoney()} is due by ${invoice.dueDate.asLongDate()}" else ""}."
        invoice.status == DocumentStatus.VOID -> "Your receipt for $amount$about is attached."
        else -> "Thank you for your payment of $amount$about. Your receipt is attached, and everything is now paid."
    }
    return greeting(client(invoice.clientId)) + "\n\n" + body + "\n\n" + signOff()
}

/** A receipt to look over and send. [id] is the payment's. */
@Composable
fun HarpyScope.ReceiptScreen(id: Long) {
    val payment = data.payments.firstOrNull { it.id == id && it.creditInvoiceId == null } ?: return
    val invoice = data.invoice(payment.invoiceId) ?: return
    val paper = remember(data, payment) { data.receiptPaper(payment) } ?: return
    var editing by rememberSaveable { mutableStateOf(false) }

    val sendTo = data.emailFor(invoice)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val email = paperEmailer(sendTo)
    val emailed = canEmail(sendTo)
    val share: () -> Unit = { scope.launch { context.sendPaper(paper, data.branding.logoFile, sendTo, data.receiptMessage(payment)) } }
    val refund = payment.amountCents < 0

    PaperScreen(
        paper.title, paper, "Send receipt", { if (emailed) email(paper, data.receiptMessage(payment)) else share() }, startAsPages = false,
        actions = {
            IconButton(onClick = { editing = true }) { Icon(Icons.Outlined.Edit, if (refund) "Edit refund" else "Edit payment") }
            MoreMenu(
                listOfNotNull(
                    "Change the look" to { go(Routes.BRANDING) },
                    if (emailed) "Send with another app" to share else null,
                ),
            )
        },
    )
    if (editing) PaymentDialog(data.summarise(invoice, today), payment, refund, onDeleted = ::back) { editing = false }
}
