package app.harpy.feature.gigs

import app.harpy.feature.email.Web
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/*
 * Reads ticket sales from Humanitix, and the numbers on a post from Instagram, with keys that the
 * harpist makes on those websites. It only ever reads. Everything waits for the network, so it is
 * only used off the main thread, and everything can throw OnlineTrouble.
 */

/** Why a website couldn't be read, in words to show. */
enum class OnlineProblem(val text: String, val needsKey: Boolean = false) {
    OFFLINE("Harpy couldn't reach it. Check that you're online, then try again."),
    NOT_SAFE("The connection isn't private, so nothing was sent. If you're on public Wi-Fi, sign in to it first."),
    WRONG_KEY("It didn't accept the key. Check that you copied all of it, or make a new one.", needsKey = true),
    NOT_ALLOWED("The key isn't allowed to read this. Make a new one, and check what it can read.", needsKey = true),
    GONE("It isn't there any more. Choose it again."),
    BUSY("It had a problem. Try again in a few minutes."),
    NOT_KEPT("This phone couldn't store the key safely, so Harpy didn't keep it."),
}

/** [detail] is the website's own explanation, when it gave one. It never has the key in it. */
class OnlineTrouble(val problem: OnlineProblem, val detail: String = "", cause: Throwable? = null) : Exception(problem.name, cause)

/** An event on Humanitix. [day] is null when it has no date there yet. */
data class TicketedEvent(val id: String, val name: String, val day: Long?, val link: String, val capacity: Int)

/** [takenCents] is what comes to the harpist: after discounts, refunds and any fees they cover, and without the fees that buyers pay. */
data class Sales(val sold: Int, val takenCents: Long, val checkedIn: Int)

/** Humanitix's public API, from developer.humanitix.com, checked in December 2026. */
class Humanitix(private val web: Web = Web(), private val home: String = "https://api.humanitix.com/v1") {
    /** The harpist's latest events, the newest first. */
    fun events(key: String): List<TicketedEvent> = ask(key, "/events?page=1&pageSize=$PAGE").list("events").mapNotNull { event ->
        val zone = try { ZoneId.of(event.text("timezone")) } catch (_: DateTimeException) { ZoneId.systemDefault() }
        TicketedEvent(
            event.text("_id").ifEmpty { return@mapNotNull null }, event.text("name"), moment(event.text("startDate"))?.atZone(zone)?.toLocalDate()?.toEpochDay(),
            event.text("url").takeIf { webLink(it) == it }.orEmpty(), event.number("totalCapacity") ?: 0,
        )
    }

    /** Adds up the tickets. The names of the people who bought them come too, and are let go of here. */
    fun sales(key: String, event: String): Sales {
        val tickets = mutableMapOf<String, JsonObject>()
        for (page in 1..MOST_PAGES) {
            val reply = ask(key, "/events/${event.inAddress()}/tickets?page=$page&pageSize=$PAGE&status=complete")
            val some = reply.list("tickets")
            // Someone buying while this is read moves the others along a page.
            some.forEach { tickets[it.text("_id")] = it }
            if (some.size < PAGE || tickets.size >= (reply.number("total") ?: Int.MAX_VALUE)) break
        }
        val sold = tickets.values.filter { it.text("status") != "cancelled" }
        return Sales(
            // A donation is listed with the tickets, but nobody comes in on it.
            sold.count { !it.yes("isDonation") },
            sold.sumOf { it.text("netPrice").toBigDecimalOrNull() ?: BigDecimal.ZERO }.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong(),
            sold.count { (it["checkIn"] as? JsonObject)?.yes("checkedIn") == true },
        )
    }

    private fun ask(key: String, path: String): JsonObject {
        val reply = asking { web.ask("GET", home + path, mapOf("x-api-key" to key, "Accept" to "application/json")) }
        val said = json(reply.text)
        if (reply.good) return said ?: throw OnlineTrouble(OnlineProblem.BUSY)
        val code = said?.text("code").orEmpty()
        throw OnlineTrouble(
            when {
                reply.code == 401 || code == "api_key_malformed" -> OnlineProblem.WRONG_KEY
                reply.code == 403 -> OnlineProblem.NOT_ALLOWED
                reply.code == 404 -> OnlineProblem.GONE
                else -> OnlineProblem.BUSY
            },
            if (code == "scope_required") said?.text("message").orEmpty() else "",
        )
    }

    private companion object {
        const val PAGE = 100
        /** Enough for 5,000 tickets, and well within the 200 requests a minute that Humanitix allows. */
        const val MOST_PAGES = 50
    }
}

/** One of the harpist's own posts. The counts are null when they are hidden. */
data class InstagramPost(val id: String, val words: String, val link: String, val day: Long?, val likes: Int?, val comments: Int?)

/** What Instagram says about who saw a post. Null is a number it didn't give, which it doesn't for a new post. */
data class Seen(val reach: Int?, val shares: Int?)

