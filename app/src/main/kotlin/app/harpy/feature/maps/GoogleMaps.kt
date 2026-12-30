package app.harpy.feature.maps

import app.harpy.feature.email.Web
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.net.ssl.SSLException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/*
 * Asks Google Maps for places, addresses and drives, with a key that the harpist makes at Google.
 * web/site/js/maps.js asks the same way. Everything waits for the network, so it is only used off
 * the main thread, and everything can throw MapsTrouble.
 */

/** The parts of Google Maps that Harpy uses. Google switches on each one by itself. */
enum class MapsPart(val label: String, service: String) {
    PLACES("Places API (New)", "places.googleapis.com"),
    ADDRESSES("Geocoding API", "geocoding-backend.googleapis.com"),
    DRIVES("Routes API", "routes.googleapis.com");

    /** Google's page with the button that switches it on. */
    val page = "https://console.cloud.google.com/apis/library/$service"
}

/** Google's own pages about the harpist's key, checked in December 2026. */
object MapsPages {
    /** Makes a key that works straight away, for trying things out. */
    const val DEMO = "https://developers.google.com/maps/demo-key"
    /** Turns the project of a demo key into one that can be kept, by adding a billing account to it. */
    const val KEEP = "https://console.cloud.google.com/google/maps-apis/discover;setup=gmpDemo?ref=https://developers.google.com/maps/"
    const val LIMITS = "https://console.cloud.google.com/project/_/google/maps-apis/quotas"
    const val KEYS = "https://console.cloud.google.com/project/_/google/maps-apis/credentials"
}

/** Why Google Maps couldn't help, in words to show. [needsKey] is for what the harpist puts right on the Google Maps screen. */
enum class MapsProblem(val text: String, val needsKey: Boolean = false) {
    OFFLINE("Harpy couldn't reach Google Maps. Check that you're online, then try again."),
    NOT_SAFE("The connection isn't private, so nothing was sent. If you're on public Wi-Fi, sign in to it first."),
    WRONG_KEY("Google didn't accept the key. Check that you copied all of it, or make a new one.", needsKey = true),
    NOT_ON("isn't switched on yet.", needsKey = true),
    NOT_ALLOWED("isn't one of the services that this key may use.", needsKey = true),
    NO_BILLING("Google wants a billing account before it lets this key be used.", needsKey = true),
    WRONG_APP("The key is limited to another app or website. On Google's page for the key, set its application restrictions to None.", needsKey = true),
    USED_UP("You've used all the look-ups that your limit at Google allows for now. Type it in yourself, or try again tomorrow."),
    NOT_FOUND("Google Maps couldn't find that address."),
    BUSY("Google Maps had a problem. Try again in a few minutes."),
}

class MapsTrouble(val problem: MapsProblem, val part: MapsPart, cause: Throwable? = null) : Exception(problem.name, cause) {
    /** Whether the other parts may work all the same. */
    val onlyPart: Boolean get() = problem == MapsProblem.NOT_ON || problem == MapsProblem.NOT_ALLOWED
    val text: String get() = if (onlyPart) "${part.label} ${problem.text}" else problem.text

    /** Google's page for putting it right, and what to call it. */
    val page: Pair<String, String>? get() = when (problem) {
        MapsProblem.NOT_ON -> part.page to "Switch it on"
        MapsProblem.NOT_ALLOWED, MapsProblem.WRONG_APP -> MapsPages.KEYS to "Open your keys"
        MapsProblem.NO_BILLING -> MapsPages.KEEP to "Add a billing account"
        else -> null
    }
}

/** A place that matches what was typed. [area] says where it is. [named] is false for a plain address or a suburb, which has no name of its own. */
@Serializable
data class FoundPlace(val id: String, val name: String, val area: String, val named: Boolean)

/** Somewhere to look near. Google doesn't let these be kept, so it only ever stays in memory. */
data class Spot(val latitude: Double, val longitude: Double)

/** One end of a drive: a [place] that was chosen on Google Maps, or else an [address] to look for. */
data class Stop(val address: String, val place: String = "")

/**
 * How long and how far it is to drive one way. [traffic] says whether Google allowed for it. The start or the end is
 * unsure when Google only knew part of the address, and went by that.
 */
@Serializable
data class Drive(val seconds: Int, val metres: Int, val traffic: Boolean = false, val startUnsure: Boolean = false, val endUnsure: Boolean = false)

