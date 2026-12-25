package app.harpy.feature.sync

import app.harpy.feature.email.Web
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.net.ssl.SSLException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** Why syncing isn't working, in words to show. One that [stops] won't get better by trying again. */
enum class SyncTrouble(val text: String, val stops: Boolean = false) {
    OFFLINE("No connection to the website. Your changes are kept here, and go when there is one."),
    NOT_SAFE("The connection isn't private, so nothing was sent. If you're on public Wi-Fi, sign in to it first."),
    NOT_HARPY("That address isn't a Harpy website. Check it and try again."),
    CODE("That sync code isn't right for this website. Check it and try again.", stops = true),
    GONE("Syncing was stopped from another device, and the online copy was removed. Everything is still on this phone.", stops = true),
    SPACE("The online space is full."),
    SERVER("The website had a problem. Harpy will try again soon."),
    BROKEN("Harpy couldn't put the website's changes together with yours, so nothing on this phone was changed. Look for an update to Harpy."),
}

internal class SyncFailed(val trouble: SyncTrouble, cause: Exception? = null) : Exception(trouble.name, cause)

/** Another device got in first. Read what it sent, then try again. */
internal class Behind : Exception()

/** The website's part of the work, in web/server/worker.js. Everything it is given is sealed first. */
internal class SyncServer(private val web: Web, private val host: String, private val keys: SyncKeys) {
    class Page(val seq: Long, val more: Boolean, val records: Map<String, String?>)

    private val pass = mapOf("Authorization" to "Bearer ${keys.token}")

    /** Throws [SyncFailed] unless there is a Harpy website at [host]. */
    fun checkAddress() {
        val reply = asking { web.ask("GET", "https://$host/api/hello") }
        val harpy = try { (Json.parseToJsonElement(reply.text) as? JsonObject)?.get("harpy") != null } catch (_: RuntimeException) { false }
        if (!reply.good || !harpy) throw SyncFailed(SyncTrouble.NOT_HARPY)
    }

    /** Everything that changed after [since], up to a few thousand records at a time. */
    fun pull(since: Long): Page = ask("pull", JsonObject(mapOf("since" to JsonPrimitive(since)))).let { reply ->
        Page(
            reply.getValue("seq").jsonPrimitive.long, reply["more"]?.jsonPrimitive?.booleanOrNull == true,
            reply.getValue("recs").jsonArray.associate { it.jsonObject.run { getValue("id").jsonPrimitive.content to getValue("x").jsonPrimitive.contentOrNull } },
        )
    }

    /** Sends [changes], all or nothing, and returns how far the server has got. Throws [Behind] if there is something to read first. */
    fun push(since: Long, changes: List<Pair<String, Record?>>): Long {
        val sealed = changes.map { (id, record) -> JsonObject(mapOf("id" to JsonPrimitive(id), "x" to (record?.let { JsonPrimitive(keys.sealRecord(id, it)) } ?: JsonNull))) }
        return ask("push", JsonObject(mapOf("since" to JsonPrimitive(since), "changes" to JsonArray(sealed)))).getValue("seq").jsonPrimitive.long
    }

    /** The files it has, and how big each is as it was sent. */
    fun files(): Map<String, Long> = ask("files", JsonObject(emptyMap())).getValue("files").jsonArray.associate { it.jsonObject.run { getValue("id").jsonPrimitive.content to getValue("bytes").jsonPrimitive.long } }

    fun putPart(id: String, part: Int, of: Int, data: ByteArray) {
        val reply = asking { web.ask("PUT", "$address/file/$id/$part?of=$of", pass, keys.sealPart(id, part, of, data)) }
        if (!reply.good) fail(reply)
    }

    /** Throws [Unreadable] for something that wasn't sealed with this code. */
    fun getPart(id: String, part: Int, of: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val reply = asking { web.fetch("$address/file/$id/$part", pass, out) }
        if (!reply.good) fail(reply)
        return keys.openPart(id, part, of, out.toByteArray())
    }

    /** Removes the online copy, for every device. */
    fun close() { ask("close", JsonObject(emptyMap())) }

    private val address = "https://$host/api/${keys.business}"

    private fun ask(op: String, body: JsonObject): JsonObject {
        val reply = asking { web.ask("POST", "$address/$op", pass + ("Content-Type" to "application/json"), body.toString().toByteArray()) }
        if (!reply.good) fail(reply)
        return try { Json.parseToJsonElement(reply.text).jsonObject } catch (e: RuntimeException) { throw SyncFailed(SyncTrouble.SERVER, e) }
    }

    private fun fail(reply: Web.Reply): Nothing {
        val error = try { Json.parseToJsonElement(reply.text).jsonObject["error"]?.jsonPrimitive?.contentOrNull } catch (_: RuntimeException) { null }
        if (error == "behind") throw Behind()
        throw SyncFailed(when (error) { "code" -> SyncTrouble.CODE; "unknown" -> SyncTrouble.GONE; "space" -> SyncTrouble.SPACE; else -> SyncTrouble.SERVER })
    }

    private fun asking(work: () -> Web.Reply): Web.Reply = try {
        work()
    } catch (e: SSLException) {
        throw SyncFailed(SyncTrouble.NOT_SAFE, e)
    } catch (e: IOException) {
        throw SyncFailed(SyncTrouble.OFFLINE, e)
    }

    companion object {
        /** Files go in parts of this many bytes. The same as PART in web/site/js/sync.js. */
        const val PART = 2_000_000
        /** The server takes no more than this many parts of one file. */
        const val MOST_PARTS = 100

        fun partsOf(bytes: Long): Int = maxOf(1, ((bytes + PART - 1) / PART).toInt())
        /** From the size of the sealed parts together. */
        fun partsOfSealed(bytes: Long): Int = maxOf(1, ((bytes + PART + SyncKeys.ADDED - 1) / (PART + SyncKeys.ADDED)).toInt())
    }
}
