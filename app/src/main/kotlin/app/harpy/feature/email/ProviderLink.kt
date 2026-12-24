package app.harpy.feature.email

import jakarta.activation.DataHandler
import jakarta.activation.DataSource
import jakarta.mail.AuthenticationFailedException
import jakarta.mail.FetchProfile
import jakarta.mail.Flags
import jakarta.mail.Folder
import jakarta.mail.FolderNotFoundException
import jakarta.mail.Message
import jakarta.mail.MessagingException
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.Store
import jakarta.mail.Transport
import jakarta.mail.UIDFolder
import jakarta.mail.internet.AddressException
import jakarta.mail.internet.ContentType
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import jakarta.mail.internet.MimeUtility
import jakarta.mail.internet.ParseException
import jakarta.mail.search.ComparisonTerm
import jakarta.mail.search.FromStringTerm
import jakarta.mail.search.MessageIDTerm
import jakarta.mail.search.OrTerm
import jakarta.mail.search.ReceivedDateTerm
import jakarta.mail.search.RecipientStringTerm
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.security.cert.CertificateException
import java.util.Date
import java.util.Properties
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory
import org.eclipse.angus.mail.imap.IMAPFolder
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException
import org.eclipse.angus.mail.smtp.SMTPSendFailedException
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException
import org.eclipse.angus.mail.util.MailConnectException

/** One badly made email mustn't stop the ones after it. */
private val UNREADABLE = MailBody("Harpy couldn't read this email. Open it in your usual email app.")

/** The first look at a mailbox, and the most that is taken in at once after a long time away. */
private const val MOST = 300
private const val MOST_OLDER = 100
internal const val LONGEST_TEXT = 400_000

/**
 * Talks to an email provider over IMAP and SMTP. The connection is always encrypted, and the server
 * has to prove its name before the password is sent. There is no setting to turn that off.
 */
