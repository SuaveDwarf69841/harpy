package app.harpy.feature.email

import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Who runs the harpist's email. Servers were checked on each provider's own help page in December 2026.
 * [needsAppPassword] is for providers that turn away the everyday password when it comes from another app.
 */
enum class MailProvider(
    val label: String,
    val domains: Set<String> = emptySet(),
    val incoming: MailHost? = null,
    val outgoing: MailHost? = null,
    val needsAppPassword: Boolean = false,
    /** Puts a copy in the Sent folder by itself, so Harpy must not add another. */
    val keepsSent: Boolean = false,
) {
    GOOGLE("Gmail", setOf("gmail.com", "googlemail.com"), MailHost("imap.gmail.com", 993), MailHost("smtp.gmail.com", 465), needsAppPassword = true, keepsSent = true),
    APPLE("iCloud Mail", setOf("icloud.com", "me.com", "mac.com"), MailHost("imap.mail.me.com", 993), MailHost("smtp.mail.me.com", 587), needsAppPassword = true),
    YAHOO("Yahoo Mail", setOf("yahoo.com", "yahoo.com.au", "ymail.com", "rocketmail.com"), MailHost("imap.mail.yahoo.com", 993), MailHost("smtp.mail.yahoo.com", 465), needsAppPassword = true),
    TELSTRA("Telstra Mail", setOf("bigpond.com", "bigpond.net.au", "telstra.com"), MailHost("imap.telstra.com", 993), MailHost("smtp.telstra.com", 465)),
    OPTUS("Optus", setOf("optusnet.com.au"), MailHost("mail.optusnet.com.au", 993), MailHost("mail.optusnet.com.au", 465)),

    /** Takes no passwords from other apps, only its own sign-in page, and Harpy would have to be registered with Microsoft to use that. */
    MICROSOFT("Outlook", setOf("outlook.com", "outlook.com.au", "hotmail.com", "hotmail.com.au", "live.com", "live.com.au", "msn.com")),
    OTHER("Your email provider"),
    ;

    val works: Boolean get() = this != MICROSOFT

    companion object {
        /** From the address alone. [OTHER] is usually a business with a website of its own. */
        fun of(address: String): MailProvider = domainOf(address).let { domain -> entries.firstOrNull { domain in it.domains } } ?: OTHER

        /** From the servers that take a domain's email, because Google or Microsoft often runs it behind the business's own name. */
        fun behind(servers: List<String>): MailProvider = when {
            servers.any { it.isUnder("google.com") || it.isUnder("googlemail.com") } -> GOOGLE
            servers.any { it.isUnder("outlook.com") || it.isUnder("office365.com") || it.isUnder("mx.microsoft") } -> MICROSOFT
            servers.any { it.isUnder("icloud.com") } -> APPLE
            else -> OTHER
        }

        private fun String.isUnder(domain: String) = this == domain || endsWith(".$domain")
    }
}

fun domainOf(address: String): String = address.substringAfterLast('@', "").trim().lowercase()

private val ADDRESS = Regex("[^\\s@,;<>()\"]+@[^\\s@,;<>()\"]+\\.[^\\s@,;<>()\".]{2,}")

fun isAddress(text: String): Boolean = ADDRESS.matches(text.trim())

/** Names a provider commonly gives its servers, most likely first. Each is only used if it proves who it is. */
internal fun likelyIncoming(domain: String, servers: List<String>): List<MailHost> =
    (listOf("imap.$domain", "mail.$domain") + servers.take(1) + domain).distinct().map { MailHost(it, 993) }

internal fun likelyOutgoing(domain: String, incoming: String): List<MailHost> =
    (listOf(incoming, "smtp.$domain", "mail.$domain") + domain).distinct().flatMap { listOf(MailHost(it, 465), MailHost(it, 587)) }

/** Asks the phone's network which servers take email for a domain. */
fun interface MailServerLookup {
    /** Best first, or empty when that can't be found out. */
    suspend fun find(domain: String): List<String>
}

class PhoneLookup : MailServerLookup {
    override suspend fun find(domain: String): List<String> {
        if (Build.VERSION.SDK_INT < 29) return emptyList()
        val question = mxQuestion(domain) ?: return emptyList()
        val answer = CompletableDeferred<ByteArray?>()
        val stop = CancellationSignal()
        DnsResolver.getInstance().rawQuery(
            null, question, DnsResolver.FLAG_EMPTY, Executor(Runnable::run), stop,
            object : DnsResolver.Callback<ByteArray> {
                override fun onAnswer(reply: ByteArray, code: Int) { answer.complete(reply) }
                override fun onError(error: DnsResolver.DnsException) { answer.complete(null) }
            },
        )
        val reply = withTimeoutOrNull(8_000) { answer.await() }
        stop.cancel()
        return reply?.let(::mxAnswers).orEmpty()
    }
}

private const val MX = 15

/** A DNS question for the MX records of [domain]. Null if that can't be a domain. */
internal fun mxQuestion(domain: String): ByteArray? {
    val labels = try {
        domain.trim('.').split('.').map { java.net.IDN.toASCII(it, java.net.IDN.ALLOW_UNASSIGNED).toByteArray(Charsets.US_ASCII) }
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (labels.any { it.isEmpty() || it.size > 63 } || labels.sumOf { it.size + 1 } > 254) return null
    return ByteArrayOutputStream().apply {
        write(byteArrayOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        labels.forEach { write(it.size); write(it) }
        write(byteArrayOf(0, 0, MX.toByte(), 0, 1))
    }.toByteArray()
}

/** The servers in a DNS reply, best first. Anything malformed gives an empty list. */
internal fun mxAnswers(reply: ByteArray): List<String> = try {
    DnsReply(reply).servers()
} catch (_: IndexOutOfBoundsException) {
    emptyList()
}

private class DnsReply(private val data: ByteArray) {
    private var at = 0
    private fun byte() = data[at++].toInt() and 0xFF
    private fun short() = byte() shl 8 or byte()

    fun servers(): List<String> {
        at = 4
        val questions = short()
        val answers = short()
        at = 12
        repeat(questions) { name(); at += 4 }
        return List(answers) {
            name()
            val type = short()
            at += 6
            val length = short()
            val next = at + length
            val found = if (type == MX) short() to name() else null
            at = next
            found
        }.filterNotNull().sortedBy { it.first }.map { it.second.lowercase() }.filter { it.isNotEmpty() }
    }

    /** A name is a run of labels, which can end by pointing back to one written earlier. */
    private fun name(): String {
        val labels = mutableListOf<String>()
        var back = -1
        var jumps = 0
        while (true) {
            val length = byte()
            if (length == 0) break
            if (length and 0xC0 == 0xC0) {
                val target = length and 0x3F shl 8 or byte()
                if (back < 0) back = at
                // A reply that points round in circles is broken.
                if (++jumps > 20) throw IndexOutOfBoundsException()
                at = target
            } else {
                labels += String(data, at, length, Charsets.US_ASCII)
                at += length
            }
        }
        if (back >= 0) at = back
        return labels.joinToString(".")
    }
}