/** Google's own web services, from developers.google.com/maps, checked in December 2026. */
class GoogleMaps(private val web: Web = Web(patience = 12_000)) {
    /** Up to five places that match [typed], with the ones around [near] first. */
    fun places(key: String, typed: String, near: Spot? = null): List<FoundPlace> {
        val reply = ask(MapsPart.PLACES, key, "https://places.googleapis.com/v1/places:autocomplete") {
            put("input", typed.take(LONGEST))
            put("languageCode", LANGUAGE)
            put("regionCode", REGION)
            if (near != null) putJsonObject("locationBias") {
                putJsonObject("circle") {
                    putJsonObject("center") { put("latitude", near.latitude); put("longitude", near.longitude) }
                    put("radius", NEAR_METRES)
                }
            }
        }
        return reply.list("suggestions").mapNotNull { suggestion ->
            val place = suggestion["placePrediction"] as? JsonObject ?: return@mapNotNull null
            val words = place["structuredFormat"] as? JsonObject
            val kinds = (place["types"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            FoundPlace(
                id = place.text("placeId").ifEmpty { return@mapNotNull null },
                name = words?.inner("mainText").orEmpty().ifEmpty { place.inner("text") }.ifEmpty { return@mapNotNull null },
                area = words?.inner("secondaryText").orEmpty().withoutCountry(),
                named = "establishment" in kinds || "point_of_interest" in kinds,
            )
        }
    }

    /** The postal address of a [place] from [places]. Unlike the rest of what Google knows about a place, this may be kept. */
    fun address(key: String, place: String): String {
        val reply = ask(MapsPart.ADDRESSES, key, "$GEOCODING/places/${place.inAddress()}?languageCode=$LANGUAGE&regionCode=$REGION", fields = "formattedAddress")
        return reply.text("formattedAddress").replace(PLUS_CODE, "").withoutCountry().ifEmpty { throw MapsTrouble(MapsProblem.NOT_FOUND, MapsPart.ADDRESSES) }
    }

    /** Where an [address] is, or null if Google doesn't know it. */
    fun spot(key: String, address: String): Spot? {
        val reply = try {
            ask(MapsPart.ADDRESSES, key, "$GEOCODING/address/${address.take(LONGEST).inAddress()}?languageCode=$LANGUAGE&regionCode=$REGION", fields = "results.location")
        } catch (e: MapsTrouble) {
            if (e.problem == MapsProblem.NOT_FOUND) return null else throw e
        }
        val at = reply.list("results").firstOrNull()?.get("location") as? JsonObject ?: return null
        return Spot(at.number("latitude") ?: return null, at.number("longitude") ?: return null)
    }

    /** The usual drive for someone [leaving] then, or whatever the traffic when that is null. Null when there is no way to drive there. */
    fun drive(key: String, from: Stop, to: Stop, leaving: Instant? = null): Drive? {
        val reply = ask(MapsPart.DRIVES, key, "https://routes.googleapis.com/directions/v2:computeRoutes", fields = DRIVE_FIELDS) {
            put("origin", from.waypoint())
            put("destination", to.waypoint())
            put("travelMode", "DRIVE")
            put("routingPreference", if (leaving == null) "TRAFFIC_UNAWARE" else "TRAFFIC_AWARE_OPTIMAL")
            if (leaving != null) put("departureTime", leaving.toString())
            put("regionCode", REGION)
            put("languageCode", LANGUAGE)
            put("units", "METRIC")
        }
        val route = reply.list("routes").firstOrNull() ?: return null
        // A number of seconds with an s after it. Google leaves out a distance of 0.
        val seconds = route.text("duration").removeSuffix("s").toDoubleOrNull() ?: throw MapsTrouble(MapsProblem.BUSY, MapsPart.DRIVES)
        val ends = reply["geocodingResults"] as? JsonObject
        fun unsure(end: String) = (ends?.get(end) as? JsonObject)?.text("partialMatch") == "true"
        return Drive(
            seconds.toInt(), route.number("distanceMeters")?.toInt() ?: 0, startUnsure = unsure("origin"), endUnsure = unsure("destination"),
            traffic = leaving != null && (reply["fallbackInfo"] as? JsonObject)?.text("routingMode") != "FALLBACK_TRAFFIC_UNAWARE",
        )
    }

    /** What doesn't work with this key, trying each part once. Nothing at all is good news. */
    fun check(key: String): List<MapsTrouble> {
        val tries = listOf({ places(key, "Perth Concert Hall") }, { spot(key, "Perth WA") }, { drive(key, Stop("Perth WA"), Stop("Fremantle WA"), Instant.now().plus(1, ChronoUnit.DAYS)) })
        val found = mutableListOf<MapsTrouble>()
        for (attempt in tries) {
            val trouble = try { attempt(); null } catch (e: MapsTrouble) { e }
            if (trouble != null) found += trouble
            // Anything else would go wrong for the other parts too.
            if (trouble != null && !trouble.onlyPart) return listOf(trouble)
        }
        return found
    }

    @Volatile private var known: Pair<String, Spot?>? = null

    /** Where to look first for places: around [start]. It is found once, and does without when that doesn't work. */
    fun near(key: String, start: String): Spot? {
        if (start.isEmpty()) return null
        known?.let { (address, spot) -> if (address == start) return spot }
        return try { spot(key, start).also { known = start to it } } catch (_: MapsTrouble) { null }
    }

    private fun ask(part: MapsPart, key: String, address: String, fields: String = "", body: (JsonObjectBuilder.() -> Unit)? = null): JsonObject {
        // Whatever else was pasted by mistake can't be sent at all.
        if (key.isEmpty() || key.any { it !in '!'..'~' }) throw MapsTrouble(MapsProblem.WRONG_KEY, part)
        val headers = buildMap {
            put("X-Goog-Api-Key", key)
            if (fields.isNotEmpty()) put("X-Goog-FieldMask", fields)
            if (body != null) put("Content-Type", "application/json")
        }
        val reply = try {
            web.ask(if (body == null) "GET" else "POST", address, headers, body?.let { buildJsonObject(it).toString().toByteArray() })
        } catch (e: SSLException) {
            throw MapsTrouble(MapsProblem.NOT_SAFE, part, e)
        } catch (e: IOException) {
            throw MapsTrouble(MapsProblem.OFFLINE, part, e)
        }
        val said = try { Json.parseToJsonElement(reply.text) as? JsonObject } catch (_: RuntimeException) { null }
        if (reply.good) return said ?: throw MapsTrouble(MapsProblem.BUSY, part)
        throw MapsTrouble(problem(reply.code, (said?.get("error") as? JsonObject)?.list("details").orEmpty().map { it.text("reason") }.firstOrNull { it.isNotEmpty() }.orEmpty()), part)
    }

    /** Google's own names for what is wrong with a key, from its list of error reasons. */
    private fun problem(code: Int, reason: String): MapsProblem = when (reason) {
        "API_KEY_INVALID", "CONSUMER_INVALID", "CONSUMER_SUSPENDED" -> MapsProblem.WRONG_KEY
        "SERVICE_DISABLED" -> MapsProblem.NOT_ON
        "API_KEY_SERVICE_BLOCKED", "ACCESS_DENIED" -> MapsProblem.NOT_ALLOWED
        "BILLING_DISABLED" -> MapsProblem.NO_BILLING
        "API_KEY_HTTP_REFERRER_BLOCKED", "API_KEY_IP_ADDRESS_BLOCKED", "API_KEY_ANDROID_APP_BLOCKED", "API_KEY_IOS_APP_BLOCKED" -> MapsProblem.WRONG_APP
        "RATE_LIMIT_EXCEEDED", "RESOURCE_QUOTA_EXCEEDED" -> MapsProblem.USED_UP
        else -> when (code) {
            429 -> MapsProblem.USED_UP
            401 -> MapsProblem.WRONG_KEY
            403 -> MapsProblem.NOT_ALLOWED
            400, 404 -> MapsProblem.NOT_FOUND
            else -> MapsProblem.BUSY
        }
    }

    private companion object {
        const val GEOCODING = "https://geocode.googleapis.com/v4/geocode"
        const val DRIVE_FIELDS = "routes.duration,routes.distanceMeters,fallbackInfo,geocodingResults.origin.partialMatch,geocodingResults.destination.partialMatch"
        const val LANGUAGE = "en-AU"
        const val REGION = "au"
        /** The most that Google allows. Places further away still come up, after the near ones. */
        const val NEAR_METRES = 50_000
        /** Someone may paste a whole email here by mistake. */
        const val LONGEST = 200
    }
}

private fun Stop.waypoint() = buildJsonObject { if (place.isNotEmpty()) put("placeId", place) else put("address", address) }

/** Somewhere without a street address, such as a paddock, gets a code that means nothing to people: "XH2M+8C Caversham WA". */
private val PLUS_CODE = Regex("^[2-9CFGHJMPQRVWX]{4,8}\\+[2-9CFGHJMPQRVWX]{2,3},? ")

/** Everybody Harpy writes to knows which country it is. */
private fun String.withoutCountry() = removeSuffix("Australia").trimEnd(' ', ',')

private fun String.inAddress(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")
private fun JsonObject.text(name: String): String = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.number(name: String): Double? = (get(name) as? JsonPrimitive)?.doubleOrNull
/** Google puts the words of a suggestion one level down, beside which letters match. */
private fun JsonObject.inner(name: String): String = (get(name) as? JsonObject)?.text("text").orEmpty()
private fun JsonObject.list(name: String): List<JsonObject> = (get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