class ProviderLink(
    private val login: MailLogin,
    private val sockets: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
    /** Whether a certificate is for the server that was asked for. This is Android's own check, the one a browser makes. */
    private val names: HostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier(),
) : MailLink {
    private val account = login.account
    private val own = account.address.lowercase()
    private val incoming = if (account.incoming.upgrades) "imap" else "imaps"
    private val outgoing = if (account.outgoing.upgrades) "smtp" else "smtps"
    private val session = Session.getInstance(settings())
    private var store: Store? = null
    private val open = HashMap<String, IMAPFolder>()

    private fun settings() = Properties().apply {
        listOf(incoming, outgoing).forEach { protocol ->
            fun set(name: String, value: Any) { put("mail.$protocol.$name", value) }
            set("connectiontimeout", "20000")
            set("timeout", "40000")
            set("writetimeout", "60000")
            set("ssl.socketFactory", sockets)
            // Otherwise a failure is tried again with the phone's ordinary sockets.
            set("socketFactory.fallback", "false")
            // The library's own check of the server's name does nothing on Android, which doesn't know the rule it asks for.
            // This one is made as soon as the connection is encrypted, before anything is said on it.
            set("ssl.hostnameverifier", names)
            set("ssl.checkserveridentity", "true")
            set("ssl.protocols", "TLSv1.3 TLSv1.2")
            set("starttls.enable", "true")
            // Stops before the password if the server won't encrypt.
            set("starttls.required", "true")
            set("auth.mechanisms", "PLAIN LOGIN")
        }
        put("mail.$outgoing.auth", "true")
        // The phone's own name is nobody's business.
        put("mail.$outgoing.localhost", "[127.0.0.1]")
        // Reading the text must not mark an email as read. Opening it in Harpy does that.
        put("mail.$incoming.peek", "true")
        put("mail.$incoming.fetchsize", "262144")
        // Real email often breaks the rules for addresses.
        put("mail.mime.address.strict", "false")
    }

    private fun store(): Store = store?.takeIf { it.isConnected } ?: signIn().also { store = it }

    private fun signIn(): Store {
        // iCloud wants only the part before the @, though it sometimes takes all of it.
        val names = if (account.provider == MailProvider.APPLE) listOf(account.username.substringBefore('@'), account.username).distinct() else listOf(account.username)
        names.forEachIndexed { i, name ->
            val store = session.getStore(incoming)
            try {
                store.connect(account.incoming.host, account.incoming.port, name, login.password)
                return store
            } catch (e: AuthenticationFailedException) {
                if (i == names.lastIndex) throw e
            }
        }
        throw IllegalStateException()
    }

    override fun checkIncoming() = asking { store(); Unit }
    override fun checkOutgoing() = asking { transport().close() }

    private fun transport(): Transport = session.getTransport(outgoing).apply {
        connect(account.outgoing.host, account.outgoing.port, if (account.provider == MailProvider.APPLE) account.address else account.username, login.password)
    }

    // Finding folders

    private val folders: List<IMAPFolder> by lazy { store().defaultFolder.list("*").filterIsInstance<IMAPFolder>().filter { it.type and Folder.HOLDS_MESSAGES != 0 } }

    /** Providers mark what a folder is for. Older ones don't, and then its name has to do. */
    private fun special(mark: String, vararg names: String): IMAPFolder? =
        folders.firstOrNull { folder -> folder.attributes.any { it.equals(mark, ignoreCase = true) } }
            ?: names.firstNotNullOfOrNull { name -> folders.firstOrNull { it.name.equals(name, ignoreCase = true) } }

    private fun find(folder: MailFolder): IMAPFolder? = when (folder) {
        MailFolder.INBOX -> store().getFolder("INBOX") as IMAPFolder
        MailFolder.SENT -> special("\\Sent", "Sent", "Sent Items", "Sent Messages", "Sent Mail")
        MailFolder.ARCHIVE -> special("\\All") ?: special("\\Archive", "Archive", "Archives")
    }

    private fun bin(): IMAPFolder? = special("\\Trash", "Trash", "Bin", "Deleted Items", "Deleted Messages")

    private fun IMAPFolder.opened(write: Boolean = false): IMAPFolder {
        val already = open[fullName]
        if (already != null && already.isOpen && (!write || already.mode == Folder.READ_WRITE)) return already
        if (already?.isOpen == true) already.close(false)
        open(if (write) Folder.READ_WRITE else Folder.READ_ONLY)
        open[fullName] = this
        return this
    }

    // Reading

    override fun arrivals(folder: MailFolder, mark: FolderMark?, since: Long): Arrivals = asking {
        val place = find(folder)?.opened() ?: return@asking Arrivals(emptyList(), null, startAgain = false)
        val validity = place.uidValidity
        val again = mark == null || mark.validity != validity
        val found = when {
            place.messageCount == 0 -> emptyList()
            // The last email is always given, even when its number is lower than the one asked for.
            !again -> place.getMessagesByUID(mark.lastUid + 1, UIDFolder.LASTUID).filterNotNull().filter { place.getUID(it) > mark.lastUid }
            else -> place.search(ReceivedDateTerm(ComparisonTerm.GE, Date(since))).toList()
        }.takeLast(MOST)
        val messages = place.describe(folder, found)
        val last = maxOf(messages.maxOfOrNull { it.uid } ?: 0, if (again) place.lastUid() else mark.lastUid)
        Arrivals(messages, FolderMark(folder, validity, last), startAgain = mark != null && again)
    }

    private fun IMAPFolder.lastUid(): Long = if (messageCount == 0) 0 else getUID(getMessage(messageCount))

    private fun IMAPFolder.describe(folder: MailFolder, found: List<Message>): List<MailMessage> {
        if (found.isEmpty()) return emptyList()
        val wanted = FetchProfile().apply {
            add(FetchProfile.Item.ENVELOPE)
            add(FetchProfile.Item.FLAGS)
            add(UIDFolder.FetchProfileItem.UID)
            listOf("References", "In-Reply-To", "Reply-To", "List-Unsubscribe", "List-Id", "Precedence").forEach(::add)
        }
        fetch(found.toTypedArray(), wanted)
        // One broken email mustn't hide the rest.
        return found.filterNot { it.isExpunged }.mapNotNull { message -> try { describe(folder, message) } catch (_: ParseException) { null } }
    }

    private fun IMAPFolder.describe(folder: MailFolder, message: Message): MailMessage {
        fun header(name: String) = message.getHeader(name)?.joinToString(" ").orEmpty()
        val uid = getUID(message)
        val from = people { message.from }.firstOrNull()
        val when_ = (if (folder == MailFolder.SENT) message.sentDate ?: message.receivedDate else message.receivedDate ?: message.sentDate) ?: Date()
        return foundEmail(
            folder, uid, own,
            messageId = ids((message as MimeMessage).messageID.orEmpty()).firstOrNull() ?: "none-$uid-$uidValidity@${folder.name.lowercase()}",
            references = header("References"), inReplyTo = header("In-Reply-To"),
            subject = message.subject.orEmpty(), sender = from?.personal.orEmpty(), from = from?.address.orEmpty(),
            replyTo = people { message.getHeader("Reply-To")?.let { InternetAddress.parseHeader(it.joinToString(","), false) } }.mapNotNull { it.address },
            to = people { message.allRecipients }.mapNotNull { it.address },
            date = when_.time,
            bulk = isBulk(header("List-Unsubscribe"), header("List-Id"), header("Precedence")),
            seen = message.isSet(Flags.Flag.SEEN),
        )
    }

    private fun people(read: () -> Array<out jakarta.mail.Address>?): List<InternetAddress> =
        try { read().orEmpty().filterIsInstance<InternetAddress>() } catch (_: MessagingException) { emptyList() }

    override fun seen(folder: MailFolder, messages: List<MailMessage>): Map<Long, Boolean> = asking {
        val place = find(folder)?.opened() ?: return@asking emptyMap()
        val there = place.getMessagesByUID(messages.map { it.uid }.toLongArray()).filterNotNull().filterNot { it.isExpunged }
        place.fetch(there.toTypedArray(), FetchProfile().apply { add(FetchProfile.Item.FLAGS); add(UIDFolder.FetchProfileItem.UID) })
        val read = there.filterNot { it.isSet(Flags.Flag.DELETED) }.associate { place.getUID(it) to it.isSet(Flags.Flag.SEEN) }
        messages.mapNotNull { message -> read[message.uid]?.let { message.id to it } }.toMap()
    }

    override fun isInBin(messageId: String): Boolean = asking { bin()?.opened()?.with(messageId) != null }

    override fun isInSent(messageId: String): Boolean = asking { find(MailFolder.SENT)?.opened()?.with(messageId) != null }

    private fun IMAPFolder.with(messageId: String): Message? = search(MessageIDTerm("<$messageId>")).lastOrNull()

    override fun allWith(address: String): List<MailMessage> = asking {
        val either = OrTerm(FromStringTerm(address), RecipientStringTerm(Message.RecipientType.TO, address))
        MailFolder.entries.flatMap { folder ->
            val place = find(folder)?.opened() ?: return@flatMap emptyList()
            place.describe(folder, place.search(either).toList().takeLast(MOST_OLDER))
        }.filter { it.fromAddress == address || address in it.recipients }
    }

    /** By number, or by looking everywhere for one that was moved. */
    private fun <T> withMessage(message: MailMessage, write: Boolean = false, use: (Message) -> T): T {
        if (message.uid > 0) {
            find(message.folder)?.opened(write)?.getMessageByUID(message.uid)?.takeIf { !it.isExpunged }
                ?.takeIf { ids((it as MimeMessage).messageID.orEmpty()).firstOrNull() == message.messageId || message.messageId.startsWith("none-") }
                ?.let { return use(it) }
        }
        (listOf(MailFolder.ARCHIVE, MailFolder.INBOX, MailFolder.SENT)).forEach { folder ->
            find(folder)?.opened(write)?.with(message.messageId)?.let { return use(it) }
        }
        throw MailTrouble(MailProblem.GONE)
    }

    override fun body(message: MailMessage): MailBody = asking {
        withMessage(message) {
            try { BodyReader().read(it.readable()) } catch (_: ParseException) { UNREADABLE } catch (_: RuntimeException) { UNREADABLE }
        }
    }

    override fun save(message: MailMessage, part: String, out: OutputStream) = asking {
        withMessage(message) { whole ->
            val found = whole.readable().partAt(part) ?: throw MailTrouble(MailProblem.GONE)
            if (found.isMimeType("message/rfc822")) (found.content as Message).writeTo(out) else found.inputStream.use { it.copyTo(out) }
        }
        Unit
    }

    override fun markSeen(messages: List<MailMessage>, seen: Boolean) = asking {
        messages.filter { it.uid > 0 }.groupBy { it.folder }.forEach { (folder, group) ->
            val place = find(folder)?.opened(write = true) ?: return@forEach
            val there = place.getMessagesByUID(group.map { it.uid }.toLongArray()).filterNotNull()
            if (there.isNotEmpty()) place.setFlags(there.toTypedArray(), Flags(Flags.Flag.SEEN), seen)
        }
    }

    // Sending

    override fun send(mail: OutgoingMail) {
        val message = written(mail, account, session)
        val transport = asking { transport() }
        try {
            transport.sendMessage(message, message.allRecipients)
        } catch (e: MessagingException) {
            throw outcome(e, message.leaving)
        } finally {
            try { transport.close() } catch (_: MessagingException) { }
        }
    }

    /** Sorts "certainly not sent" from "can't tell". Only a clear answer from the provider counts once the email has started to leave. */
    private fun outcome(e: MessagingException, leaving: Boolean): MailTrouble {
        val all = generateSequence(e as Exception?) { (it as? MessagingException)?.nextException }.take(10).toList()
        val refusal = all.firstNotNullOfOrNull {
            when (it) {
                is SMTPAddressFailedException -> it.returnCode to "${it.address?.address.orEmpty()}: ${tidy(it.message.orEmpty())}"
                is SMTPSenderFailedException -> it.returnCode to tidy(it.message.orEmpty())
                is SMTPSendFailedException -> it.returnCode to tidy(it.message.orEmpty())
                else -> null
            }?.takeIf { (code, _) -> code >= 400 }
        }
        return when {
            refusal != null -> MailTrouble(MailProblem.REFUSED, refusal.second, e)
            leaving -> MailTrouble(MailProblem.UNSURE, cause = e)
            else -> trouble(e)
        }
    }

    override fun keepInSent(mail: OutgoingMail) = asking {
        val place = find(MailFolder.SENT) ?: return@asking
        val message = written(mail, account, session).apply { setFlag(Flags.Flag.SEEN, true) }
        place.appendMessages(arrayOf(message))
    }

    override fun close() {
        try {
            open.values.filter { it.isOpen }.forEach { it.close(false) }
            store?.close()
        } catch (_: MessagingException) {
            // Already gone, which is what was wanted.
        }
    }

    // Trouble

    private fun <T> asking(work: () -> T): T = try {
        work()
    } catch (e: MessagingException) {
        throw trouble(e)
    } catch (e: IOException) {
        throw trouble(e)
    } catch (e: IllegalStateException) {
        // The connection closed between two questions.
        throw MailTrouble(MailProblem.OFFLINE, cause = e)
    } catch (e: RuntimeException) {
        // Whatever a server or an email can do to the library, it mustn't stop Harpy.
        throw MailTrouble(MailProblem.BUSY, cause = e)
    }

    private fun trouble(e: Exception): MailTrouble {
        val all = generateSequence(e as Throwable?) { (it as? MessagingException)?.nextException ?: it.cause }.take(12).toList()
        return when {
            e is AuthenticationFailedException -> MailTrouble(MailProblem.WRONG_PASSWORD, tidy(e.message.orEmpty()), e)
            e is FolderNotFoundException -> MailTrouble(MailProblem.GONE, cause = e)
            all.any { it is UnknownHostException } -> MailTrouble(MailProblem.OFFLINE, cause = e)
            all.any { it is CertificateException || it is SSLException && it !is javax.net.ssl.SSLProtocolException } -> MailTrouble(MailProblem.NOT_SAFE, cause = e)
            all.any { "STARTTLS" in it.message.orEmpty() } -> MailTrouble(MailProblem.NOT_SAFE, cause = e)
            all.any { it is MailConnectException || it is SocketTimeoutException || it is java.net.SocketException || it is java.io.EOFException } -> MailTrouble(MailProblem.OFFLINE, cause = e)
            e is IOException -> MailTrouble(MailProblem.OFFLINE, cause = e)
            else -> MailTrouble(MailProblem.BUSY, tidy(e.message.orEmpty()), e)
        }
    }
}

