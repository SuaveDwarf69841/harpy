package app.harpy.feature.clients

import app.harpy.data.Client
import app.harpy.data.DocumentKind
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.feature.paper.abnLine
import app.harpy.feature.paper.filled

/*
 * A client can be a business, or work for one. Its name goes on whatever is made out to them, and in the
 * accountant's files. Everywhere else they go by Client.name, which is what the harpist calls them.
 */

/** Who a quote, an invoice or a contract is made out to. */
val Client.madeOutTo: String get() = businessName.trim().ifEmpty { name.trim() }

private val BETWEEN_WORDS = Regex("[^\\p{L}\\p{N}'’]+")

/** The words of a name with a space around each, so that Sam isn't found in Samson. */
private fun String.asWords(): String = split(BETWEEN_WORDS).filter { it.isNotEmpty() }.joinToString("") { " ${it.lowercase()}" } + " "

/** The business they work for. Empty when its name has theirs in it, such as Harbour View for Harbour View Pty Ltd. */
val Client.worksFor: String get() = businessName.trim().takeUnless { name.asWords() in it.asWords() }.orEmpty()

/** "Mia Hart, Perth Events", to tell clients apart when choosing one. */
val Client.nameAndBusiness: String get() = listOf(name, worksFor).filled().joinToString(", ")

val Client.hasBusinessDetails: Boolean get() = listOf(businessName, abn, invoiceEmail, invoiceAddress).any { it.isNotBlank() }

/** Where to send a quote or an invoice. A quote goes to whoever asked for it, and an invoice to whoever pays it. */
fun HarpyData.emailFor(invoice: Invoice): String = client(invoice.clientId)?.run { if (invoice.kind == DocumentKind.QUOTE) email else invoiceEmail.ifBlank { email } }.orEmpty()

/** The client at the top of a paper. From $1,000, a tax invoice has to say who the buyer is, or give their ABN. */
fun Client?.addressLines(forInvoice: Boolean = false): List<String> = if (this == null) emptyList() else listOf(
    madeOutTo, abnLine(abn), if (worksFor.isEmpty()) "" else "Attention: ${name.trim()}",
    if (forInvoice) invoiceAddress.ifBlank { address } else address, if (forInvoice) invoiceEmail.ifBlank { email } else email,
).filled()