/** Meta's "Instagram API with Instagram Login", from developers.facebook.com, checked in December 2026. */
class Instagram(private val web: Web = Web(), private val home: String = "https://graph.instagram.com") {
    /** The account that the key opens. */
    fun account(key: String): String = ask("/$VERSION/me", key, "fields" to "user_id,username").text("username").ifEmpty { throw OnlineTrouble(OnlineProblem.BUSY) }

    /** The latest posts and reels, the newest first. */
    fun posts(key: String): List<InstagramPost> {
        fun posts(fields: String) = ask("/$VERSION/me/media", key, "fields" to fields, "limit" to "$POSTS")
        val fields = "id,permalink,timestamp,like_count,comments_count"
        // Meta's own list says captions aren't for this kind of key, so Harpy can do without them.
        val reply = try { posts("$fields,caption") } catch (e: OnlineTrouble) { if (e.problem != OnlineProblem.GONE) throw e else posts(fields) }
        return reply.list("data").mapNotNull { post ->
            InstagramPost(
                post.text("id").ifEmpty { return@mapNotNull null }, post.text("caption"), post.text("permalink"),
                moment(post.text("timestamp"))?.atZone(ZoneId.systemDefault())?.toLocalDate()?.toEpochDay(), post.number("like_count"), post.number("comments_count"),
            )
        }
    }

    fun seen(key: String, post: String): Seen {
        val values = ask("/$VERSION/${post.inAddress()}/insights", key, "metric" to "reach,shares").list("data").associate { metric ->
            metric.text("name") to ((metric.list("values").firstOrNull() ?: metric["total_value"] as? JsonObject)?.number("value"))
        }
        return Seen(values["reach"], values["shares"])
    }

    /** A key lasts 60 days, and this makes it last another 60. It has to be a day old, and still work. */
    fun renew(key: String): String = ask("/refresh_access_token", key, "grant_type" to "ig_refresh_token").text("access_token").ifEmpty { throw OnlineTrouble(OnlineProblem.BUSY) }

    private fun ask(path: String, key: String, vararg with: Pair<String, String>): JsonObject {
        val address = "$home$path?" + (with.toList() + ("access_token" to key)).joinToString("&") { (name, value) -> "$name=${value.inAddress()}" }
        val reply = asking { web.ask("GET", address, mapOf("Accept" to "application/json")) }
        val said = json(reply.text)
        val error = said?.get("error") as? JsonObject
        if (reply.good && said != null && error == null) return said
        throw OnlineTrouble(
            when (error?.number("code")) {
                // Meta's numbers for a key that has run out, one that can't read this, being asked too often, and nothing by that name.
                102, 190 -> OnlineProblem.WRONG_KEY
                10, in 200..299 -> OnlineProblem.NOT_ALLOWED
                1, 2, 4, 17, 32, 613 -> OnlineProblem.BUSY
                100 -> OnlineProblem.GONE
                else -> if (reply.code == 401) OnlineProblem.WRONG_KEY else if (reply.code == 403) OnlineProblem.NOT_ALLOWED else if (reply.code == 404) OnlineProblem.GONE else OnlineProblem.BUSY
            },
        )
    }

    private companion object {
        const val VERSION = "v26.0"
        /** A gig is promoted for weeks, so its post can be a good way down. */
        const val POSTS = 60
    }
}

/** The part of a post's address that names it. The rest changes with how the link was copied. */
internal fun postName(link: String): String? = Regex("instagram\\.com/(?:[\\w.]+/)?(?:p|reel|reels|tv)/([\\w-]+)", RegexOption.IGNORE_CASE).find(link)?.groupValues?.get(1)

private fun asking(work: () -> Web.Reply): Web.Reply = try {
    work()
} catch (e: SSLException) {
    throw OnlineTrouble(OnlineProblem.NOT_SAFE, cause = e)
} catch (e: IOException) {
    throw OnlineTrouble(OnlineProblem.OFFLINE, cause = e)
}

private fun json(text: String): JsonObject? = try { Json.parseToJsonElement(text) as? JsonObject } catch (_: RuntimeException) { null }
private fun String.inAddress(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")
private fun JsonObject.value(name: String) = get(name) as? JsonPrimitive
private fun JsonObject.text(name: String): String = value(name)?.contentOrNull.orEmpty()
private fun JsonObject.yes(name: String): Boolean = value(name)?.booleanOrNull == true
private fun JsonObject.number(name: String): Int? = value(name)?.intOrNull
private fun JsonObject.list(name: String): List<JsonObject> = (get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

/** Humanitix writes "2026-01-02T10:00:00.000Z" and Instagram writes "2026-01-02T10:00:00+0000". */
private fun moment(text: String): Instant? = try {
    if (text.endsWith("Z")) Instant.parse(text) else OffsetDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss[XXX][XX]")).toInstant()
} catch (_: DateTimeException) { null }