/** Writes an email out in full. Throws [MailTrouble] if it can't be sent as it is, such as to an address that breaks the rules. */
internal fun written(mail: OutgoingMail, account: MailAccount, session: Session, files: List<OutgoingFile> = mail.files): OutgoingMessage = try {
    OutgoingMessage(mail, account, session, files).apply { saveChanges() }
} catch (e: MessagingException) {
    throw MailTrouble(MailProblem.REFUSED, (e as? AddressException)?.let { "${it.ref.orEmpty()} isn't a proper email address." }.orEmpty(), e)
}

/** Knows when the provider has started to receive it, which is the point after which a lost connection leaves doubt. */
internal class OutgoingMessage(private val mail: OutgoingMail, account: MailAccount, session: Session, files: List<OutgoingFile>) : MimeMessage(session) {
    var leaving = false
        private set

    init {
        setFrom(InternetAddress(account.address, account.name.ifBlank { null }, "UTF-8"))
        setRecipients(RecipientType.TO, mail.to.map { InternetAddress(it, true) }.toTypedArray())
        setSubject(mail.subject.replace(Regex("[\\r\\n]+"), " "), "UTF-8")
        sentDate = Date()
        val answers = mail.answers.split(' ').filter { it.isNotEmpty() }
        if (answers.isNotEmpty()) {
            setHeader("In-Reply-To", "<${answers.last()}>")
            setHeader("References", MimeUtility.fold(12, answers.joinToString(" ") { "<$it>" }))
        }
        if (files.isEmpty()) setText(mail.text, "UTF-8") else {
            val parts = MimeMultipart()
            parts.addBodyPart(MimeBodyPart().apply { setText(mail.text, "UTF-8") })
            files.forEach { parts.addBodyPart(MimeBodyPart().apply { dataHandler = DataHandler(Attached(it)); fileName = MimeUtility.encodeText(it.name, "UTF-8", null); disposition = Part.ATTACHMENT }) }
            setContent(parts)
        }
    }

