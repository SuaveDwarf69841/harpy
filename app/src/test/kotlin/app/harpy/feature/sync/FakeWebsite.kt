package app.harpy.feature.sync

import app.harpy.feature.email.Web
import java.io.IOException
import java.io.OutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** web/server/worker.js in memory, with a connection that can drop at any moment. */
class FakeWebsite : Web() {
    class Business(val pass: String) {
        var seq = 0L
        val records = linkedMapOf<String, Pair<Long, String?>>()
        val files = mutableMapOf<String, MutableMap<Int, ByteArray>>()
        val parts = mutableMapOf<String, Int>()
    }

    val host = "harpy.example.workers.dev"
    val code = "HARPYSYNCTESTCDE23456789"
    internal val keys = SyncKeys(code)
    val businesses = mutableMapOf<String, Business>()
    val business get() = businesses.getValue(keys.business)

    /** Given what is being asked, and whether the website has already done it. True loses the connection. */
    var drops: (op: String, done: Boolean) -> Boolean = { _, _ -> false }
    /** Runs just before something is asked, like another device getting in first. */
    var before: (op: String) -> Unit = {}
    val asked = mutableListOf<String>()
    var page = 3_000

    /** What pressing "Set up sync" on the website does. */
    fun setUp() = apply { businesses.getOrPut(keys.business) { Business("Bearer ${keys.token}") } }

    override fun ask(method: String, address: String, headers: Map<String, String>, body: ByteArray?): Reply {
        val (code, answer) = answer(method, address, headers, body)
        return Reply(code, String(answer))
    }

    override fun fetch(address: String, headers: Map<String, String>, out: OutputStream): Reply {
        val (code, answer) = answer("GET", address, headers, null)
        if (code == 200) out.write(answer)
        return Reply(code, if (code == 200) "" else String(answer))
    }

    private fun answer(method: String, address: String, headers: Map<String, String>, body: ByteArray?): Pair<Int, ByteArray> {
        val (host, path) = address.removePrefix("https://").split("/api/", limit = 2)
        if (host != this.host) throw IOException("No such host")
        val steps = path.substringBefore('?').split('/')
        val op = steps.getOrElse(1) { "hello" }
        before(op)
        return synchronized(this) {
            asked += op
            if (drops(op, false)) throw IOException("Dropped before $op")
            val answer = if (op == "hello") 200 to """{"harpy":1}""".toByteArray() else work("$method $op", steps, headers, address.substringAfter("of=", ""), body)
            if (drops(op, true)) throw IOException("Dropped after $op")
            answer
        }
    }

    private fun work(op: String, steps: List<String>, headers: Map<String, String>, of: String, body: ByteArray?): Pair<Int, ByteArray> {
        fun no(error: String, code: Int) = code to """{"error":"$error"}""".toByteArray()
        fun say(vararg values: Pair<String, kotlinx.serialization.json.JsonElement>) = 200 to JsonObject(mapOf(*values)).toString().toByteArray()
        val here = businesses[steps[0]] ?: return no("unknown", 404)
        if (headers["Authorization"] != here.pass) return no("code", 403)
        fun given() = Json.parseToJsonElement(String(body!!)).jsonObject
        when (op) {
            "POST pull" -> {
                val since = given().getValue("since").jsonPrimitive.long
                val new = here.records.entries.filter { it.value.first > since }.sortedBy { it.value.first }
                val shown = new.take(page)
                return say(
                    "seq" to JsonPrimitive(if (new.size > page) shown.last().value.first else here.seq), "more" to JsonPrimitive(new.size > page),
                    "recs" to JsonArray(shown.map { JsonObject(mapOf("id" to JsonPrimitive(it.key), "x" to JsonPrimitive(it.value.second))) }),
                )
            }
            "POST push" -> {
                val (since, changes) = given().run { getValue("since").jsonPrimitive.long to getValue("changes").jsonArray }
                if (since != here.seq) return no("behind", 409)
                changes.forEach { change -> here.records[change.jsonObject.getValue("id").jsonPrimitive.content] = ++here.seq to change.jsonObject.getValue("x").jsonPrimitive.contentOrNull }
                return say("seq" to JsonPrimitive(here.seq))
            }
            "POST files" -> return say("files" to JsonArray(here.files.filter { it.value.size == here.parts[it.key] }.map { (id, parts) -> JsonObject(mapOf("id" to JsonPrimitive(id), "bytes" to JsonPrimitive(parts.values.sumOf { it.size }))) }))
            "PUT file" -> { here.files.getOrPut(steps[2], ::mutableMapOf)[steps[3].toInt()] = body!!; here.parts[steps[2]] = of.toInt(); return say() }
            "GET file" -> return here.files[steps[2]]?.get(steps[3].toInt())?.let { 200 to it } ?: no("missing", 404)
            "POST close" -> { businesses -= steps[0]; return say() }
        }
        return no("unknown", 404)
    }

