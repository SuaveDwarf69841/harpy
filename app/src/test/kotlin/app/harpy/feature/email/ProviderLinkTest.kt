package app.harpy.feature.email

import app.harpy.feature.email.LocalMailServer.Companion.ADDRESS
import app.harpy.feature.email.ScriptedSmtp.Act
import org.conscrypt.Conscrypt
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.security.Security
import javax.net.ssl.SSLSocketFactory

/**
 * The real connection against real servers on this computer, encryption and all. It is encrypted by
 * Conscrypt, as it is on Android, because the desktop's own version is stricter and would hide a mistake.
 */
class ProviderLinkTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var server: LocalMailServer
    private val monthAgo get() = System.currentTimeMillis() - 30 * 86_400_000L

    private var added = -1

    @Before fun start() {
        added = Security.insertProviderAt(Conscrypt.newProvider(), 1)
        server = LocalMailServer()
    }

    @After fun stop() {
        server.close()
        if (added > 0) Security.removeProvider("Conscrypt")
    }

    private fun problem(work: () -> Unit): MailTrouble? = try { work(); null } catch (e: MailTrouble) { e }

    private fun deliverEnquiry(folder: String = "INBOX") = server.deliver(
        """
        From: =?UTF-8?Q?Zo=C3=AB_Marlow?= <Zoe@Example.com>
        To: $ADDRESS, "Sam, the planner" <sam@example.com>
        Reply-To: zoe.home@example.com
        Subject: =?UTF-8?B?SGFycCBmb3Igb3VyIHdlZGRpbmcg4pml?=
        Message-ID: <enquiry-1@example.com>
        Date: Tue, 1 Dec 2026 09:00:00 +0800
        MIME-Version: 1.0
        Content-Type: multipart/mixed; boundary="outer"

        --outer
        Content-Type: multipart/alternative; boundary="inner"

        --inner
        Content-Type: text/plain; charset=UTF-8
        Content-Transfer-Encoding: quoted-printable

        Are you free on 14 February? It=E2=80=99s at the caf=C3=A9.
        --inner
        Content-Type: text/html; charset=UTF-8

        <p>Are you free on 14 February?</p><img src="cid:logo"><img src="cid:venue">
        --inner--
        --outer
        Content-Type: application/pdf; name="run sheet.pdf"
        Content-Disposition: attachment; filename="run sheet.pdf"
        Content-Transfer-Encoding: base64

        ${java.util.Base64.getEncoder().encodeToString("%PDF-hello".toByteArray())}
        --outer
        Content-Type: image/png; name="logo.png"
        Content-ID: <logo>
        Content-Disposition: inline
        Content-Transfer-Encoding: base64

        AAAA
        --outer--
        """, folder,
    )

    @Test fun readsWhatArrived() {
        deliverEnquiry()
        server.link().use { link ->
            val arrived = link.arrivals(MailFolder.INBOX, null, monthAgo)
            val email = arrived.messages.single()
            assertEquals("Zoë Marlow", email.fromName)
            assertEquals("zoe@example.com", email.fromAddress)
            assertEquals("zoe.home@example.com", email.writer)
            assertEquals(listOf(ADDRESS, "sam@example.com"), email.recipients)
            assertEquals("Harp for our wedding ♥", email.subject)
            assertEquals("enquiry-1@example.com", email.messageId)
            assertFalse(email.seen)

            val body = link.body(email)
            assertEquals("Are you free on 14 February? It’s at the café.", body.text)
            assertTrue(body.html!!.contains("cid:logo"))
            // The little logo isn't worth showing as a file.
            assertEquals(listOf("run sheet.pdf"), body.attachments.map { it.name })
            assertEquals("application/pdf", body.attachments.single().type)

            val out = ByteArrayOutputStream()
            link.save(email, body.attachments.single().part, out)
            assertArrayEquals("%PDF-hello".toByteArray(), out.toByteArray())
        }
        // Reading it here must not mark it as read in the harpist's other apps.
        server.link().use { link -> assertEquals(listOf(false), link.arrivals(MailFolder.INBOX, null, monthAgo).messages.map { it.seen }) }
    }

    @Test fun onlyFetchesWhatIsNew() {
        deliverEnquiry()
        val first = server.link().use { it.arrivals(MailFolder.INBOX, null, monthAgo) }
        server.link().use { assertEquals(emptyList<MailMessage>(), it.arrivals(MailFolder.INBOX, first.mark, monthAgo).messages) }
        server.deliver("From: tom@example.com\nTo: $ADDRESS\nSubject: Lesson\nMessage-ID: <two@example.com>\nReferences: <a@x> <b@x>\nList-Unsubscribe: <https://example.com>\n\nHi")
        server.link().use {
            val email = it.arrivals(MailFolder.INBOX, first.mark, monthAgo).messages.single()
            assertEquals("two@example.com", email.messageId)
            assertEquals("a@x b@x", email.answers)
            assertTrue(email.bulk)
            val restarted = it.arrivals(MailFolder.INBOX, first.mark!!.copy(validity = 1), monthAgo)
            assertTrue(restarted.startAgain)
            assertEquals(2, restarted.messages.size)
        }
    }

    @Test fun followsWhatOtherAppsDo() {
        deliverEnquiry()
        server.deliver("From: tom@example.com\nTo: $ADDRESS\nSubject: Lesson\nMessage-ID: <two@example.com>\n\nHi")
        server.link().use { link ->
            // As they would be once they are on the phone, with numbers of its own.
            val (one, two) = link.arrivals(MailFolder.INBOX, null, monthAgo).messages.mapIndexed { i, message -> message.copy(id = 40L + i) }
            link.markSeen(listOf(two), true)
            assertEquals(mapOf(40L to false, 41L to true), link.seen(MailFolder.INBOX, listOf(one, two, one.copy(id = 42, uid = 999))))
            link.markSeen(listOf(two), false)
            assertEquals(mapOf(41L to false), link.seen(MailFolder.INBOX, listOf(two)))
        }
    }

    @Test fun findsAnEmailThatWasMovedAndKnowsTheBin() {
        deliverEnquiry()
        val email = server.link().use { it.arrivals(MailFolder.INBOX, null, monthAgo) }.messages.single()
        server.folder("INBOX").deleteAllMessages()
        server.link().use { assertEquals(MailProblem.GONE, problem { it.body(email) }?.problem) }
        deliverEnquiry("Archive")
        server.link().use { link ->
            assertTrue(link.body(email).text.startsWith("Are you free"))
            assertFalse(link.isInBin(email.messageId))
        }
        deliverEnquiry("Trash")
        server.link().use { assertTrue(it.isInBin(email.messageId)) }
    }

    @Test fun findsEverythingWithOnePerson() {
        deliverEnquiry("Archive")
        server.deliver("From: $ADDRESS\nTo: zoe@example.com\nSubject: Re: Harp\nMessage-ID: <mine@example.com>\n\nYes", "Sent", seen = true)
        server.deliver("From: tom@example.com\nTo: $ADDRESS\nSubject: Ask zoe@example.com\nMessage-ID: <two@example.com>\n\nHi")
        val found = server.link().use { it.allWith("zoe@example.com") }
        assertEquals(setOf("enquiry-1@example.com" to false, "mine@example.com" to true), found.map { it.messageId to it.mine }.toSet())
    }

    @Test fun oddEmailsAreStillRead() {
        server.deliver("Subject: No sender or id\nContent-Type: text/plain; charset=nonsense\n\nHello")
        server.deliver("From: \"boss@bank.example\" <thief@example.com>\nTo: undisclosed-recipients:;\nSubject: Hi\nMessage-ID: <odd@example.com>\nContent-Type: multipart/mixed\n\nno boundary at all")
        server.link().use { link ->
            val (blank, odd) = link.arrivals(MailFolder.INBOX, null, monthAgo).messages
            assertTrue(blank.messageId, blank.messageId.startsWith("none-"))
            assertEquals("Hello", link.body(blank).text)
            // A name that is somebody else's address is not repeated.
            assertEquals("", odd.fromName)
            link.body(odd)
        }
    }

    private fun letter(vararg files: OutgoingFile) =
        OutgoingMail("new-1@willow.example", listOf("zoe@example.com", "sam@example.com"), "Your quote – café", "Hi Zoë,\n\nYes, I'm free.\n", "a@x b@x", files.toList())

    @Test fun sendsAnEmailWithAFile() {
        val pdf = folder.newFile("q.pdf").apply { writeBytes(ByteArray(100_000) { it.toByte() }) }
        server.link().use { it.send(letter(OutgoingFile("Quote – Zoë.pdf", "application/pdf", pdf))) }
        assertTrue(server.mail.waitForIncomingEmail(5000, 2))
        val got = server.mail.receivedMessages.first()
        assertEquals("<new-1@willow.example>", got.messageID)
        assertEquals("Your quote – café", got.subject)
        assertEquals("Willow Harp <$ADDRESS>", got.from.single().toString())
        assertEquals("<b@x>", got.getHeader("In-Reply-To").single())
        assertEquals("<a@x> <b@x>", got.getHeader("References").single())
        val body = BodyReader().read(got)
        assertEquals("Hi Zoë,\n\nYes, I'm free.", body.text)
        assertEquals("Quote – Zoë.pdf", body.attachments.single().name)
        val out = ByteArrayOutputStream()
        got.partAt(body.attachments.single().part)!!.inputStream.copyTo(out)
        assertArrayEquals(pdf.readBytes(), out.toByteArray())
        // Nothing about the phone goes along.
        val raw = ByteArrayOutputStream().also(got::writeTo).toString()
        assertFalse(raw.contains(java.net.InetAddress.getLocalHost().hostName))
    }

    @Test fun keepsACopyInTheSentFolder() {
        server.folder("Sent")
        server.link().use { link ->
            assertFalse(link.isInSent("new-1@willow.example"))
            link.keepInSent(letter())
            assertTrue(link.isInSent("new-1@willow.example"))
            assertTrue(link.arrivals(MailFolder.SENT, null, monthAgo).messages.single().let { it.mine && it.seen })
        }
    }

    @Test fun headersCannotBeSlippedInThroughASubject() {
        ScriptedSmtp(act = Act.ACCEPT).use { smtp ->
            server.link(server.login(outgoing = smtp.host)).use { it.send(letter().copy(subject = "Hi\r\nBcc: spy@example.com")) }
            assertTrue(smtp.heard.none { it.first.startsWith("Bcc", ignoreCase = true) })
        }
    }

    // The provider's identity, and the password

    @Test fun aWrongPasswordIsSaidPlainly() {
        assertEquals(MailProblem.WRONG_PASSWORD, server.link(server.login("wrong")).use { problem { it.checkIncoming() } }?.problem)
        ScriptedSmtp(act = Act.WRONG_PASSWORD).use { smtp ->
            val trouble = server.link(server.login(outgoing = smtp.host)).use { problem { it.checkOutgoing() } }!!
            assertEquals(MailProblem.WRONG_PASSWORD, trouble.problem)
            assertEquals("Username and password not accepted", trouble.detail)
        }
    }

    @Test fun aServerThatCannotProveWhoItIsNeverGetsThePassword() {
        // Nobody the phone trusts signed for it.
        ScriptedSmtp(act = Act.ACCEPT).use { smtp ->
            val stranger = ProviderLink(server.login(outgoing = smtp.host), SSLSocketFactory.getDefault() as SSLSocketFactory, TestCertificates.names)
            assertEquals(MailProblem.NOT_SAFE, stranger.use { problem { it.checkOutgoing() } }?.problem)
            assertEquals(MailProblem.NOT_SAFE, stranger.use { problem { it.checkIncoming() } }?.problem)
            assertTrue(smtp.heard.isEmpty())
        }
        // Properly signed, but for somebody else's name.
        ScriptedSmtp(certificate = TestCertificates.wrongName, act = Act.ACCEPT).use { smtp ->
            val link = server.link(server.login(outgoing = smtp.host), TestCertificates.wrongName)
            assertEquals(MailProblem.NOT_SAFE, link.use { problem { it.checkOutgoing() } }?.problem)
            assertTrue(smtp.heard.isEmpty())
        }
    }

    @Test fun aPlainConnectionIsEncryptedBeforeThePassword() {
        ScriptedSmtp(encrypted = false, act = Act.ACCEPT).use { smtp ->
            server.link(server.login(outgoing = smtp.host)).use { it.send(letter()) }
            assertEquals(1, smtp.emails)
            assertTrue(smtp.heard.filter { !it.second }.all { it.first.startsWith("EHLO") || it.first == "STARTTLS" })
        }
        ScriptedSmtp(encrypted = false, act = Act.NO_ENCRYPTION).use { smtp ->
            val trouble = server.link(server.login(outgoing = smtp.host)).use { problem { it.send(letter()) } }
            assertEquals(MailProblem.NOT_SAFE, trouble?.problem)
            assertTrue(smtp.heard.none { it.first.startsWith("AUTH") || it.first.startsWith("MAIL") })
        }
        ScriptedSmtp(encrypted = false, certificate = TestCertificates.wrongName, act = Act.ACCEPT).use { smtp ->
            val link = server.link(server.login(outgoing = smtp.host), TestCertificates.wrongName)
            assertEquals(MailProblem.NOT_SAFE, link.use { problem { it.send(letter()) } }?.problem)
            assertTrue(smtp.heard.none { it.first.startsWith("AUTH") })
        }
    }

    @Test fun noServerIsBeingOffline() {
        val nowhere = MailHost("localhost", java.net.ServerSocket(0).use { it.localPort })
        assertEquals(MailProblem.OFFLINE, server.link(server.login(outgoing = nowhere, incoming = nowhere)).use { problem { it.checkIncoming() } }?.problem)
        assertEquals(MailProblem.OFFLINE, server.link(server.login(outgoing = nowhere)).use { problem { it.send(letter()) } }?.problem)
    }

    // Knowing whether it went

    private fun sendTo(act: Act): Pair<MailTrouble?, Int> = ScriptedSmtp(act = act).use { smtp ->
        server.link(server.login(outgoing = smtp.host)).use { problem { it.send(letter()) } } to smtp.emails
    }

    @Test fun aRefusalIsNotSent() {
        val (person, none) = sendTo(Act.REFUSE_PERSON)
        assertEquals(MailProblem.REFUSED, person?.problem)
        assertEquals("zoe@example.com: No such person here", person?.detail)
        assertEquals(0, none)
        val (email, _) = sendTo(Act.REFUSE_EMAIL)
        assertEquals(MailProblem.REFUSED, email?.problem)
        assertEquals("Message too big", email?.detail)
    }

    @Test fun aDropBeforeItLeftIsNotSentButOneAtTheEndIsUnsure() {
        val (early, none) = sendTo(Act.DROP_AT_START)
        assertEquals(MailProblem.OFFLINE, early?.problem)
        assertEquals(0, none)
        val (late, one) = sendTo(Act.DROP_BEFORE_ANSWER)
        assertEquals(MailProblem.UNSURE, late?.problem)
        // The library must not quietly try again.
        assertEquals(1, one)
        assertNull(sendTo(Act.ACCEPT).first)
    }

    @Test fun thePasswordStaysOutOfWords() {
        assertFalse(server.login().toString().contains(LocalMailServer.PASSWORD))
        val trouble = server.link(server.login("wrong words")).use { problem { it.checkIncoming() } }!!
        assertFalse(generateSequence<Throwable>(trouble) { it.cause }.any { it.message.orEmpty().contains("wrong words") })
    }
}
