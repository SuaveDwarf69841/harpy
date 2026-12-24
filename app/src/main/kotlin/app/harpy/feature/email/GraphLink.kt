package app.harpy.feature.email

import jakarta.mail.Session
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.UnknownHostException
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Base64
import java.util.Properties
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Microsoft doesn't number its email, so every email that is in a folder has this number. */
private const val THERE = 1L

private const val PAGE = 50
private const val FIRST_PAGE = 100
private const val MOST = 300
private const val MOST_OLDER = 100

/** Microsoft answers no more than this many questions about one mailbox at a time. */
private const val AT_ONCE = 4

/** Files up to here go in one piece. Bigger ones go in pieces of [PIECE]. */
private const val SMALL_FILE = 2_900_000L
private const val PIECE = 10 * 320 * 1024

/**
 * Talks to an Outlook mailbox through Microsoft Graph, its web service for apps. Outlook has IMAP and
 * SMTP too, but Microsoft turns sending that way off for new personal accounts, and nobody can turn it on.
 *
 * [key] gives the short key to the mailbox, or a new one when the last was turned down.
 */
class GraphLink(private val account: MailAccount, private val web: Web, private val home: String, private val key: (fresh: Boolean) -> String) : MailLink {
    private val own = account.address.lowercase()

    // What Microsoft sends. Anything in it can be missing.

    @Serializable private class Person(val emailAddress: Address = Address())
    @Serializable private class Address(val name: String = "", val address: String = "")
    @Serializable private class Property(val id: String = "", val value: String = "")
    @Serializable private class Words(val contentType: String = "", val content: String = "")

    @Serializable
    private class Mail(
        val id: String = "", val internetMessageId: String = "", val subject: String = "", val from: Person = Person(),
        val toRecipients: List<Person> = emptyList(), val ccRecipients: List<Person> = emptyList(), val replyTo: List<Person> = emptyList(),
        val receivedDateTime: String = "", val sentDateTime: String = "", val isRead: Boolean = false, val isDraft: Boolean? = null,
        val hasAttachments: Boolean = false, val parentFolderId: String = "", val body: Words = Words(),
        @SerialName("singleValueExtendedProperties") val more: List<Property> = emptyList(),
    )

    @Serializable private class Mails(val value: List<Mail> = emptyList(), @SerialName("@odata.nextLink") val next: String = "")

    @Serializable
    private class Attached(@SerialName("@odata.type") val kind: String = "", val id: String = "", val name: String = "", val contentType: String = "", val size: Long = 0, val isInline: Boolean = false)

    @Serializable private class AttachedList(val value: List<Attached> = emptyList())
    @Serializable private class Place(val id: String = "")
    @Serializable private class Someone(val mail: String = "", val userPrincipalName: String = "")
    @Serializable private class Upload(val uploadUrl: String = "")
    @Serializable private class Refusal(val error: Reason = Reason())
    @Serializable private class Reason(val code: String = "", val message: String = "")
    @Serializable private class Answers(val responses: List<Answer> = emptyList())
    @Serializable private class Answer(val id: String = "", val status: Int = 0, val headers: Map<String, String> = emptyMap(), val body: JsonElement? = null)

    /** Which folder this is in Microsoft's own words. [MailFolder.ARCHIVE] is the whole mailbox. */
    private val MailFolder.path: String get() = when (this) {
        MailFolder.INBOX -> "/me/mailFolders/inbox/messages"
        MailFolder.SENT -> "/me/mailFolders/sentitems/messages"
        MailFolder.ARCHIVE -> "/me/messages"
    }

    // Asking

    private fun address(path: String, vararg query: Pair<String, String>) = home + path + if (query.isEmpty()) "" else "?" + form(*query)

    private fun headers(fresh: Boolean) = mapOf(
        "Authorization" to "Bearer ${key(fresh)}", "Accept" to "application/json",
        // An email's usual id changes when it moves, such as from Drafts to Sent.
        "Prefer" to "IdType=\"ImmutableId\"",
    )

    private fun keyed(ask: (Map<String, String>) -> Web.Reply): Web.Reply {
        val first = ask(headers(fresh = false))
        // A key that is turned down has done nothing, so asking again is safe, even for a send.
        val reply = if (first.code == 401) ask(headers(fresh = true)) else first
        if (reply.code == 401) throw MailTrouble(MailProblem.SIGNED_OUT, reason(reply.text).message)
        return reply
    }