    /** Every record it holds, opened with the code. */
    internal fun records(): Map<String, Record> = business.records.mapNotNull { (id, its) -> its.second?.let { id to keys.openRecord(id, it) } }.toMap()

    /** Saves something as another device would. */
    internal fun save(vararg changes: Pair<String, Record?>) = synchronized(this) {
        for ((id, record) in changes) business.records[id] = ++business.seq to record?.let { keys.sealRecord(id, it) }
    }
}

/** A browser with the website open. It follows web/site/js/sync.js. */
internal class FakeBrowser(private val website: FakeWebsite, private val shape: Shape) {
    private val server = SyncServer(website, website.host, website.keys)
    private val merge = Merge(shape)
    private var seq = 0L
    private var base = mapOf<String, Record>()
    var local = mapOf<String, Record>()

    fun sync(): Boolean {
        try {
            while (true) {
                val incoming = linkedMapOf<String, Record?>()
                var read = seq
                do {
                    val page = server.pull(read)
                    page.records.forEach { (id, x) -> incoming[id] = x?.let { website.keys.openRecord(id, it) } }
                    read = page.seq
                } while (page.more)
                // Only once everything is in, or a dropped connection would skip some.
                val merged = merge.merge(base, local, incoming)
                check(merged.unplaced.isEmpty())
                local = merged.target
                base = base.toMutableMap().also { b -> incoming.forEach { (id, r) -> if (r == null) b -= id else b[id] = r } }
                seq = read
                val changes = local.filter { (id, r) -> base[id]?.let { merge.same(it, r) } != true }.toList() + (base.keys - local.keys).map { it to null }
                if (changes.isEmpty()) return true
                try {
                    seq = server.push(seq, changes)
                    base = local
                    return true
                } catch (_: Behind) { }
            }
        } catch (_: SyncFailed) {
            return false
        }
    }

    fun put(record: Record, id: String = newId()): String = id.also { local = local + (id to record) }
    fun edit(id: String, column: String, value: Any?) = put(local.getValue(id).let { it.copy(r = it.r + (column to when (value) { null -> JsonNull; is Int -> JsonPrimitive(value); else -> JsonPrimitive("$value") })) }, id)

    /** False if something still needs it, as in web/site/js/store.js. */
    fun remove(id: String): Boolean {
        val before = local
        if (!take(id)) { local = before; return false }
        return true
    }

    private fun take(id: String): Boolean {
        for ((other, record) in local) for ((column, link) in shape.tables.getValue(record.t).links) {
            if (record[column] != id || other !in local) continue
            if (link.gone == "RESTRICT") return false
            if (link.gone == "CASCADE") { if (!take(other)) return false } else local = local + (other to local.getValue(other).let { it.copy(r = it.r + (column to JsonNull)) })
        }
        local = local - id
        return true
    }

    fun find(table: String): List<Pair<String, Record>> = local.filterValues { it.t == table }.toList()
}