    override fun updateMessageID() = setHeader("Message-ID", "<${mail.messageId}>")

    override fun writeTo(out: OutputStream, without: Array<out String>?) {
        leaving = true
        super.writeTo(out, without)
    }
}

private class Attached(private val it: OutgoingFile) : DataSource {
    override fun getInputStream(): InputStream = it.file.inputStream()
    override fun getOutputStream(): OutputStream = throw IOException()
    override fun getContentType(): String = it.type
    override fun getName(): String = it.name
}

/** An email as a provider describes it, tidied up. Used for every provider, so that they all look the same in Harpy. */
internal fun foundEmail(
    folder: MailFolder, uid: Long, own: String, messageId: String, references: String, inReplyTo: String, subject: String,
    sender: String, from: String, replyTo: List<String>, to: List<String>, date: Long, bulk: Boolean, seen: Boolean,
): MailMessage {
    val address = from.lowercase()
    val name = sender.filterNot { it.isISOControl() }.trim()
    return MailMessage(
        folder = folder, uid = uid, messageId = messageId,
        answers = ids(references).ifEmpty { ids(inReplyTo).take(1) }.takeLast(30).joinToString(" "),
        subject = subject.replace(Regex("\\s+"), " ").trim().take(300),
        // A name that is itself an address, but another one, is a trick to look like someone else.
        fromName = if ('@' in name && !name.equals(address, ignoreCase = true)) "" else name.take(100),
        fromAddress = address,
        replyTo = replyTo.map { it.lowercase() }.firstOrNull { it != address && it != own && isAddress(it) }.orEmpty(),
        toAddresses = to.map { it.lowercase() }.filter { ' ' !in it && '@' in it }.distinct().take(50).joinToString(" "),
        date = minOf(date, System.currentTimeMillis()),
        mine = folder == MailFolder.SENT || address == own,
        bulk = bulk, seen = seen,
    )
}

