package app.harpy.feature.invoices

import androidx.compose.runtime.Composable
import app.harpy.ui.ComingSoon
import app.harpy.ui.HarpyScope

/** Who owes what, then all quotes and invoices. Links to expenses, trips and the price list. */
@Composable
fun HarpyScope.MoneyScreen() = ComingSoon("Money")

/** One quote or invoice: lines, payments, share as PDF, turn a quote into an invoice. */
@Composable
fun HarpyScope.InvoiceScreen(id: Long) = ComingSoon("Invoice", ::back)

/** [id] 0 is a new document, filled in from the booking when there is one. */
@Composable
fun HarpyScope.EditInvoiceScreen(id: Long, quote: Boolean, bookingId: Long?, clientId: Long?) = ComingSoon("Edit invoice", ::back)

/** Price list. */
@Composable
fun HarpyScope.PackagesScreen() = ComingSoon("Packages", ::back)
