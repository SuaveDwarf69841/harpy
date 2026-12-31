package app.harpy.feature.clients

import app.harpy.data.Client
import app.harpy.data.ClientContact
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.feature.email.addresses
import app.harpy.feature.invoices.greeting
import app.harpy.feature.music.searchable
import app.harpy.feature.paper.filled
import app.harpy.feature.undo.deletingAmongChanges
import app.harpy.ui.catchUp

/*
 * A client's own name, phone and email are the main ones: they go on paper, and messages are written to them.
 * A ClientContact is anything more. With a name it is somebody else to reach, such as the groom or a planner.
 * Without one it is another number or email of the client's own.
 */

/** Also somebody whose name isn't known yet, such as "The celebrant". */
val ClientContact.isPerson: Boolean get() = name.isNotBlank() || phone.isBlank() && email.isBlank()

/** Their name, or else whatever tells it from the others: "Sam Lee", "Work" or "08 5550 0001". */
val ClientContact.title: String get() = listOf(name, role, phone, email).filled().firstOrNull().orEmpty()

/** "Sam Lee, Groom" */
val ClientContact.who: String get() = listOf(name, role).filled().joinToString(", ")

/** On one line: "Sam Lee, Groom, 0400 000 002". */
val ClientContact.inOneLine: String get() = listOf(who, phone.ifBlank { email }).filled().joinToString(", ")

/** Everything to find it by. Numbers can be typed with or without the spaces. */
val ClientContact.searchText: String get() = "$name $role $phone ${phone.filter(Char::isDigit)} $email"

val ClientContact.isEmpty: Boolean get() = title.isEmpty()

fun ClientContact.trimmed() = copy(name = name.trim(), role = role.trim(), phone = phone.trim(), email = email.trim())

/** Everybody else to reach about a client. */
fun HarpyData.peopleFor(clientId: Long): List<ClientContact> = contactsOf(clientId).filter { it.isPerson }

/** The contact that a search for [text] found [client] by, or null when it was by something of the client's own. */
fun HarpyData.foundBy(client: Client, text: String): ClientContact? = contactsOf(client.id).foundBy(client, text)

internal fun List<ClientContact>.foundBy(client: Client, text: String): ClientContact? {
    if (text.isBlank() || isEmpty()) return null
    val own = client.searchText.searchable()
    val others = text.searchable().split(' ').filter { it.isNotEmpty() && it !in own }
    return firstOrNull { contact -> contact.searchText.searchable().let { words -> others.any { it in words } } }
}

/** One number or email to reach somebody [at], and whose it is. [isOther] when it isn't the client's own. */
data class Reach(val name: String, val role: String, val at: String, val isOther: Boolean = false) {
    /** "Sam Lee, Groom" */
    val who: String get() = listOf(name, role).filled().joinToString(", ")
}

/** The client's own first, and then everybody else's. */
private fun HarpyData.reach(client: Client, own: String, of: (ClientContact) -> String): List<Reach> =
    (listOf(Reach(client.name, "", own)) + contactsOf(client.id).sortedBy { it.isPerson }.map { Reach(it.name.ifBlank { client.name }, it.role, of(it), it.isPerson) })
        .filter { it.at.isNotBlank() }

fun HarpyData.phonesOf(client: Client): List<Reach> = reach(client, client.phone) { it.phone }
fun HarpyData.emailsOf(client: Client): List<Reach> = reach(client, client.email) { it.email }

/** The client's own numbers or emails, one to a line, each with what it is: "08 5550 0001 (Work)". */
fun List<Reach>.ownLines(): String = filter { !it.isOther }.joinToString("\n") { if (it.role.isBlank()) it.at.trim() else "${it.at.trim()} (${it.role.trim()})" }

/** For an email, which can go to all of them at once. */
fun List<Reach>.together(): Reach = Reach("All of them", "", flatMap { it.at.addresses() }.distinctBy { it.lowercase() }.joinToString(", "))

/** A [message] that was written to [client], as it goes to this one. Somebody else is greeted by their own name. */
fun Reach.greeted(message: String, client: Client?): String {
    val hello = greeting(client)
    return if (isOther && message.startsWith(hello)) greeting(Client(name = name)) + message.removePrefix(hello) else message
}

/**
 * A client's contacts as a form should save them. They may have changed on the website since the form was [opened], as in [catchUp]:
 * what was removed in this form goes, what was added there stays, and each of the others keeps what was changed in both places.
 */
fun caughtUp(opened: List<ClientContact>, draft: List<ClientContact>, now: List<ClientContact>): List<ClientContact> {
    val before = opened.associateBy { it.id }
    val current = now.associateBy { it.id }
    val kept = draft.mapNotNull { contact ->
        val was = before[contact.id] ?: return@mapNotNull contact.copy(id = 0)
        val there = current[contact.id]
        // One that was removed there comes back only if it was worked on here.
        if (there != null) catchUp(was, contact, there) else contact.copy(id = 0).takeIf { contact != was }
    }
    return (kept + now.filter { it.id !in before }).map { it.trimmed() }.filterNot { it.isEmpty }
}

/** The ones typed for a new client, once anything left empty is out. */
fun List<ClientContact>.toAdd(): List<ClientContact> = caughtUp(emptyList(), this, emptyList())

/** Saves a client with all of their [contacts]. Any that were taken off can be put back for a week, like anything deleted. */
suspend fun HarpyDb.saveClient(client: Client, contacts: List<ClientContact>): Long {
    val gone = clients().contacts().filter { old -> old.clientId == client.id && contacts.none { it.id == old.id } }
    if (gone.isEmpty()) return clients().save(client, contacts)
    var id = client.id
    deletingAmongChanges("Contact, ${gone.first().title}${if (gone.size > 1) " and ${gone.size - 1} more" else ""}", files = emptyList()) { id = clients().save(client, contacts) }
    return id
}

/** The client who goes by [name], or who has a contact that does. */
fun HarpyData.calledAlready(name: String): Client? = clients.firstOrNull { it.isCalled(name) } ?: clientContacts.firstOrNull { it.isCalled(name) }?.let { client(it.clientId) }

/** A [client] and their contacts once they have the address that somebody called [name] wrote from. It is the client's own if they had none, and otherwise another contact. */
fun HarpyData.adding(client: Client, name: String, email: String): Pair<Client, List<ClientContact>> {
    val own = name.isBlank() || client.isCalled(name)
    val contacts = contactsOf(client.id)
    if (own && client.email.isBlank()) return client.copy(email = email) to contacts
    // Someone whose number is there already only lacks an address.
    val known = contacts.firstOrNull { it.email.isBlank() && it.isCalled(name) }
    return client to if (known != null) contacts.map { if (it == known) it.copy(email = email) else it } else contacts + ClientContact(name = if (own) "" else name.trim(), email = email)
}