    private fun get(address: String): String = keyed { web.ask("GET", address, it) }.orRefuse()
    private fun post(address: String, body: ByteArray, type: String = "application/json"): Web.Reply = keyed { web.ask("POST", address, it + ("Content-Type" to type), body) }

    private fun reason(text: String): Reason = try { JSON.decodeFromString<Refusal>(text).error } catch (_: SerializationException) { Reason() }

    private fun Web.Reply.orRefuse(sending: Boolean = false): String = if (good) text else throw refusal(code, reason(text), sending)

    private fun refusal(code: Int, reason: Reason, sending: Boolean = false): MailTrouble {
        val words = listOf(reason.message, reason.code).firstOrNull { it.isNotBlank() }.orEmpty()
        return when {
            reason.code.startsWith("MailboxNot") -> MailTrouble(MailProblem.NO_MAILBOX, tidy(words))
            code == 429 || code >= 500 -> MailTrouble(MailProblem.BUSY)
            sending -> MailTrouble(MailProblem.REFUSED, tidy(words))
            code == 404 -> MailTrouble(MailProblem.GONE)
            else -> MailTrouble(MailProblem.BUSY, tidy(words))
        }
    }

    private fun <T> asking(work: () -> T): T = try {
        work()
    } catch (e: IOException) {
        throw webTrouble(e)
    } catch (e: RuntimeException) {
        // An answer that makes no sense mustn't stop Harpy.
        throw MailTrouble(MailProblem.BUSY, cause = e)
    }

    private class Ask(val method: String, val path: String, val body: JsonObject? = null)

    /** Several small questions in one go. Every one of them is answered, or this throws. The answer is null for something that isn't there. */
    private fun together(asks: List<Ask>): List<JsonElement?> = asks.chunked(AT_ONCE).flatMap { few ->
        val answers = arrayOfNulls<Answer>(few.size)
        for (turn in 1..3) {
            val left = few.indices.filter { answers[it] == null }
            val question = buildJsonObject {
                putJsonArray("requests") {
                    left.forEach { i ->
                        addJsonObject {
                            put("id", "$i")
                            put("method", few[i].method)
                            put("url", few[i].path)
                            few[i].body?.let { body -> put("body", body); putJsonObject("headers") { put("Content-Type", "application/json") } }
                        }
                    }
                }
            }
            val said = JSON.decodeFromString<Answers>(post(address("/\$batch"), question.toString().toByteArray()).orRefuse()).responses
            said.forEach { answer -> answer.id.toIntOrNull()?.takeIf { it in left && answer.status != 429 }?.let { answers[it] = answer } }
            if (answers.all { it != null }) break
            if (turn == 3) throw MailTrouble(MailProblem.BUSY)
            val wait = said.maxOfOrNull { answer -> answer.headers.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value?.toLongOrNull() ?: 0 } ?: 0
            Thread.sleep(wait.coerceIn(1, 10) * 1000)
        }
        answers.map { answer ->
            when (answer!!.status) {
                in 200..299 -> answer.body ?: JsonObject(emptyMap())
                404 -> null
                401 -> throw MailTrouble(MailProblem.SIGNED_OUT)
                else -> throw refusal(answer.status, answer.body?.let { reason(it.toString()) } ?: Reason())
            }
        }
    }

    // Whose mailbox

    /** The mailbox's own address, which can differ from the one that was typed. Empty if Microsoft doesn't say. */
    fun whose(): String = asking {
        val me = JSON.decodeFromString<Someone>(get(address("/me", "\$select" to "mail,userPrincipalName")))
        listOf(me.mail, me.userPrincipalName).map { it.trim() }.firstOrNull(::isAddress).orEmpty()
    }

    override fun checkIncoming() = asking {
        val reply = keyed { web.ask("GET", address("/me/mailFolders/inbox", "\$select" to "id"), it) }
        if (reply.code == 404) throw MailTrouble(MailProblem.NO_MAILBOX, tidy(reason(reply.text).message))
        reply.orRefuse()
        Unit
    }

    /** The same key opens both ways. */
    override fun checkOutgoing() {}

    // Reading

    private fun list(address: String): Mails = JSON.decodeFromString(get(address))

