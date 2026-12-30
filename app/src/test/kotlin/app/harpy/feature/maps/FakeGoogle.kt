package app.harpy.feature.maps

import app.harpy.feature.email.Web
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.CountDownLatch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Answers as Google Maps does. The shapes are the ones in Google's own documentation, and the places are invented. */
class FakeGoogle : Web() {
    class Asked(val address: String, val headers: Map<String, String>, val body: JsonObject?) {
        fun text(name: String): String? = (body?.get(name) as? JsonPrimitive)?.content
    }

    val key = "Key-that-works_123"
    /** How long and far it is to anywhere. */
    var seconds = 1_975
    var metres = 31_240
    /** What else Google says beside the route. */
    var beside = ""
    /** Thrown instead of an answer, like a lost signal. */
    var lost: IOException? = null
    /** Answers wait for this, like a slow signal. */
    var hold: CountDownLatch? = null
    /** An answer to give instead of the usual one, by part of the address. */
    val instead = mutableMapOf<String, Reply>()
    val asked: MutableList<Asked> = java.util.Collections.synchronizedList(mutableListOf())
    fun asked(service: String) = asked.toList().filter { service in it.address }

    override fun ask(method: String, address: String, headers: Map<String, String>, body: ByteArray?): Reply {
        val said = body?.let { Json.parseToJsonElement(String(it)) as JsonObject }
        asked += Asked(address, headers, said)
        hold?.await()
        lost?.let { throw it }
        if (headers["X-Goog-Api-Key"] != key) return refusal(400, "API_KEY_INVALID", "API key not valid. Please pass a valid API key.")
        instead.entries.firstOrNull { it.key in address }?.let { return it.value }
        return when ("$method ${address.substringBefore('?')}".substringBefore("/v4/geocode/")) {
            "POST https://places.googleapis.com/v1/places:autocomplete" -> places(Asked(address, headers, said).text("input").orEmpty())
            "GET https://geocode.googleapis.com" -> geocode(address.substringAfter("/v4/geocode/").substringBefore('?'))
            "POST https://routes.googleapis.com/directions/v2:computeRoutes" -> Reply(200, """{"routes":[{"distanceMeters":$metres,"duration":"${seconds}s"}]$beside}""")
            else -> Reply(404, "<html>Not found</html>")
        }
    }

    private class Place(val id: String, val name: String, val area: String, val address: String, val kinds: String)

    private val places = listOf(
        Place("ChIJbarn", "Banksia Barn", "3210 Example Road, Caversham WA, Australia", "3210 Example Rd, Caversham WA 6055, Australia", "\"event_venue\",\"point_of_interest\",\"establishment\""),
        Place("ChIJhall", "Banksia Community Hall and Performing Arts Centre", "Sample Avenue, Wanneroo WA, Australia", "Sample Ave, Wanneroo WA 6065, Australia", "\"community_center\",\"establishment\",\"point_of_interest\""),
        Place("ChIJstreet", "12 Sample Street", "Fremantle WA, Australia", "12 Sample St, Fremantle WA 6160, Australia", "\"premise\",\"geocode\",\"street_address\""),
        Place("ChIJpaddock", "Banksia Paddock", "Caversham WA, Australia", "4X7Q+GH Caversham WA, Australia", "\"point_of_interest\",\"establishment\""),
    )

    private fun places(typed: String): Reply {
        val found = places.filter { typed.lowercase() in it.name.lowercase() }.joinToString(",") {
            """{"placePrediction":{"place":"places/${it.id}","placeId":"${it.id}","text":{"text":"${it.name}, ${it.area}","matches":[{"endOffset":${typed.length}}]},
                "structuredFormat":{"mainText":{"text":"${it.name}","matches":[{"endOffset":${typed.length}}]},"secondaryText":{"text":"${it.area}"}},"types":[${it.kinds}]}}"""
        }
        return Reply(200, if (found.isEmpty()) "{}" else """{"suggestions":[$found]}""")
    }

    private fun geocode(path: String): Reply = when {
        path.startsWith("places/") -> places.firstOrNull { it.id == path.removePrefix("places/") }?.let { Reply(200, """{"formattedAddress":"${it.address}"}""") }
            ?: refusal(404, "", "Requested entity was not found.")
        "nowhere" in URLDecoder.decode(path, "UTF-8") -> Reply(200, "{}")
        else -> Reply(200, """{"results":[{"location":{"latitude":-32.05,"longitude":115.75}}]}""")
    }

    companion object {
        fun refusal(code: Int, reason: String, message: String): Reply {
            val details = if (reason.isEmpty()) "" else ""","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"$reason","domain":"googleapis.com","metadata":{"service":"places.googleapis.com"}},{"@type":"type.googleapis.com/google.rpc.LocalizedMessage","locale":"en-US","message":"$message"}]"""
            return Reply(code, """{"error":{"code":$code,"message":"$message","status":"INVALID_ARGUMENT"$details}}""")
        }
    }
}
