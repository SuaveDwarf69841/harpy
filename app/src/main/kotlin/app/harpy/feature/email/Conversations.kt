package app.harpy.feature.email

import app.harpy.data.Booking
import app.harpy.data.Client
import app.harpy.data.HarpyData
import app.harpy.feature.clients.allBookingsOf
import app.harpy.feature.clients.madeOutTo
import app.harpy.domain.isActive
import java.time.Instant
import java.time.ZoneId

/** Emails that answer one another, oldest first. */
data class Conversation(val emails: List<MailMessage>) {
    val latest: MailMessage get() = emails.last()
    val subject: String get() = emails.first().subject.bareSubject().ifBlank { "No subject" }
    val unread: Boolean get() = emails.any { !it.seen && !it.mine }

    /** Nobody wrote these to the harpist in person. */
    val bulk: Boolean get() = emails.all { it.bulk }

    /** Everyone in it apart from the harpist, whoever wrote or was written to last first. */
    fun others(own: String): List<String> =
        emails.asReversed().flatMap { if (it.mine) it.recipients else listOf(it.writer) + it.recipients }.filter { it.isNotEmpty() && it != own.lowercase() }.distinct()

    operator fun contains(id: Long): Boolean = emails.any { it.id == id }
}

/** Taken off the front of a subject to see what it is really about. */
private val PREFIX = Regex("^\\s*((re|fwd?|aw|sv|antw)\\s*(\\[\\d+])?\\s*:\\s*)+", RegexOption.IGNORE_CASE)
fun String.bareSubject(): String = replace(PREFIX, "").trim()
fun String.isAnswer(): Boolean = PREFIX.containsMatchIn(this)

/** Some apps don't say which email they are answering. Then the same subject with the same person counts, if it is this recent. */
private const val SAME_SUBJECT_MILLIS = 60 * 86_400_000L

/** Groups emails into conversations, the one with the newest email first. */
fun conversationsOf(messages: List<MailMessage>, own: String): List<Conversation> {
    // The same email can be in two folders, such as one the harpist sent to themselves.
    val emails = messages.sortedBy { it.folder.ordinal }.distinctBy { it.messageId }.sortedWith(compareBy({ it.date }, { it.id }))
    val groups = Groups()
    val bySubject = HashMap<Pair<String, String>, MailMessage>()
    emails.forEach { email ->
        groups.join(email.messageId, email.messageId)
        val answered = email.answers.split(' ').filter { it.isNotEmpty() }
        answered.forEach { groups.join(it, email.messageId) }
        val keys = (if (email.mine) email.recipients else listOf(email.writer)).filter { it != own.lowercase() }.map { it to email.subject.bareSubject().lowercase() }
        if (answered.isEmpty() && email.subject.isAnswer()) {
            keys.firstNotNullOfOrNull(bySubject::get)?.takeIf { email.date - it.date < SAME_SUBJECT_MILLIS }?.let { groups.join(it.messageId, email.messageId) }
        }
        keys.forEach { bySubject[it] = email }
    }
    return emails.groupBy { groups.of(it.messageId) }.values.map(::Conversation).sortedByDescending { it.latest.date }
}

/** Joins ids into groups that know when they are the same. */
private class Groups {
    private val parent = HashMap<String, String>()
    fun of(id: String): String {
        var top = id
        while (true) top = parent[top]?.takeIf { it != top } ?: break
        var each = id
        while (each != top) each = parent.put(each, top) ?: top
        return top
    }
    fun join(one: String, other: String) {
        parent.putIfAbsent(one, one)
        parent.putIfAbsent(other, other)
        parent[of(one)] = of(other)
    }
}

private val BETWEEN_ADDRESSES = Regex("[\\s,;]+")

/** The addresses in what someone typed, which may be more than one. */
fun String.addresses(): List<String> = split(BETWEEN_ADDRESSES).map { it.trim('<', '>', '"') }.filter { it.isNotEmpty() }

/** Everywhere a client writes from, which for a business can include its accounts department. */
fun Client.addresses(): List<String> = email.addresses() + invoiceEmail.addresses()

private fun String.has(address: String): Boolean = addresses().any { it.equals(address, ignoreCase = true) }

fun Client.hasAddress(address: String): Boolean = email.has(address) || invoiceEmail.has(address)

/** Two clients from one business can share where their invoices go, so an address of somebody's own counts first. */
fun HarpyData.clientAt(address: String): Client? = if (address.isBlank()) null else clients.firstOrNull { it.email.has(address) } ?: clients.firstOrNull { it.invoiceEmail.has(address) }

fun HarpyData.clientIn(conversation: Conversation, own: String): Client? = conversation.others(own).firstNotNullOfOrNull(::clientAt)

fun Long.toDay(): Long = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

/** The harpist's own choice for a conversation, wrapped so that choosing "none" differs from not choosing. */
fun Conversation.choice(choices: List<BookingChoice>): BookingChoice? = choices.lastOrNull { choice -> emails.any { it.messageId == choice.messageId } }

/**
 * The booking a conversation is about: the harpist's choice, or else the client's first booking on or
 * after the day of the last email, or else their most recent one.
 */
fun HarpyData.bookingFor(conversation: Conversation, own: String, choices: List<BookingChoice>): Booking? {
    conversation.choice(choices)?.let { choice -> if (choice.bookingId == null) return null else booking(choice.bookingId)?.let { return it } }
    val client = clientIn(conversation, own) ?: return null
    val theirs = allBookingsOf(client.id).filter { it.isActive }.sortedBy { it.date }
    val day = conversation.latest.date.toDay()
    return theirs.firstOrNull { it.date >= day } ?: theirs.lastOrNull()
}

/** How to name whoever is at [address]: the client's name, the name they write under, or the address itself. Someone in accounts isn't the client, so that is the business. */
fun HarpyData.nameAt(address: String, messages: List<MailMessage>): String =
    clientAt(address)?.run { if (email.has(address)) name else madeOutTo }?.ifBlank { null } ?: messages.firstOrNull { it.fromAddress == address && it.fromName.isNotBlank() }?.fromName ?: address
