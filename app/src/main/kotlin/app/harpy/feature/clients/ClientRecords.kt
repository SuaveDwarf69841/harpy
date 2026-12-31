package app.harpy.feature.clients

import app.harpy.data.Booking
import app.harpy.data.Client
import app.harpy.data.ClientContact
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.data.Student
import app.harpy.domain.unpaidInvoices
import app.harpy.domain.notOver
import app.harpy.domain.upcoming

/** Clients whose name, business, email, phone, ABN, student or other contact contains [text]. Spaces and brackets in numbers don't matter. */
fun List<Client>.matching(text: String, students: List<Student> = emptyList(), contacts: List<ClientContact> = emptyList()): List<Client> {
    val wanted = text.trim()
    if (wanted.isEmpty()) return this
    val digits = if (wanted.any { it.isLetter() }) "" else wanted.filter { it.isDigit() }
    fun has(vararg words: String) = words.any { it.contains(wanted, ignoreCase = true) }
    fun hasNumber(vararg numbers: String) = digits.isNotEmpty() && numbers.any { number -> digits in number.filter { it.isDigit() } }
    val throughOthers = students.filter { has(it.name) }.map { it.clientId }.toSet() + contacts.filter { has(it.name, it.role, it.email) || hasNumber(it.phone) }.map { it.clientId }
    return filter { client ->
        has(client.name, client.greetingName, client.businessName, client.email, client.invoiceEmail) || hasNumber(client.phone, client.abn) || client.id in throughOthers
    }
}

/** Everything of a client's own to find them by, except for their address and notes. Numbers can be typed with or without the spaces. */
val Client.searchText: String get() = "$name $greetingName $businessName $phone ${phone.filter(Char::isDigit)} $abn ${abn.filter(Char::isDigit)} $email $invoiceEmail"

fun HarpyData.nextBookingFor(clientId: Long, today: Long, minute: Int): Booking? = bookings.filter { it.clientId == clientId }.upcoming(today).notOver(today, minute).firstOrNull()

fun HarpyData.owedBy(clientId: Long, today: Long): Long =
    unpaidInvoices(today).filter { it.invoice.clientId == clientId }.sumOf { it.owingCents }

/** Their quotes and invoices, newest first. Any with money still to come go before the rest, first due first, so that newer ones already paid never hide them. */
fun HarpyData.invoicesOf(clientId: Long, today: Long): List<Invoice> {
    val owing = unpaidInvoices(today).map { it.invoice }.filter { it.clientId == clientId }
    return owing + (invoices.filter { it.clientId == clientId } - owing.toSet())
}

/** Quotes and invoices for this client's bookings that went to somebody else, such as their planner, newest first. */
fun HarpyData.madeOutToOthers(clientId: Long): List<Invoice> =
    bookingsOf(clientId).flatMap { invoicesCovering(it.id) }.filter { it.clientId != clientId }.distinct().sortedByDescending { it.id }

/** A client on a booking, invoice or contract can't be deleted, because those records need their name. Nor can one with students. */
fun HarpyData.canDeleteClient(clientId: Long): Boolean =
    bookings.none { it.clientId == clientId } && invoices.none { it.clientId == clientId } &&
        contracts.none { it.clientId == clientId } && studentsOf(clientId).isEmpty()

/** Another client who already has this name, so the same person isn't added twice. */
fun HarpyData.sameName(client: Client): Client? =
    clients.firstOrNull { it.id != client.id && client.name.isNotBlank() && it.name.trim().equals(client.name.trim(), ignoreCase = true) }

fun Client.trimmed() = copy(
    name = name.trim(), greetingName = greetingName.trim(), phone = phone.trim(), email = email.trim(), address = address.trim(), notes = notes.trim(),
    businessName = businessName.trim(), abn = abn.trim(), invoiceEmail = invoiceEmail.trim(), invoiceAddress = invoiceAddress.trim(),
)
