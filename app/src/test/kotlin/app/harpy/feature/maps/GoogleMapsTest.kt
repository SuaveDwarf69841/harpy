package app.harpy.feature.maps

import app.harpy.feature.email.Web
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import javax.net.ssl.SSLException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleMapsTest {
    private val google = FakeGoogle()
    private val maps = GoogleMaps(google)
    private val home = "1 Example Street, Fremantle WA 6160"
    private val barn = Stop("3210 Example Rd, Caversham WA 6055", "ChIJbarn")
    private fun trouble(work: () -> Unit) = assertThrows(MapsTrouble::class.java) { work() }
    private fun problem(work: () -> Unit) = trouble(work).problem

    @Test fun placesThatMatchWhatWasTyped() {
        val near = maps.near(google.key, home)
        assertEquals("a slash or a space can be part of an address", "https://geocode.googleapis.com/v4/geocode/address/1%20Example%20Street%2C%20Fremantle%20WA%206160?languageCode=en-AU&regionCode=au", google.asked.single().address)
        assertEquals("only what is needed is paid for", "results.location", google.asked.single().headers["X-Goog-FieldMask"])
        maps.near(google.key, home)
        assertEquals("found once", 1, google.asked.size)

        val found = maps.places(google.key, "banksia b", near)
        assertEquals(listOf(FoundPlace("ChIJbarn", "Banksia Barn", "3210 Example Road, Caversham WA", named = true)), found)
        assertEquals(
            Json.parseToJsonElement("""{"input":"banksia b","languageCode":"en-AU","regionCode":"au","locationBias":{"circle":{"center":{"latitude":-32.05,"longitude":115.75},"radius":50000}}}"""),
            google.asked.last().body,
        )
        assertEquals("a street address has no name of its own", false, maps.places(google.key, "12 sample").single().named)
        assertTrue("nowhere to look near", "locationBias" !in google.asked.last().body!!)
        assertEquals(emptyList<FoundPlace>(), maps.places(google.key, "zzz"))
        assertNull(maps.near(google.key, "nowhere at all"))
    }

    @Test fun anAddressToKeep() {
        assertEquals("3210 Example Rd, Caversham WA 6055", maps.address(google.key, "ChIJbarn"))
        assertEquals("https://geocode.googleapis.com/v4/geocode/places/ChIJbarn?languageCode=en-AU&regionCode=au" to "formattedAddress", google.asked.last().let { it.address to it.headers["X-Goog-FieldMask"] })
        assertEquals("a code for a place without a street means nothing to people", "Caversham WA", maps.address(google.key, "ChIJpaddock"))
        assertEquals("it has closed since", MapsProblem.NOT_FOUND, problem { maps.address(google.key, "ChIJgone") })
    }

    @Test fun aDriveAtTheTimeTheyLeave() {
        assertEquals(Drive(1_975, 31_240, traffic = true), maps.drive(google.key, Stop(home), barn, Instant.parse("2027-01-30T04:45:00Z")))
        assertEquals(
            Json.parseToJsonElement(
                """{"origin":{"address":"$home"},"destination":{"placeId":"ChIJbarn"},"travelMode":"DRIVE","routingPreference":"TRAFFIC_AWARE_OPTIMAL","departureTime":"2027-01-30T04:45:00Z",
                    "regionCode":"au","languageCode":"en-AU","units":"METRIC"}""",
            ),
            google.asked.last().body,
        )
        maps.drive(google.key, Stop(home), Stop("5/12 Sample Street"))
        assertEquals("TRAFFIC_UNAWARE" to null, google.asked.last().let { it.text("routingPreference") to it.text("departureTime") })

        google.beside = ""","fallbackInfo":{"routingMode":"FALLBACK_TRAFFIC_UNAWARE","reason":"SERVER_ERROR"},"geocodingResults":{"origin":{"partialMatch":true},"destination":{}}"""
        assertEquals("Google went without", Drive(1_975, 31_240, startUnsure = true), maps.drive(google.key, Stop(home), barn, Instant.parse("2027-01-30T04:45:00Z")))
        google.instead["computeRoutes"] = Web.Reply(200, "{}")
        assertNull("an island", maps.drive(google.key, Stop(home), barn))
        google.instead["computeRoutes"] = Web.Reply(200, """{"routes":[{"duration":"0s"}]}""")
        assertEquals("next door", Drive(0, 0), maps.drive(google.key, Stop(home), barn))
    }

    @Test fun whatGoesWrongIsSaid() {
        fun said(code: Int, reason: String) = FakeGoogle.refusal(code, reason, "No.").let { google.instead["autocomplete"] = it; trouble { maps.places(google.key, "barn") } }
        assertEquals(MapsProblem.WRONG_KEY, problem { maps.places("something else", "barn") })
        val before = google.asked.size
        for (pasted in listOf("", "“Key”", "Key\nKey")) assertEquals(MapsProblem.WRONG_KEY, problem { maps.places(pasted, "barn") })
        assertEquals("what can't be a key isn't sent", before, google.asked.size)

        said(403, "SERVICE_DISABLED").let { assertEquals("Places API (New) isn't switched on yet." to "https://console.cloud.google.com/apis/library/places.googleapis.com", it.text to it.page!!.first) }
        said(403, "API_KEY_SERVICE_BLOCKED").let { assertEquals("Places API (New) isn't one of the services that this key may use." to MapsPages.KEYS, it.text to it.page!!.first) }
        assertEquals(MapsProblem.NO_BILLING, said(403, "BILLING_DISABLED").problem)
        assertEquals(MapsProblem.WRONG_APP, said(403, "API_KEY_ANDROID_APP_BLOCKED").problem)
        assertEquals(MapsProblem.USED_UP, said(429, "RATE_LIMIT_EXCEEDED").problem)
        assertEquals(MapsProblem.USED_UP, said(429, "").problem)
        assertEquals(MapsProblem.BUSY, said(503, "").problem)
        google.instead["autocomplete"] = Web.Reply(200, "<html>Sign in to this Wi-Fi</html>")
        assertEquals(MapsProblem.BUSY, problem { maps.places(google.key, "barn") })
        google.lost = SSLException("not them")
        assertEquals(MapsProblem.NOT_SAFE, problem { maps.places(google.key, "barn") })
        google.lost = IOException("no signal")
        assertEquals(MapsProblem.OFFLINE, problem { maps.places(google.key, "barn") })
        assertNull("it can do without", maps.near(google.key, home))
        google.lost = null
        assertEquals("and looks again next time", Spot(-32.05, 115.75), maps.near(google.key, home))
    }

    @Test fun aKeyIsTriedOnEveryPart() {
        assertEquals(emptyList<MapsTrouble>(), maps.check(google.key))
        assertEquals(listOf("autocomplete", "geocode/address", "computeRoutes").map { true }, google.asked.zip(listOf("autocomplete", "geocode/address", "computeRoutes")) { asked, part -> part in asked.address })
        google.instead["geocode"] = FakeGoogle.refusal(403, "SERVICE_DISABLED", "Geocoding API has not been used in this project before or it is disabled.")
        google.instead["computeRoutes"] = FakeGoogle.refusal(403, "API_KEY_SERVICE_BLOCKED", "Requests to this API are blocked.")
        assertEquals(listOf(MapsPart.ADDRESSES to MapsProblem.NOT_ON, MapsPart.DRIVES to MapsProblem.NOT_ALLOWED), maps.check(google.key).map { it.part to it.problem })
        google.asked.clear()
        assertEquals("said once, and not for each part", listOf(MapsProblem.WRONG_KEY), maps.check("wrong").map { it.problem })
        assertEquals(1, google.asked.size)
    }

    // Leaving in time

    private val perth = ZoneId.of("Australia/Perth")
    private fun minute(date: LocalDate, time: String) = date.toEpochDay() * 1440 + LocalTime.parse(time).toSecondOfDay() / 60
    private val saturday = LocalDate.of(2027, 1, 30)
    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)
    private fun leaving() = google.asked("computeRoutes").map { it.text("departureTime") }

    @Test fun trafficIsForWhenTheyLeave() {
        val question = DriveQuestion(home, barn.address, barn.place, minute(saturday, "14:15"))
        assertEquals(DriveAnswer(question, Drive(1_975, 31_240, traffic = true)), maps.answer(google.key, question, now, perth))
        assertEquals("half an hour is close enough", listOf("2027-01-30T05:45:00Z"), leaving())

        google.asked.clear()
        google.seconds = 7_200
        maps.answer(google.key, question, now, perth)
        assertEquals("two hours is not", listOf("2027-01-30T05:45:00Z", "2027-01-30T04:15:00Z"), leaving())

        google.asked.clear()
        maps.answer(google.key, question.copy(arrive = null), now, perth)
        assertEquals("nobody has chosen the day", listOf(null), leaving())
    }

    @Test fun whenGoogleDoesntKnowTheTimeItIsAskedWithout() {
        google.instead["computeRoutes"] = FakeGoogle.refusal(400, "", "Timestamp must be set to a future time.")
        val asked = mutableListOf<Boolean>()
        val picky = object : Web() {
            override fun ask(method: String, address: String, headers: Map<String, String>, body: ByteArray?): Reply {
                val timed = "departureTime" in String(body!!)
                asked += timed
                return if (timed) google.ask(method, address, headers, body) else Reply(200, """{"routes":[{"distanceMeters":31240,"duration":"1800s"}]}""")
            }
        }
        val question = DriveQuestion(home, barn.address, barn.place, minute(saturday, "14:15"))
        assertEquals(Drive(1_800, 31_240), GoogleMaps(picky).answer(google.key, question, now, perth).drive)
        assertEquals(listOf(true, false), asked)
    }

    @Test fun aDayThatHasGoneIsAskedAsTheSameDayAhead() {
        val nowMinute = minute(now.toLocalDate(), "09:00")
        fun leave(date: LocalDate, time: String, minutes: Int) = leavingAt(minute(date, time), minutes, nowMinute).let { LocalDate.ofEpochDay(it / 1440) to "%02d:%02d".format(it % 1440 / 60, it % 60) }
        assertEquals(saturday to "13:45", leave(saturday, "14:15", 30))
        assertEquals("a Saturday in November, asked as the next Saturday", LocalDate.of(2027, 1, 2) to "13:45", leave(LocalDate.of(2026, 11, 28), "14:15", 30))
        assertEquals("today, but they should have left", LocalDate.of(2027, 1, 6) to "08:30", leave(now.toLocalDate(), "09:00", 30))
        assertEquals("later today", now.toLocalDate() to "17:00", leave(now.toLocalDate(), "17:30", 30))
    }
}