    /** A list with the headers that say what an email answers. If Microsoft won't give those here, the list still comes. */
    private fun described(path: String, vararg query: Pair<String, String>): Mails {
        val reply = keyed { web.ask("GET", address(path, *query, "\$select" to DESCRIBED, "\$expand" to HEADERS), it) }
        return if (reply.code == 400) list(address(path, *query, "\$select" to DESCRIBED)) else JSON.decodeFromString(reply.orRefuse())
    }

    override fun arrivals(folder: MailFolder, mark: FolderMark?, since: Long): Arrivals = asking {
        val again = mark == null || mark.validity != THERE
        val from = if (again) since else mark.lastUid
        val found = mutableListOf<Mail>()
        var page = described(folder.path, "\$orderby" to "receivedDateTime desc", "\$top" to "${if (again) FIRST_PAGE else PAGE}")
        while (true) {
            // The first page is always taken whole, because an email that is moved here keeps its old date.
            found += page.value.filter { it.isDraft != true && it.came() >= since }
            if (page.value.isEmpty() || page.value.last().came() < maxOf(from, since) || found.size >= MOST) break
            page = list(page.next.takeIf { it.startsWith("$home/") } ?: break)
        }
        val last = maxOf(found.maxOfOrNull { it.came() } ?: 0, if (again) 0 else mark.lastUid)
        Arrivals(found.take(MOST).reversed().map { describe(folder, it) }, FolderMark(folder, THERE, last), startAgain = mark != null && again)
    }

    private fun Mail.came(): Long = time(receivedDateTime) ?: time(sentDateTime) ?: 0

    private fun time(text: String): Long? = try { Instant.parse(text).toEpochMilli() } catch (_: DateTimeParseException) { null }

    /** The Message-ID without its brackets, or Microsoft's own id for an email that has no proper one. */
    private fun Mail.messageId(): String = internetMessageId.removeSurrounding("<", ">").takeIf { "<$it>" == internetMessageId && it.none { c -> c.isWhitespace() } } ?: "none-$id"

    private fun describe(folder: MailFolder, mail: Mail): MailMessage {
        fun header(name: String) = mail.more.firstOrNull { it.id.endsWith(name, ignoreCase = true) }?.value.orEmpty()
        return foundEmail(
            folder, THERE, own, mail.messageId(), references = header(REFERENCES), inReplyTo = header(IN_REPLY_TO), subject = mail.subject,
            sender = mail.from.emailAddress.name, from = mail.from.emailAddress.address, replyTo = mail.replyTo.map { it.emailAddress.address },
            to = (mail.toRecipients + mail.ccRecipients).map { it.emailAddress.address },
            date = (if (folder == MailFolder.SENT) time(mail.sentDateTime) else null) ?: mail.came(),
            bulk = isBulk(header(UNSUBSCRIBE), header("List-Id"), header("Precedence")), seen = mail.isRead,
        )
    }

    private fun theOne(messageId: String) = "\$filter" to "internetMessageId eq '<${messageId.replace("'", "''")}>'"

    /** Looks for each of [ids] in [folder], all at once. */
    private fun lookUp(folder: MailFolder, ids: List<String>): List<Mail?> = together(
        ids.map { id ->
            val wanted = "\$select" to "id,isRead"
            Ask("GET", if (id.startsWith("none-")) "/me/messages/${escaped(id.removePrefix("none-"))}?" + form(wanted) else "${folder.path}?" + form(theOne(id), wanted))
        },
    ).mapIndexed { i, found -> found?.let { if (ids[i].startsWith("none-")) JSON.decodeFromJsonElement(Mail.serializer(), it) else JSON.decodeFromJsonElement(Mails.serializer(), it).value.firstOrNull() } }

    override fun seen(folder: MailFolder, messages: List<MailMessage>): Map<Long, Boolean> = asking {
        if (messages.isEmpty()) return@asking emptyMap()
        val top = "${(messages.size + 10).coerceAtMost(MOST)}"
        val listed = list(address(folder.path, "\$orderby" to "receivedDateTime desc", "\$top" to top, "\$select" to "id,internetMessageId,isRead")).value.associate { it.messageId() to it.isRead }
        // Whatever isn't among the newest has been moved or deleted, or is just further down.
        val rest = messages.filter { it.messageId !in listed }
        val further = rest.zip(lookUp(folder, rest.map { it.messageId })).mapNotNull { (message, found) -> found?.let { message.id to it.isRead } }
        messages.mapNotNull { message -> listed[message.messageId]?.let { message.id to it } }.toMap() + further
    }