internal fun isBulk(unsubscribe: String, list: String, precedence: String) =
    unsubscribe.isNotBlank() || list.isNotBlank() || precedence.trim().lowercase() in setOf("bulk", "list", "junk")

/** A provider's explanation, without its codes. */
internal fun tidy(answer: String): String =
    answer.lineSequence().map { it.trim().replace(Regex("^(\\d{3}[ -])?(\\d\\.\\d{1,3}\\.\\d{1,3} )?"), "").trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" ").take(300)

private val ID = Regex("<([^<>\\s]+)>")
internal fun ids(header: String): List<String> = ID.findAll(header).map { it.groupValues[1] }.toList().ifEmpty { header.trim().takeIf { it.isNotEmpty() && ' ' !in it }?.let(::listOf).orEmpty() }

/** Finds the words and the files in an email, however many layers they are wrapped in. */
internal class BodyReader {
    private val plain = StringBuilder()
    private val html = StringBuilder()
    private val files = mutableListOf<Pair<FoundFile, String>>()

    fun read(message: Part): MailBody {
        look(message, "", 0)
        val page = html.toString().ifBlank { null }
        val text = plain.toString().trim().ifEmpty { page?.let(::htmlToText).orEmpty() }
        // Logos in a signature come as files too. A picture someone put in on purpose is bigger than that.
        val shown = files.filterNot { (file, id) -> id.isNotEmpty() && file.bytes < 20_000 && page?.contains("cid:$id", ignoreCase = true) == true }
        return MailBody(text.take(LONGEST_TEXT), page?.takeIf { it.length <= LONGEST_TEXT }, shown.map { it.first })
    }

