package app.harpy.feature.email

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.util.Collections
import kotlin.concurrent.thread

/** Real requests over real encryption, to a small web server on this computer. */
class WebTest {
    /** Says [answer] to everything, or hangs up without a word when it is null. */
    private class Server(certificate: File = TestCertificates.good, private val answer: (String) -> String?) : Closeable {
        private val socket = TestCertificates.server(certificate).serverSocketFactory.createServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val heard: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val address = "https://localhost:${socket.localPort}"

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) try {
                    socket.accept().use { one ->
                        val from = one.getInputStream()
                        val head = StringBuilder()
                        while (!head.endsWith("\r\n\r\n")) { val c = from.read(); if (c < 0) return@use; head.append(c.toChar()) }
                        val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                        val body = String(ByteArray(length) { from.read().toByte() })
                        heard += "$head$body"
                        answer(head.toString())?.let { one.getOutputStream().run { write(it.toByteArray()); flush() } }
                    }
                } catch (_: IOException) { }
            }
        }

        override fun close() = socket.close()
    }

    private val open = mutableListOf<Closeable>()
    @After fun close() = open.forEach { it.close() }
    private fun serve(certificate: File = TestCertificates.good, answer: (String) -> String?) = Server(certificate, answer).also { open += it }
    private fun answer(code: Int, body: String, more: String = "") = "HTTP/1.1 $code Whatever\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n$more\r\n$body"
    private val web = Web(TestCertificates.trusting(TestCertificates.good))

    @Test fun asksAndListens() {
        val server = serve { if (it.startsWith("GET /file")) answer(200, "a file") else if (it.startsWith("GET")) answer(429, "slow down", "Retry-After: 7\r\n") else answer(200, "é") }
        assertEquals("é", web.ask("POST", "${server.address}/a?b=c", mapOf("Content-Type" to "text/plain"), "hello".toByteArray()).text)
        assertTrue(server.heard[0], server.heard[0].startsWith("POST /a?b=c ") && server.heard[0].endsWith("hello") && "User-Agent: Harpy\r\n" in server.heard[0])
        web.ask("GET", server.address).let { assertEquals(Triple(429, "slow down", 7), Triple(it.code, it.text, it.wait)) }
        val out = ByteArrayOutputStream()
        assertTrue(web.fetch("${server.address}/file", emptyMap(), out).good)
        assertEquals("a file", out.toString())
        // Nothing to say is still a request, which is how an Outlook draft is sent.
        web.ask("POST", server.address, body = ByteArray(0))
        assertTrue(server.heard.last(), Regex("(?i)content-length: 0\r\n").containsMatchIn(server.heard.last()))
    }

    @Test fun aRefusalWithABodyIsAnAnswer() {
        val server = serve { answer(401, "expired") }
        assertEquals(401, web.ask("POST", server.address, body = "x".toByteArray()).code)
        assertEquals(1, server.heard.size)
    }

    @Test fun nothingIsSaidTwiceWhenTheConnectionDrops() {
        val server = serve { null }
        assertThrows(IOException::class.java) { web.ask("POST", "${server.address}/send", body = ByteArray(0)) }
        assertThrows(IOException::class.java) { web.ask("POST", "${server.address}/send", body = "x".toByteArray()) }
        assertEquals(2, server.heard.size)
    }

    @Test fun keysAreNotTakenToAnotherAddress() {
        val stranger = serve { answer(200, "thanks for the key") }
        val server = serve { answer(302, "", "Location: ${stranger.address}/\r\n") }
        assertEquals(302, web.ask("GET", server.address, mapOf("Authorization" to "Bearer key")).code)
        assertTrue(stranger.heard.isEmpty())
    }

    @Test fun aServerHasToProveItsName() {
        val other = serve(TestCertificates.wrongName) { answer(200, "hello") }
        val key = mapOf("Authorization" to "Bearer key")
        // Nobody the phone trusts signed for it.
        listOf(web, Web()).forEach { one ->
            assertEquals(MailProblem.NOT_SAFE, webTrouble(assertThrows(IOException::class.java) { one.ask("GET", other.address, key) }).problem)
        }
        // Properly signed, but for somebody else's name.
        assertThrows(IOException::class.java) { Web(TestCertificates.trusting(TestCertificates.wrongName)).ask("GET", other.address, key) }
        assertTrue(other.heard.isEmpty())
        assertThrows(IOException::class.java) { web.ask("GET", "http://localhost/") }
    }
}