    override fun isInBin(messageId: String): Boolean = asking { isIn("deleteditems", messageId) }
    override fun isInSent(messageId: String): Boolean = asking { isIn("sentitems", messageId) }
    private fun isIn(folder: String, messageId: String) = list(address("/me/mailFolders/$folder/messages", theOne(messageId), "\$select" to "id")).value.isNotEmpty()

    override fun allWith(address: String): List<MailMessage> = asking {
        val (inbox, sent, bin, junk) = together(listOf("inbox", "sentitems", "deleteditems", "junkemail").map { Ask("GET", "/me/mailFolders/$it?" + form("\$select" to "id")) })
            .map { found -> found?.let { JSON.decodeFromJsonElement(Place.serializer(), it).id }.orEmpty() }
        described("/me/messages", "\$search" to "\"participants:$address\"", "\$top" to "$MOST_OLDER").value
            .filter { it.isDraft != true && it.parentFolderId != bin && it.parentFolderId != junk }
            .map { mail -> describe(when (mail.parentFolderId) { inbox -> MailFolder.INBOX; sent -> MailFolder.SENT; else -> MailFolder.ARCHIVE }, mail).copy(uid = 0) }
            .filter { it.fromAddress == address || address in it.recipients }.sortedBy { it.date }
    }

    private fun find(message: MailMessage, wanted: String): Mail {
        val id = message.messageId
        if (id.startsWith("none-")) return JSON.decodeFromString(get(address("/me/messages/${escaped(id.removePrefix("none-"))}", "\$select" to wanted)))
        return list(address("/me/messages", theOne(id), "\$select" to wanted)).value.firstOrNull() ?: throw MailTrouble(MailProblem.GONE)
    }

    override fun body(message: MailMessage): MailBody = asking {
        val mail = find(message, "id,body,hasAttachments")
        val page = mail.body.content.takeIf { mail.body.contentType.equals("html", ignoreCase = true) && it.isNotBlank() }
        val text = page?.let(::htmlToText) ?: mail.body.content.replace("\r\n", "\n").trim()
        // Microsoft doesn't count pictures inside the text as attachments.
        val files = if (mail.hasAttachments || page?.contains("cid:", ignoreCase = true) == true) files(mail.id) else emptyList()
        MailBody(text.take(LONGEST_TEXT), page?.takeIf { it.length <= LONGEST_TEXT }, files)
    }

    private fun files(id: String): List<FoundFile> =
        JSON.decodeFromString<AttachedList>(get(address("/me/messages/${escaped(id)}/attachments", "\$select" to "id,name,contentType,size,isInline"))).value
            // Links to files in OneDrive are in the text already. Logos in a signature are small, and belong to the layout.
            .filterNot { it.kind.endsWith("referenceAttachment") || it.isInline && it.size < 20_000 }
            .map { file ->
                val email = file.kind.endsWith("itemAttachment")
                val name = file.name.ifBlank { "Attachment" } + if (email && !file.name.endsWith(".eml", ignoreCase = true)) ".eml" else ""
                FoundFile(file.id, safeFileName(name), if (email) "message/rfc822" else file.contentType.substringBefore(';').trim().lowercase().ifEmpty { "application/octet-stream" }, file.size)
            }

    override fun save(message: MailMessage, part: String, out: OutputStream) = asking {
        val mail = find(message, "id")
        keyed { web.fetch(address("/me/messages/${escaped(mail.id)}/attachments/${escaped(part)}/\$value"), it - "Accept", out) }.orRefuse()
        Unit
    }

    override fun markSeen(messages: List<MailMessage>, seen: Boolean) = asking {
        val there = messages.groupBy { it.folder }.flatMap { (folder, group) -> lookUp(folder, group.map { it.messageId }) }.filterNotNull()
        together(there.map { Ask("PATCH", "/me/messages/${escaped(it.id)}", buildJsonObject { put("isRead", seen) }) })
        Unit
    }

    // Sending

