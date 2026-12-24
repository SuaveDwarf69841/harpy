package app.harpy.feature.email

import jakarta.mail.Message
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import java.io.IOException
import java.io.OutputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.Properties
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Microsoft's sign-in service and one Outlook mailbox, in memory. It follows Microsoft's documentation
 * and is strict: anything Harpy asks in a way that isn't written there fails the test.
 */
class FakeMicrosoft(private val address: String = SampleMail.OWN) : Web() {
    class File(val id: String, val name: String, val type: String, val bytes: ByteArray, val inline: Boolean = false, val kind: String = "fileAttachment")

    data class Kept(
        val id: String, val folder: String, val messageId: String, val subject: String, val from: Pair<String, String>, val to: List<String>, val replyTo: List<String> = emptyList(),
        val date: Long, val seen: Boolean = false, val body: String = "", val html: Boolean = false, val headers: Map<String, String> = emptyMap(), val files: List<File> = emptyList(),
    )

    val microsoft = Microsoft(ID, this, DOOR, HOME)
    val mails = mutableListOf<Kept>()
    /** Every request, such as "GET /me/messages". */
    val asked = mutableListOf<String>()
    /** Changed by a test to act out trouble. Gets each request first, and can throw or answer it. */
    var before: (String) -> Reply? = { null }
    /** Whoever is signed in on the page. */
    var whose = address
    /** Microsoft turned these down in some places, and Harpy has to manage without. */
    var givesHeaders = true
    val long get() = "long-$renewals"
    private var short = ""
    private var renewals = 0
    private var next = 0
    private var challenge = ""
    private val uploads = mutableMapOf<String, Pair<String, ByteArray>>()

    fun add(mail: MailMessage, body: MailBody = MailBody("Text of ${mail.subject}"), folder: String = if (mail.folder == MailFolder.SENT) "sentitems" else "inbox") = Kept(
        "id/${next++}==", folder, "<${mail.messageId}>", mail.subject, mail.fromName to mail.fromAddress, mail.recipients, listOf(mail.replyTo).filter { it.isNotEmpty() }, mail.date, mail.seen,
        body.html ?: body.text, body.html != null,
        buildMap {
            if (mail.answers.isNotEmpty()) { put("String 0x1039", mail.answers.split(' ').joinToString(" ") { "<$it>" }); put("String 0x1042", "<${mail.answers.substringAfterLast(' ')}>") }
            if (mail.bulk) put("String 0x1045", "<https://example.com/stop>")
        },
        body.attachments.map { File("file/${next++}=", it.name, it.type, ByteArray(it.bytes.toInt())) },
    ).also { mails += it }

    fun move(messageId: String, folder: String) = mails.replaceAll { if (it.messageId == "<$messageId>") it.copy(folder = folder) else it }
    fun mail(messageId: String) = mails.single { it.messageId == "<$messageId>" }
    fun signOutEveryone() { renewals++; short = "" }
    /** An hour goes by. */
    fun expire() { short = "" }

    /** What the harpist's browser would bring back after they said yes on [page]. */
    fun sayYes(page: String): String {
        val query = query(page)
        check(page.startsWith("$DOOR/authorize?") && query["client_id"] == ID && query["response_type"] == "code" && query["code_challenge_method"] == "S256")
        challenge = query.getValue("code_challenge")
        return "${query.getValue("redirect_uri")}?code=the-code&state=${query.getValue("state")}"
    }

    override fun ask(method: String, address: String, headers: Map<String, String>, body: ByteArray?): Reply = synchronized(this) {
        val path = address.substringBefore('?').removePrefix(HOME).removePrefix(DOOR)
        asked += "$method $path"
        before("$method $path")?.let { return it }
        when {
            address == "$DOOR/token" -> token(query("?" + String(body!!)))
            address.startsWith("$UPLOAD/") -> upload(address, headers, body!!)
            address.startsWith("$HOME/") -> {
                check(headers["Prefer"] == "IdType=\"ImmutableId\"")
                if (short.isEmpty() || headers["Authorization"] != "Bearer $short") refuse(401, "InvalidAuthenticationToken", "Lifetime validation failed, the token is expired.")
                else graph(method, path, query(address), headers, body)
            }
            else -> error("Harpy asked a stranger: $address")
        }
    }

