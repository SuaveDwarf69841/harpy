package app.harpy.feature.email

import android.content.Context
import app.harpy.data.HarpyDb
import java.io.OutputStream

/** An email provider that exists only in memory, for testing everything that sits on top of a [MailLink]. */
class FakeProvider {
    class Kept(val message: MailMessage, val body: MailBody)

    var password = "right"
    /** The servers that answer, such as "imap.example.com:993", or null when any will do. */
    var hosts: Set<String>? = null
    /** What the phone finds out about who runs a domain. */
    var servers = emptyList<String>()
    /** Thrown by anything but sending, like a lost signal. */
    var trouble: MailProblem? = null
    /** Runs instead of accepting an email. */
    var onSend: (OutgoingMail) -> Unit = {}
    var validity = 1L
    var bodiesFetched = 0

    val sent = mutableListOf<OutgoingMail>()
    val bin = mutableSetOf<String>()
    val hostsAsked = mutableListOf<String>()
    private val folders = MailFolder.entries.associateWith { mutableListOf<Kept>() }
    private var nextUid = 1L

    fun add(message: MailMessage, body: MailBody = MailBody("Text of ${message.subject}"), folder: MailFolder = message.folder) = synchronized(this) {
        folders.getValue(folder).add(Kept(message.copy(folder = folder, uid = nextUid++), body))
    }

    fun take(messageId: String, folder: MailFolder = MailFolder.INBOX): Kept = synchronized(this) {
        folders.getValue(folder).run { first { it.message.messageId == messageId }.also { remove(it) } }
    }

    fun everything(): List<Kept> = synchronized(this) { folders.values.flatten() }
    fun ids(folder: MailFolder): List<String> = synchronized(this) { folders.getValue(folder).map { it.message.messageId } }
    fun isSeen(messageId: String) = synchronized(this) { folders.values.flatten().first { it.message.messageId == messageId }.message.seen }
    fun markSeen(uids: Collection<Long>, seen: Boolean) = synchronized(this) {
        folders.values.forEach { all -> all.replaceAll { if (it.message.uid in uids) Kept(it.message.copy(seen = seen), it.body) else it } }
    }

    fun mailbox(app: Context, microsoft: Microsoft = Microsoft(id = ""), records: () -> HarpyDb) = Mailbox(app, Backwards, records, { servers }, microsoft) { Link(it) }

    /** Stands in for the Android Keystore. Enough to show that the file isn't plain text. */
    private object Backwards : MailLock {
        override fun lock(plain: ByteArray) = plain.reversedArray()
        override fun unlock(locked: ByteArray) = locked.reversedArray()
    }

    private inner class Link(private val login: MailLogin) : MailLink {
        private fun <T> asking(host: MailHost = login.account.incoming, work: () -> T): T = synchronized(this@FakeProvider) {
            hostsAsked += host.host
            trouble?.let { throw MailTrouble(it) }
            if (hosts?.contains("${host.host}:${host.port}") == false) throw MailTrouble(MailProblem.OFFLINE)
            if (login.password != password) throw MailTrouble(MailProblem.WRONG_PASSWORD)
            work()
        }

        override fun checkIncoming() = asking { }
        override fun checkOutgoing() = asking(login.account.outgoing) { }

        override fun arrivals(folder: MailFolder, mark: FolderMark?, since: Long) = asking {
            val again = mark != null && mark.validity != validity
            val new = folders.getValue(folder).map { it.message }.filter { if (mark == null || again) it.date >= since else it.uid > mark.lastUid }
            Arrivals(new, FolderMark(folder, validity, nextUid - 1), again)
        }

        override fun seen(folder: MailFolder, messages: List<MailMessage>) = asking {
            val there = folders.getValue(folder).associate { it.message.uid to it.message.seen }
            messages.mapNotNull { message -> there[message.uid]?.let { message.id to it } }.toMap()
        }
        override fun isInBin(messageId: String) = asking { messageId in bin }
        override fun allWith(address: String) = asking {
            folders.values.flatten().map { it.message }.filter { it.fromAddress == address || address in it.recipients }.sortedBy { it.date }.map { it.copy(folder = MailFolder.ARCHIVE, uid = 0) }
        }

        override fun body(message: MailMessage) = asking {
            bodiesFetched++
            folders.values.flatten().firstOrNull { it.message.messageId == message.messageId }?.body ?: throw MailTrouble(MailProblem.GONE)
        }

        override fun save(message: MailMessage, part: String, out: OutputStream) = asking { out.write("file $part of ${message.messageId}".toByteArray()) }
        override fun markSeen(messages: List<MailMessage>, seen: Boolean) = asking { markSeen(messages.map { it.uid }, seen) }

        override fun send(mail: OutgoingMail) {
            // Not under the lock, so that a test can hold a send half way.
            onSend(mail)
            synchronized(this@FakeProvider) {
                sent += mail
                if (login.account.provider.keepsSent) keepInSent(mail)
            }
        }

        override fun isInSent(messageId: String) = asking { folders.getValue(MailFolder.SENT).any { it.message.messageId == messageId } }
        override fun keepInSent(mail: OutgoingMail) = asking {
            add(
                MailMessage(
                    folder = MailFolder.SENT, messageId = mail.messageId, answers = mail.answers, subject = mail.subject, fromAddress = login.account.address.lowercase(),
                    toAddresses = mail.to.joinToString(" "), date = System.currentTimeMillis(), mine = true, seen = true,
                ),
                MailBody(mail.text, attachments = mail.files.mapIndexed { i, file -> FoundFile("${i + 1}", file.name, file.type, file.file.length()) }),
            )
            Unit
        }

        override fun close() {}
    }
}
