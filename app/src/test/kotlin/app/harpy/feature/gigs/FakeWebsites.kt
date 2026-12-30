package app.harpy.feature.gigs

import app.harpy.feature.email.Web
import java.io.IOException
import java.net.URLDecoder

/** Answers as Humanitix and Instagram do. The shapes are the ones in their own documentation. */
class FakeWebsites : Web() {
    class Ticket(val id: String, val net: String, val checkedIn: Boolean = false, val status: String = "complete", val donation: Boolean = false)

    val ticketKey = "hx_live_" + "a1".repeat(32)
    var postKey = "IGtoken1"
    val tickets = mutableListOf<Ticket>()
    var likes = 86
    /** Thrown instead of an answer, like a lost signal. */
    var lost: IOException? = null
    /** An answer to give instead of the usual one, by part of the address. */
    val instead = mutableMapOf<String, Reply>()
    val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    override fun ask(method: String, address: String, headers: Map<String, String>, body: ByteArray?): Reply {
        asked += "$method $address"
        lost?.let { throw it }
        instead.entries.firstOrNull { it.key in address }?.let { return it.value }
        val path = address.substringBefore('?')
        val query = address.substringAfter('?', "").split("&").filter { it.isNotEmpty() }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        return if (address.startsWith("https://api.humanitix.com/v1/")) humanitix(path.removePrefix("https://api.humanitix.com/v1"), query, headers["x-api-key"].orEmpty())
        else if (address.startsWith("https://graph.instagram.com/")) instagram(path.removePrefix("https://graph.instagram.com"), query)
        else throw IOException("No such website")
    }

    private fun humanitix(path: String, query: Map<String, String>, key: String): Reply = when {
        key != ticketKey -> Reply(401, """{"statusCode":401,"error":"Unauthorized","code":"api_key_invalid","message":"Invalid API Key.","requestId":"3f2b8c1e"}""")
        "page" !in query -> Reply(400, """{"statusCode":400,"error":"Bad Request","code":"validation","message":"page is required"}""")
        path == "/events" -> Reply(
            200,
            """{"total":2,"page":1,"pageSize":100,"events":[
                {"_id":"65a000000000000000000001","name":"Folk in the Yard, summer","url":"https://events.humanitix.com/folk-in-the-yard","startDate":"2026-01-31T10:30:00.000Z","timezone":"Australia/Perth","totalCapacity":80,"ticketTypes":[]},
                {"_id":"65a000000000000000000002","name":"Album launch","url":"https://events.humanitix.com/launch","timezone":"Australia/Perth","totalCapacity":120}]}""",
        )
        path == "/events/65a000000000000000000001/tickets" -> {
            val page = query.getValue("page").toInt()
            val size = query.getValue("pageSize").toInt()
            val all = tickets.filter { it.status == query["status"] }
            val some = all.drop((page - 1) * size).take(size).joinToString(",") {
                """{"_id":"${it.id}","firstName":"Somebody","lastName":"Else","price":30,"netPrice":${it.net},"isDonation":${it.donation},"status":"${it.status}","checkIn":{"checkedIn":${it.checkedIn}}}"""
            }
            Reply(200, """{"total":${all.size},"page":$page,"pageSize":$size,"tickets":[$some]}""")
        }
        else -> Reply(404, """{"statusCode":404,"error":"Not Found","code":"event_not_found","message":"Event not found."}""")
    }

    private fun instagram(path: String, query: Map<String, String>): Reply = when {
        query["access_token"] != postKey -> Reply(400, """{"error":{"message":"Error validating access token: Session has expired","type":"OAuthException","code":190,"fbtrace_id":"A1"}}""")
        path == "/refresh_access_token" -> { postKey = "IGtoken2"; Reply(200, """{"access_token":"IGtoken2","token_type":"bearer","expires_in":5183944}""") }
        path == "/v26.0/me" -> Reply(200, """{"user_id":"17841400000000000","username":"willow.harp"}""")
        path == "/v26.0/me/media" -> Reply(
            200,
            """{"data":[
                {"id":"18000000000000002","caption":"Rehearsing","permalink":"https://www.instagram.com/reel/Other_1/","timestamp":"2025-12-30T02:00:00+0000","like_count":12,"comments_count":1},
                {"id":"18000000000000001","caption":"Folk in the Yard is back!\nTickets in bio","permalink":"https://www.instagram.com/p/example/","timestamp":"2025-12-20T02:00:00+0000","like_count":$likes,"comments_count":9}],
                "paging":{"cursors":{"before":"b","after":"a"}}}""",
        )
        path == "/v26.0/18000000000000001/insights" -> Reply(
            200, """{"data":[{"name":"reach","period":"lifetime","values":[{"value":1205}],"title":"Reach","id":"18000000000000001/insights/reach/lifetime"},{"name":"shares","period":"lifetime","values":[{"value":14}],"title":"Shares"}]}""",
        )
        else -> Reply(400, """{"error":{"message":"Unsupported get request.","type":"GraphMethodException","code":100,"error_subcode":33}}""")
    }
}