    override fun fetch(address: String, headers: Map<String, String>, out: OutputStream): Reply {
        val reply = ask("GET", address, headers, null)
        if (reply.good) out.write(reply.text.toByteArray(Charsets.ISO_8859_1))
        return reply
    }

    private fun query(address: String) = address.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    private fun token(fields: Map<String, String>): Reply {
        check(fields["client_id"] == ID && "offline_access" in fields.getValue("scope")) { fields }
        val right = when (fields["grant_type"]) {
            "authorization_code" -> fields["code"] == "the-code" && fields["redirect_uri"] == MicrosoftApp.RETURN &&
                Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(fields.getValue("code_verifier").toByteArray())) == challenge
            "refresh_token" -> fields["refresh_token"] == long
            else -> error(fields)
        }
        if (!right) return Reply(400, """{"error":"invalid_grant","error_description":"AADSTS70000: The provided value is not valid.\r\nTrace ID: 1 Correlation ID: 2","error_codes":[70000]}""")
        renewals++
        short = "short-$renewals"
        return Reply(200, """{"token_type":"Bearer","scope":"Mail.ReadWrite","expires_in":3600,"access_token":"$short","refresh_token":"$long"}""")
    }

    private fun refuse(code: Int, name: String, words: String) = Reply(code, buildJsonObject { put("error", buildJsonObject { put("code", name); put("message", words) }) }.toString())
    private val missing = refuse(404, "ErrorItemNotFound", "The specified object was not found in the store.")
    private fun says(build: JsonObjectBuilder.() -> Unit) = Reply(200, buildJsonObject(build).toString())

    private fun graph(method: String, path: String, query: Map<String, String>, headers: Map<String, String>, body: ByteArray?): Reply {
        val parts = path.trim('/').split('/').map { URLDecoder.decode(it, "UTF-8") }
        fun json() = Json.parseToJsonElement(String(body!!)).jsonObject.also { check(headers["Content-Type"] == "application/json") }
        return when {
            path == "/\$batch" -> batch(json(), headers)
            path == "/me" -> says { put("displayName", "Willow Harp"); put("mail", null as String?); put("userPrincipalName", whose) }
            parts.size == 3 && parts[1] == "mailFolders" -> says { put("id", "folder-${parts[2]}") }
            parts[1] == "mailFolders" && parts.last() == "messages" -> list(parts[2], path, query)
            parts == listOf("me", "messages") -> if (method == "GET") list(null, path, query) else draft(body!!, headers)
            parts[1] == "messages" -> {
                val mail = mails.firstOrNull { it.id == parts[2] } ?: return missing
                val rest = parts.drop(3)
                when {
                    rest.isEmpty() && method == "GET" -> Reply(200, describe(mail, query).toString())
                    rest.isEmpty() && method == "PATCH" -> { mails[mails.indexOf(mail)] = mail.copy(seen = json().getValue("isRead").jsonPrimitive.boolean); Reply(200, "{}") }
                    rest.isEmpty() && method == "DELETE" -> { check(mail.folder == "drafts") { "Harpy never deletes email" }; mails -= mail; Reply(204, "") }
                    rest == listOf("send") -> send(mail, body!!)
                    rest == listOf("attachments") && method == "GET" -> files(mail, query)
                    rest == listOf("attachments") -> attach(mail, json())
                    rest == listOf("attachments", "createUploadSession") -> startUpload(mail, json())
                    rest.size == 3 && rest[2] == "\$value" -> mail.files.firstOrNull { it.id == rest[1] }?.let { Reply(200, String(it.bytes, Charsets.ISO_8859_1)) } ?: missing
                    else -> error("$method $path")
                }
            }
            else -> error("$method $path")
        }
    }

    private fun batch(question: JsonObject, headers: Map<String, String>): Reply {
        val asks = question.getValue("requests").jsonArray.map { it.jsonObject }
        check(asks.size in 1..4) { "Outlook answers four at a time" }
        val answers = asks.map { ask ->
            fun text(name: String) = ask.getValue(name).jsonPrimitive.content
            val inside = ask["body"]
            val reply = before("BATCHED ${text("method")} ${text("url").substringBefore('?')}")
                ?: graph(text("method"), text("url").substringBefore('?'), query(text("url")), (ask["headers"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }).orEmpty() + ("Prefer" to headers.getValue("Prefer")), inside?.toString()?.toByteArray())
            buildJsonObject {
                put("id", text("id")); put("status", reply.code)
                put("headers", buildJsonObject { if (reply.wait > 0) put("Retry-After", "${reply.wait}") })
                if (reply.text.isNotEmpty()) put("body", Json.parseToJsonElement(reply.text))
            }
        }
        // Microsoft answers in any order.
        return says { put("responses", JsonArray(answers.reversed())) }
    }

    private fun list(folder: String?, path: String, query: Map<String, String>): Reply {
        val known = setOf("\$filter", "\$search", "\$orderby", "\$top", "\$select", "\$expand", "\$skip")
        check(query.keys.all { it in known }) { query }
        check(query["\$orderby"] in setOf(null, "receivedDateTime desc"))
        check("\$search" !in query || "\$filter" !in query && "\$orderby" !in query) { "Microsoft can't search and filter or sort at once" }
        if ("\$expand" in query && !givesHeaders) return refuse(400, "ErrorInvalidRequest", "The request is invalid.")
        val filter = query["\$filter"]?.let { Regex("internetMessageId eq '(.*)'").matchEntire(it)!!.groupValues[1].replace("''", "'") }
        val search = query["\$search"]?.let { Regex("\"participants:(.*)\"").matchEntire(it)!!.groupValues[1] }
        val found = mails.filter { folder == null || it.folder == folder }.filter { filter == null || it.messageId == filter }
            .filter { search == null || it.from.second == search || search in it.to }.sortedByDescending { it.date }
        val skip = query["\$skip"]?.toInt() ?: 0
        val top = query["\$top"]?.toInt()?.also { check(it in 1..1000) } ?: 10
        return says {
            put("value", JsonArray(found.drop(skip).take(top).map { describe(it, query) }))
            if (found.size > skip + top) put("@odata.nextLink", "$HOME$path?" + (query - "\$skip").entries.joinToString("&") { "${it.key}=${escaped(it.value)}" } + "&\$skip=${skip + top}")
        }
    }

    private fun describe(mail: Kept, query: Map<String, String>): JsonObject {
        fun person(name: String, address: String) = buildJsonObject { put("emailAddress", buildJsonObject { put("name", name); put("address", address) }) }
        val date = Instant.ofEpochMilli(mail.date / 1000 * 1000).toString()
        val everything = buildJsonObject {
            put("id", mail.id); put("internetMessageId", mail.messageId.ifEmpty { null }); put("subject", mail.subject); put("from", person(mail.from.first, mail.from.second))
            put("toRecipients", JsonArray(mail.to.map { person(it, it) })); put("ccRecipients", JsonArray(emptyList())); put("replyTo", JsonArray(mail.replyTo.map { person("", it) }))
            put("receivedDateTime", date); put("sentDateTime", date); put("isRead", mail.seen); put("isDraft", mail.folder == "drafts")
            put("hasAttachments", mail.files.any { !it.inline }); put("parentFolderId", "folder-${mail.folder}")
            put("body", buildJsonObject { put("contentType", if (mail.html) "html" else "text"); put("content", mail.body) })
        }
        val wanted = query.getValue("\$select").split(',')
        check(wanted.all { it in everything }) { wanted }
        val more = query["\$expand"]?.let { expand ->
            val names = Regex("id eq '([^']*)'").findAll(expand).map { it.groupValues[1] }.toList()
            check(expand == "singleValueExtendedProperties(\$filter=" + names.joinToString(" or ") { "id eq '$it'" } + ")") { expand }
            mail.headers.filterKeys { it in names }.map { (id, value) -> buildJsonObject { put("id", id); put("value", value) } }
        }.orEmpty()
        return JsonObject(everything.filterKeys { it in wanted } + ("@odata.etag" to JsonPrimitive("W/\"1\"")) + if (more.isEmpty()) emptyMap() else mapOf("singleValueExtendedProperties" to JsonArray(more)))
    }

    private fun files(mail: Kept, query: Map<String, String>): Reply {
        check(query["\$select"] == "id,name,contentType,size,isInline")
        return says { put("value", JsonArray(mail.files.map { file -> buildJsonObject { put("@odata.type", "#microsoft.graph.${file.kind}"); put("id", file.id); put("name", file.name); put("contentType", file.type.ifEmpty { null }); put("size", file.bytes.size); put("isInline", file.inline) } })) }
    }

    private fun draft(body: ByteArray, headers: Map<String, String>): Reply {
        check(headers["Content-Type"] == "text/plain")
        val mime = MimeMessage(Session.getInstance(Properties()), Base64.getDecoder().decode(body).inputStream())
        val from = mime.from.single() as InternetAddress
        val made = Kept(
            "id/${next++}==", "drafts", mime.messageID, mime.subject.orEmpty(), from.personal.orEmpty() to from.address, mime.getRecipients(Message.RecipientType.TO).map { (it as InternetAddress).address }, date = System.currentTimeMillis(), seen = true,
            body = mime.content as String, headers = buildMap { mime.getHeader("References", " ")?.let { put("String 0x1039", it) }; mime.getHeader("In-Reply-To", " ")?.let { put("String 0x1042", it) } },
        )
        mails += made
        return Reply(201, describe(made, mapOf("\$select" to "id,internetMessageId,isDraft")).toString())
    }

    private fun attach(mail: Kept, file: JsonObject): Reply {
        fun text(name: String) = file.getValue(name).jsonPrimitive.content
        check(text("@odata.type") == "#microsoft.graph.fileAttachment")
        val bytes = Base64.getDecoder().decode(text("contentBytes"))
        check(bytes.size < 3_000_000) { "Too big to go in one piece" }
        mails[mails.indexOf(mail)] = mail.copy(files = mail.files + File("file/${next++}=", text("name"), text("contentType"), bytes))
        return Reply(201, "{}")
    }

    private fun startUpload(mail: Kept, about: JsonObject): Reply {
        val item = about.getValue("AttachmentItem").jsonObject
        check(item.getValue("attachmentType").jsonPrimitive.content == "file")
        val place = "$UPLOAD/${next++}"
        uploads[place] = mail.id to ByteArray(0)
        names[place] = item.getValue("name").jsonPrimitive.content to item.getValue("size").jsonPrimitive.int
        return Reply(201, """{"uploadUrl":"$place","nextExpectedRanges":["0-"]}""")
    }

    private val names = mutableMapOf<String, Pair<String, Int>>()

    private fun upload(place: String, headers: Map<String, String>, piece: ByteArray): Reply {
        check("Authorization" !in headers) { "The mailbox's key went to another address" }
        val (id, before) = uploads.getValue(place)
        val (name, size) = names.getValue(place)
        check(headers["Content-Range"] == "bytes ${before.size}-${before.size + piece.size - 1}/$size" && piece.size < 4_000_000) { headers }
        val now = before + piece
        uploads[place] = id to now
        if (now.size < size) return Reply(200, """{"nextExpectedRanges":["${now.size}-"]}""")
        val mail = mails.single { it.id == id }
        mails[mails.indexOf(mail)] = mail.copy(files = mail.files + File("file/${next++}=", name, "application/pdf", now))
        return Reply(201, "")
    }

    private fun send(mail: Kept, body: ByteArray): Reply {
        check(body.isEmpty())
        if (mail.folder != "drafts") return refuse(403, "ErrorAccessDenied", "The message has already been sent.")
        if (mail.to.any { "nobody" in it }) return refuse(400, "ErrorInvalidRecipients", "At least one recipient isn't valid.")
        mails[mails.indexOf(mail)] = mail.copy(folder = "sentitems", date = System.currentTimeMillis())
        return Reply(202, "")
    }

    companion object {
        const val ID = "11111111-2222-3333-4444-555555555555"
        private const val DOOR = "https://door.example/common/oauth2/v2.0"
        private const val HOME = "https://graph.example/v1.0"
        private const val UPLOAD = "https://upload.example/place"

        /** The connection drops before an answer comes. */
        fun dropped(): Nothing = throw IOException("Connection reset")
    }
}