    private fun look(part: Part, path: String, depth: Int) {
        if (depth > 10) return
        val name = part.niceName()
        val attached = Part.ATTACHMENT.equals(part.quietDisposition(), ignoreCase = true)
        when {
            part.isMimeType("multipart/*") -> (part.contentOrNull() as? Multipart)?.let { parts ->
                val bodies = (0 until minOf(parts.count, 100)).map { parts.getBodyPart(it) to if (path.isEmpty()) "$it" else "$path.$it" }
                bodies.forEach { (body, at) -> look(body, at, depth + 1) }
            }
            !attached && part.isMimeType("text/plain") && name.isEmpty() -> plain.append(if (plain.isEmpty()) "" else "\n").append(part.words())
            !attached && part.isMimeType("text/html") && name.isEmpty() -> html.append(part.words())
            else -> files += FoundFile(path.ifEmpty { "0" }, safeFileName(name.ifEmpty { part.madeUpName() }), part.type(), part.sizeOnPhone()) to
                part.getHeader("Content-ID")?.firstOrNull().orEmpty().trim().trim('<', '>')
        }
    }

    private fun Part.words(): String {
        val type = try { ContentType(contentType) } catch (_: ParseException) { null }
        val text = decoded(inputStream.use { it.readNBytesUpTo(LONGEST_TEXT * 2) }, type?.getParameter("charset"))
        return if (type?.getParameter("format").equals("flowed", ignoreCase = true)) unwrapped(text, type?.getParameter("delsp").equals("yes", ignoreCase = true)) else text.replace("\r\n", "\n")
    }
}

private fun InputStream.readNBytesUpTo(most: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16_384)
    while (out.size() < most) { val count = read(buffer, 0, minOf(buffer.size, most - out.size())); if (count < 0) break; out.write(buffer, 0, count) }
    return out.toByteArray()
}

/** In the alphabet it says it is in. When it doesn't say, UTF-8 if it can be, or else the usual Western one. */
internal fun decoded(bytes: ByteArray, charset: String?): String {
    val named = charset?.let { try { Charset.forName(MimeUtility.javaCharset(it.trim('"', '\'', ' '))) } catch (_: IllegalArgumentException) { null } }
    if (named != null && named != Charsets.US_ASCII) return String(bytes, named)
    return try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() } catch (_: CharacterCodingException) { String(bytes, Charset.forName("windows-1252")) }
}

/** Some providers can't describe a badly made email piece by piece. The whole of it can still be fetched and taken apart here. */
private fun Message.readable(): Message = try {
    apply { contentType }
} catch (e: MessagingException) {
    if ("BODYSTRUCTURE" !in e.message.orEmpty()) throw e
    MimeMessage(this as MimeMessage)
}

private fun Part.contentOrNull(): Any? = try { content } catch (_: IOException) { null }
private fun Part.quietDisposition(): String? = try { disposition } catch (_: ParseException) { null }
private fun Part.type(): String = contentType.substringBefore(';').trim().lowercase().takeIf { Regex("[a-z0-9.+-]+/[a-z0-9.+-]+").matches(it) } ?: "application/octet-stream"
private fun Part.niceName(): String = try { fileName?.let(MimeUtility::decodeText) } catch (_: MessagingException) { null } catch (_: java.io.UnsupportedEncodingException) { null }.orEmpty()

private fun Part.madeUpName(): String = when {
    isMimeType("message/rfc822") -> "Attached email.eml"
    isMimeType("text/calendar") -> "Invitation.ics"
    isMimeType("image/*") -> "Picture.${type().substringAfter('/').replace("jpeg", "jpg")}"
    isMimeType("application/pdf") -> "Document.pdf"
    else -> "Attachment"
}

/** Files travel as text, which takes a third more than they do. */
private fun Part.sizeOnPhone(): Long = size.toLong().coerceAtLeast(0).let { if ("base64".equals(getHeader("Content-Transfer-Encoding")?.firstOrNull()?.trim(), ignoreCase = true)) it * 3 / 4 else it }

/** The part of an email that [BodyReader] gave the path [path]. */
internal fun Part.partAt(path: String): Part? {
    var part = this
    path.split('.').forEach { step ->
        val parts = (if (part.isMimeType("multipart/*")) part.contentOrNull() as? Multipart else return part.takeIf { path == "0" }) ?: return null
        part = parts.getBodyPart(step.toIntOrNull()?.takeIf { it < parts.count } ?: return null)
    }
    return part
}
