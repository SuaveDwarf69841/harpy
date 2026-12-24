package app.harpy.feature.email

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetup
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread
import org.conscrypt.OkHostnameVerifier

/** Certificates made for the tests, so that the real checks run against servers on this computer. */
object TestCertificates {
    private const val PASSWORD = "changeit"
    private val folder = Files.createTempDirectory("mail-test").toFile().apply { deleteOnExit() }

    /** For "localhost" only. */
    val good: File by lazy { make("good", "localhost") }
    /** Just as well signed, but for another name. */
    val wrongName: File by lazy { make("other", "mail.elsewhere.example") }

    /** Android's own check of a server's name comes from here. A desktop computer has none that can be asked. */
    val names = HostnameVerifier { host, session ->
        OkHostnameVerifier.strictInstance().verify(session.peerCertificates.map { it as X509Certificate }.toTypedArray(), host, session)
    }

    private fun make(name: String, host: String): File {
        val file = File(folder, "$name.p12")
        val tool = File(System.getProperty("java.home"), "bin/keytool").path
        val run = ProcessBuilder(
            tool, "-genkeypair", "-alias", name, "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=$host", "-ext", "SAN=dns:$host",
            "-storetype", "PKCS12", "-keystore", file.path, "-storepass", PASSWORD, "-keypass", PASSWORD,
        ).redirectErrorStream(true).start()
        val said = run.inputStream.readBytes().decodeToString()
        check(run.waitFor() == 0) { said }
        file.deleteOnExit()
        return file
    }

    private fun store(file: File) = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, PASSWORD.toCharArray()) } }

    fun server(file: File): SSLContext = SSLContext.getInstance("TLS").apply {
        init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store(file), PASSWORD.toCharArray()) }.keyManagers, null, null)
    }

    /** What a phone would be if it trusted whoever signed [file]. */
    fun trusting(file: File): SSLSocketFactory = SSLContext.getInstance("TLS").apply {
        init(null, TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store(file)) }.trustManagers, null)
    }.socketFactory

    fun useIn(file: File) {
        System.setProperty("greenmail.tls.keystore.file", file.path)
        System.setProperty("greenmail.tls.keystore.password", PASSWORD)
        System.setProperty("greenmail.tls.key.password", PASSWORD)
    }
}

/** A whole email provider on this computer, encrypted like a real one. */
class LocalMailServer : Closeable {
    private val imap = ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_IMAPS)
    private val smtp = ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_SMTPS)
    val mail: GreenMail

    init {
        TestCertificates.useIn(TestCertificates.good)
        mail = GreenMail(arrayOf(imap, smtp))
        mail.start()
        mail.setUser(ADDRESS, ADDRESS, PASSWORD)
    }

    val incoming get() = MailHost("localhost", mail.imaps.port)
    val outgoing get() = MailHost("localhost", mail.smtps.port)

    fun login(password: String = PASSWORD, outgoing: MailHost = this.outgoing, incoming: MailHost = this.incoming) =
        MailLogin(MailAccount(ADDRESS, MailProvider.OTHER, incoming, outgoing, name = "Willow Harp"), password)

    /** On a phone that trusts whoever signed [trusted]. */
    fun link(login: MailLogin = login(), trusted: File = TestCertificates.good) = ProviderLink(login, TestCertificates.trusting(trusted), TestCertificates.names)

    /** Puts an email, written out in full, in a folder. */
    fun deliver(raw: String, folder: String = "INBOX", seen: Boolean = false) {
        val session = jakarta.mail.Session.getInstance(java.util.Properties())
        val message = jakarta.mail.internet.MimeMessage(session, raw.trimIndent().replace("\r\n", "\n").replace("\n", "\r\n").byteInputStream())
        val user = mail.userManager.getUserByEmail(ADDRESS)
        val flags = jakarta.mail.Flags().apply { if (seen) add(jakarta.mail.Flags.Flag.SEEN) }
        folder(folder).appendMessage(message, flags, java.util.Date())
        checkNotNull(user)
    }

    fun folder(name: String): com.icegreen.greenmail.store.MailFolder {
        val store = mail.managers.imapHostManager
        val user = mail.userManager.getUserByEmail(ADDRESS)
        return store.getFolder(user, name) ?: store.createMailbox(user, name)
    }

    override fun close() = mail.stop()

    companion object {
        const val ADDRESS = "harpist@willow.example"
        const val PASSWORD = "secret words"
    }
}

/** An outgoing server that follows a script, to act out the ways that sending goes wrong. */
class ScriptedSmtp(private val encrypted: Boolean = true, private val certificate: File = TestCertificates.good, private val act: Act) : Closeable {
    enum class Act { ACCEPT, REFUSE_PERSON, REFUSE_EMAIL, DROP_AT_START, DROP_BEFORE_ANSWER, NO_ENCRYPTION, WRONG_PASSWORD }

    private val context = TestCertificates.server(certificate)
    private val server: ServerSocket =
        if (encrypted) context.serverSocketFactory.createServerSocket(0, 5, InetAddress.getByName("127.0.0.1")) else ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    val host = MailHost("localhost", server.localPort, upgrades = !encrypted)

    /** Every line it was told, and whether that was under encryption. */
    val heard = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Boolean>>())
    @Volatile var emails = 0

    init {
        thread(isDaemon = true) { while (!server.isClosed) try { val socket = server.accept(); thread(isDaemon = true) { try { serve(socket) } catch (_: java.io.IOException) { } } } catch (_: java.io.IOException) { } }
    }

    private fun serve(first: Socket) {
        var socket = first
        var safe = encrypted
        fun reader() = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
        fun say(line: String) = socket.getOutputStream().run { write("$line\r\n".toByteArray()); flush() }
        var input = reader()
        say("220 test ESMTP")
        while (true) {
            val line = input.readLine() ?: return
            heard += line to safe
            val command = line.uppercase()
            when {
                command.startsWith("EHLO") -> {
                    say("250-test")
                    if (!safe && act != Act.NO_ENCRYPTION) say("250-STARTTLS")
                    say("250 AUTH PLAIN LOGIN")
                }
                command == "STARTTLS" -> {
                    say("220 go")
                    socket = context.socketFactory.createSocket(socket, null, socket.port, true).apply { (this as javax.net.ssl.SSLSocket).useClientMode = false; (this as javax.net.ssl.SSLSocket).startHandshake() }
                    input = reader()
                    safe = true
                }
                command.startsWith("AUTH PLAIN") -> {
                    if (command == "AUTH PLAIN") { say("334 "); heard += input.readLine() to safe }
                    say(if (act == Act.WRONG_PASSWORD) "535 5.7.8 Username and password not accepted" else "235 ok")
                }
                command.startsWith("MAIL") -> if (act == Act.DROP_AT_START) { socket.close(); return } else say("250 ok")
                command.startsWith("RCPT") -> say(if (act == Act.REFUSE_PERSON) "550 5.1.1 No such person here" else "250 ok")
                command == "DATA" -> {
                    say("354 go")
                    while (true) { val text = input.readLine() ?: return; if (text == ".") break; heard += text to safe }
                    emails++
                    when (act) {
                        Act.DROP_BEFORE_ANSWER -> { socket.close(); return }
                        Act.REFUSE_EMAIL -> say("552 5.3.4 Message too big")
                        else -> say("250 2.0.0 queued")
                    }
                }
                command == "QUIT" -> { say("221 bye"); socket.close(); return }
                else -> say("250 ok")
            }
        }
    }

    override fun close() = server.close()
}