    /** First a draft in the harpist's own Drafts folder, then its files, then one request to send it. A draft can only be sent once. */
    override fun send(mail: OutgoingMail) {
        val draft = asking { prepare(mail) }
        val reply = try {
            post(address("/me/messages/$draft/send"), ByteArray(0))
        } catch (e: IOException) {
            // Nobody was there to hear it.
            if (e is UnknownHostException || e is ConnectException) { forget(draft); throw webTrouble(e) }
            if (hasGone(draft)) return
            throw MailTrouble(MailProblem.UNSURE, cause = e)
        } catch (e: MailTrouble) {
            forget(draft)
            throw e
        }
        if (reply.good) return
        if (reply.code >= 500) { if (hasGone(draft)) return else throw MailTrouble(MailProblem.UNSURE) }
        forget(draft)
        reply.orRefuse(sending = true)
    }

    private fun prepare(mail: OutgoingMail): String {
        // One that was left behind when an earlier try at this same email failed.
        list(address("/me/mailFolders/drafts/messages", theOne(mail.messageId), "\$select" to "id")).value.forEach { remove(escaped(it.id)) }
        val written = ByteArrayOutputStream().also { written(mail, account, Session.getInstance(Properties()), files = emptyList()).writeTo(it) }
        val made = post(address("/me/messages"), Base64.getEncoder().encode(written.toByteArray()), "text/plain").orRefuse(sending = true)
        val draft = escaped(JSON.decodeFromString<Mail>(made).id)
        try {
            mail.files.forEach { attach(draft, it) }
        } catch (e: IOException) {
            forget(draft)
            throw e
        } catch (e: MailTrouble) {
            forget(draft)
            throw e
        }
        return draft
    }

    private fun attach(draft: String, file: OutgoingFile) {
        val size = file.file.length()
        if (size <= SMALL_FILE) {
            val whole = buildJsonObject {
                put("@odata.type", "#microsoft.graph.fileAttachment")
                put("name", file.name)
                put("contentType", file.type)
                put("contentBytes", Base64.getEncoder().encodeToString(file.file.readBytes()))
            }
            post(address("/me/messages/$draft/attachments"), whole.toString().toByteArray()).orRefuse(sending = true)
            return
        }
        val about = buildJsonObject {
            putJsonObject("AttachmentItem") {
                put("attachmentType", "file")
                put("name", file.name)
                put("size", size)
                put("contentType", file.type)
            }
        }
        val place = JSON.decodeFromString<Upload>(post(address("/me/messages/$draft/attachments/createUploadSession"), about.toString().toByteArray()).orRefuse(sending = true)).uploadUrl
        RandomAccessFile(file.file, "r").use { from ->
            for (start in 0 until size step PIECE.toLong()) {
                val piece = ByteArray(minOf(PIECE.toLong(), size - start).toInt())
                from.readFully(piece)
                // This address is its own key, so it doesn't get the mailbox's.
                web.ask("PUT", place, mapOf("Content-Type" to "application/octet-stream", "Content-Range" to "bytes $start-${start + piece.size - 1}/$size"), piece).orRefuse(sending = true)
            }
        }
    }

    /** After an unclear answer. An email that is no longer a draft has been sent. */
    private fun hasGone(draft: String): Boolean = try {
        JSON.decodeFromString<Mail>(get(address("/me/messages/$draft", "\$select" to "id,isDraft"))).isDraft == false
    } catch (_: IOException) {
        false
    } catch (_: MailTrouble) {
        false
    } catch (_: SerializationException) {
        false
    }

    private fun remove(draft: String) = keyed { web.ask("DELETE", address("/me/messages/$draft"), it) }

    /** Clears away a draft that certainly wasn't sent. If that fails too, [prepare] does it next time. */
    private fun forget(draft: String) {
        try { remove(draft) } catch (_: IOException) { } catch (_: MailTrouble) { }
    }

    /** Microsoft does this by itself. */
    override fun keepInSent(mail: OutgoingMail) {}

    override fun close() {}

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        // Outlook keeps these headers under numbers, and any others under their names.
        const val IN_REPLY_TO = "0x1042"
        const val REFERENCES = "0x1039"
        const val UNSUBSCRIBE = "0x1045"
        const val NAMED = "String {00020386-0000-0000-C000-000000000046} Name"
        const val DESCRIBED = "id,internetMessageId,subject,from,toRecipients,ccRecipients,replyTo,receivedDateTime,sentDateTime,isRead,isDraft,parentFolderId"
        const val HEADERS = "singleValueExtendedProperties(\$filter=id eq 'String $IN_REPLY_TO' or id eq 'String $REFERENCES' or id eq 'String $UNSUBSCRIBE' or id eq '$NAMED List-Id' or id eq '$NAMED Precedence')"
    }
}
