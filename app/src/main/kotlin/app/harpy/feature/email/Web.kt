package app.harpy.feature.email

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpRetryException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory

/**
 * Asks a web service for things, over encrypted connections only. Android checks the certificate and
 * the name, as it does for a browser. [sockets] is for tests, which have certificates of their own.
 * [patience] is how many milliseconds to wait for an answer.
 */
open class Web(private val sockets: SSLSocketFactory? = null, private val patience: Int = 60_000) {
    /** [wait] is how many seconds the service asked to be left alone, if it did. */
    class Reply(val code: Int, val text: String, val wait: Int = 0) {
        val good: Boolean get() = code in 200..299
    }

    /** Throws only [IOException]. Any answer at all, even a refusal, is a [Reply]. */
    open fun ask(method: String, address: String, headers: Map<String, String> = emptyMap(), body: ByteArray? = null): Reply =
        talk(method, address, headers, body) { it.readUpTo(MOST) }

    /** Copies a file straight to [out], however big. After a refusal nothing has been written. */
    open fun fetch(address: String, headers: Map<String, String>, out: OutputStream): Reply =
        talk("GET", address, headers, null) { it.copyTo(out); ByteArray(0) }

    private fun talk(method: String, address: String, headers: Map<String, String>, body: ByteArray?, read: (InputStream) -> ByteArray): Reply {
        val link = URL(address).openConnection() as? HttpsURLConnection ?: throw SSLException("Not an encrypted address")
        sockets?.let { link.sslSocketFactory = it }
        link.requestMethod = method
        link.connectTimeout = minOf(patience, 20_000)
        link.readTimeout = patience
        // Keys go only to the address they are for.
        link.instanceFollowRedirects = false
        link.useCaches = false
        // The usual one names the phone's model.
        link.setRequestProperty("User-Agent", "Harpy")
        headers.forEach(link::setRequestProperty)
        if (body != null) {
            link.doOutput = true
            // Android quietly repeats a request whose connection drops, unless it is sent this way. An email mustn't go twice.
            link.setFixedLengthStreamingMode(body.size)
            link.outputStream.use { it.write(body) }
        }
        val code = try { link.responseCode } catch (e: HttpRetryException) { return Reply(e.responseCode(), "") }
        if (code <= 0) throw IOException("No answer")
        val said = if (code in 200..299) link.inputStream.use(read) else link.errorStream?.use { it.readUpTo(100_000) } ?: ByteArray(0)
        return Reply(code, String(said), link.getHeaderField("Retry-After")?.trim()?.toIntOrNull() ?: 0)
    }

    private fun InputStream.readUpTo(most: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16_384)
        while (true) {
            val count = read(buffer)
            if (count < 0) return out.toByteArray()
            out.write(buffer, 0, count)
            if (out.size() > most) throw IOException("Too long")
        }
    }

    private companion object {
        const val MOST = 20_000_000
    }
}
