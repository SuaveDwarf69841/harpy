package app.harpy.feature.email

import app.harpy.feature.email.FakeMicrosoft.Companion.dropped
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
import java.net.UnknownHostException

/** The connection to an Outlook mailbox, against a strict stand-in for Microsoft. */
class GraphLinkTest {
    @get:Rule val folder = TemporaryFolder()
    private val outlook = FakeMicrosoft()
    private val monthAgo get() = System.currentTimeMillis() - 30 * 86_400_000L
    private lateinit var keys: MicrosoftKeys
    private lateinit var link: GraphLink

    @Before fun signIn() {
        val request = SignInRequest.to(SampleMail.OWN, "Willow Harp")
        outlook.sayYes(outlook.microsoft.page(request))
        keys = outlook.microsoft.keys("the-code", request)
        val host = MailHost("graph.example", 443)
        link = outlook.microsoft.link(MailAccount(SampleMail.OWN, MailProvider.MICROSOFT, host, host, name = "Willow Harp")) { fresh ->
            if (fresh) keys = outlook.microsoft.renew(keys.long)
            keys.short
        }
        outlook.asked.clear()
    }

    private fun problem(work: () -> Unit): MailTrouble? = try { work(); null } catch (e: MailTrouble) { e }
    private fun from(name: String, id: String, hoursAgo: Double = 1.0, seen: Boolean = false, answers: String = "") = SampleMail.from(name, "${name.lowercase()}@example.com", "About $id", id, answers, hoursAgo, seen)

    // Reading

    @Test fun bringsInWhatIsNewAndWhatItAnswers() {
        outlook.add(from("Priya", "p1", 5.0, seen = true))
        outlook.add(SampleMail.mine("priya@example.com", "Re: About p1", "p2", "p1", 4.0))
        outlook.add(SampleMail.from("The Website", "forms@host.example", "Enquiry", "f1", "p1 p2", 3.0, bulk = true, replyTo = "Zoe@Example.com"))
        outlook.add(from("Ancient", "old", 24.0 * 90))
        val first = link.arrivals(MailFolder.INBOX, null, monthAgo)
        assertEquals(listOf("p1", "f1"), first.messages.map { it.messageId })
        assertFalse(first.startAgain)
        val (one, form) = first.messages
        assertTrue(one.seen && !one.bulk && !one.mine && one.uid > 0)
        assertEquals("Priya" to "priya@example.com", one.fromName to one.fromAddress)
        assertTrue(form.bulk)
        assertEquals("p1 p2", form.answers)
        assertEquals("zoe@example.com", form.writer)
        assertEquals("p1", link.arrivals(MailFolder.SENT, null, monthAgo).messages.single().also { assertTrue(it.mine) }.answers)

        outlook.add(from("Tom", "t1", 0.1))
        // Rescued from the junk folder, with a date from before the last look. It is still new here.
        outlook.add(from("Marcus", "m1", 100.0))
        val next = link.arrivals(MailFolder.INBOX, first.mark, monthAgo)
        assertTrue(next.messages.map { it.messageId }.containsAll(listOf("t1", "m1")))
        assertFalse(next.messages.any { it.messageId == "old" })
        assertTrue(link.arrivals(MailFolder.INBOX, first.mark!!.copy(validity = 77), monthAgo).startAgain)
    }

    @Test fun looksPastTheFirstPageAfterALongTimeAway() {
        repeat(130) { outlook.add(from("Client", "c$it", 500.0 - it)) }
        val first = link.arrivals(MailFolder.INBOX, null, monthAgo)
        assertEquals((0 until 130).map { "c$it" }, first.messages.map { it.messageId })
        repeat(120) { outlook.add(from("Client", "d$it", 200.0 - it)) }
        outlook.asked.clear()
        val next = link.arrivals(MailFolder.INBOX, first.mark, monthAgo).messages.map { it.messageId }
        assertTrue(next.containsAll((0 until 120).map { "d$it" }))
        assertEquals(3, outlook.asked.size)
        outlook.asked.clear()
        link.arrivals(MailFolder.INBOX, link.arrivals(MailFolder.INBOX, first.mark, monthAgo).mark, monthAgo)
        // Nothing new takes one question.
        assertEquals(4, outlook.asked.size)
    }

    @Test fun managesWithoutTheExtraHeaders() {
        outlook.givesHeaders = false
        outlook.add(from("Priya", "p1", answers = "x"))
        assertEquals("" to "p1", link.arrivals(MailFolder.INBOX, null, monthAgo).messages.single().let { it.answers to it.messageId })
    }

    @Test fun followsWhatOtherAppsDo() {
        val messages = listOf("a", "b'c", "d", "e", "f", "g").mapIndexed { i, id -> from("Priya", id, 10.0 + i).also(outlook::add).copy(id = 40L + i, uid = 1) }
        link.markSeen(messages.take(2), true)
        assertEquals(setOf("<a>", "<b'c>"), outlook.mails.filter { it.seen }.map { it.messageId }.toSet())
        link.markSeen(messages.take(1), false)
        outlook.move("d", "deleteditems")
        outlook.mails.removeAll { it.messageId == "<e>" }
        assertEquals(mapOf(40L to false, 41L to true, 44L to false, 45L to false), link.seen(MailFolder.INBOX, messages))
        assertTrue(link.isInBin("d"))
        assertFalse(link.isInBin("e"))
        // One that is far down the folder hasn't gone.
        repeat(40) { outlook.add(from("Newer", "n$it", 0.5)) }
        assertEquals(mapOf(45L to false), link.seen(MailFolder.INBOX, messages.takeLast(1)))
    }

    @Test fun waitsWhenMicrosoftAsksItTo() {
        val messages = listOf("a", "b").mapIndexed { i, id -> from("Priya", id).also(outlook::add).copy(id = 1L + i, uid = 1) }
        var refused = 0
        outlook.before = { if (it.startsWith("BATCHED PATCH") && refused++ == 0) Web.Reply(429, """{"error":{"code":"ApplicationThrottled","message":"Slow down"}}""", wait = 1) else null }
        link.markSeen(messages, true)
        assertTrue(outlook.mails.all { it.seen })
        outlook.before = { if (it.startsWith("BATCHED")) Web.Reply(500, "{}") else null }
        // An unanswered question about an email must not look like the email has gone.
        assertEquals(MailProblem.BUSY, problem { link.seen(MailFolder.INBOX, listOf(from("Priya", "gone").copy(id = 9))) }?.problem)
    }

    @Test fun findsEverythingWithAClient() {
        outlook.add(from("Priya", "old", 24.0 * 400, seen = true))
        outlook.add(SampleMail.mine("priya@example.com", "Hi", "sent", hoursAgo = 24.0 * 300))
        outlook.add(from("Priya", "filed", 24.0 * 200), folder = "weddings")
        outlook.add(from("Priya", "binned", 24.0 * 100), folder = "deleteditems")
        outlook.add(from("Tom", "other"))
        assertEquals(listOf("old" to MailFolder.INBOX, "sent" to MailFolder.SENT, "filed" to MailFolder.ARCHIVE), link.allWith("priya@example.com").map { it.messageId to it.folder })
    }

    @Test fun readsWordsLayoutAndFiles() {
        val message = from("Priya", "p1")
        outlook.add(message, MailBody("", "<html><body><p>Hi Willow,</p><p>See you at <b>3 pm</b>.</p><img src=\"cid:logo\"></body></html>"))
        val pdf = byteArrayOf(37, 80, 0, -1, -128, 10)
        outlook.mails[0] = outlook.mails[0].copy(
            files = listOf(
                FakeMicrosoft.File("a=", "run/sheet.pdf", "application/pdf", pdf), FakeMicrosoft.File("b=", "logo.png", "image/png", ByteArray(900), inline = true),
                FakeMicrosoft.File("c=", "The venue", "", ByteArray(50), kind = "itemAttachment"), FakeMicrosoft.File("d=", "Shared album", "", ByteArray(50), kind = "referenceAttachment"),
            ),
        )
        val body = link.body(message)
        assertEquals("Hi Willow,\n\nSee you at 3 pm.", body.text)
        assertTrue(body.html!!.contains("<b>3 pm</b>"))
        assertEquals(listOf("application/pdf", "message/rfc822"), body.attachments.map { it.type })
        assertEquals("The venue.eml", body.attachments[1].name)
        assertFalse('/' in body.attachments[0].name)
        // Moving it to another folder doesn't lose it.
        outlook.move("p1", "weddings")
        val out = ByteArrayOutputStream()
        link.save(message, body.attachments[0].part, out)
        assertArrayEquals(pdf, out.toByteArray())
        assertEquals(MailProblem.GONE, problem { link.body(from("Priya", "nowhere")) }?.problem)

        outlook.add(from("Plain", "q1"), MailBody("Just words.\r\n\r\nBye"))
        val plain = link.body(from("Plain", "q1"))
        assertEquals("Just words.\n\nBye", plain.text)
        assertNull(plain.html)
    }

    @Test fun anEmailWithoutAnIdCanStillBeRead() {
        outlook.add(from("Odd", "x"), MailBody("No id"))
        outlook.mails[0] = outlook.mails[0].copy(messageId = "")
        val message = link.arrivals(MailFolder.INBOX, null, monthAgo).messages.single().copy(id = 5)
        assertTrue(message.messageId, message.messageId.startsWith("none-"))
        assertEquals("No id", link.body(message).text)
        link.markSeen(listOf(message), true)
        assertEquals(mapOf(5L to true), link.seen(MailFolder.INBOX, listOf(message)))
    }

    @Test fun getsANewKeyWhenTheOldOneRunsOut() {
        outlook.expire()
        assertNull(problem { link.checkIncoming() })
        assertEquals(1, outlook.asked.count { it == "POST /token" })
        outlook.signOutEveryone()
        assertEquals(MailProblem.SIGNED_OUT, problem { link.checkIncoming() }?.problem)
    }

    @Test fun anAccountWithoutAMailboxSaysSo() {
        outlook.before = { Web.Reply(404, """{"error":{"code":"MailboxNotEnabledForRESTAPI","message":"The mailbox is either inactive, soft-deleted, or is hosted on-premise."}}""") }
        assertEquals(MailProblem.NO_MAILBOX, problem { link.checkIncoming() }?.problem)
        outlook.before = { throw UnknownHostException() }
        assertEquals(MailProblem.OFFLINE, problem { link.checkIncoming() }?.problem)
        outlook.before = { Web.Reply(200, "<html>Sign in to the hotel's Wi-Fi</html>") }
        assertEquals(MailProblem.BUSY, problem { link.arrivals(MailFolder.INBOX, null, monthAgo) }?.problem)
    }

    // Sending

    private fun letter(to: String = "zoe@example.com", files: List<OutgoingFile> = emptyList()) =
        OutgoingMail("letter-1@example.com", listOf(to), "Re: Harp for our wedding ♫", "Hi Zoë,\n\nYes.\n", "a@x b@x", files)

    private fun drafts() = outlook.mails.filter { it.folder == "drafts" }
    private fun sent() = outlook.mails.filter { it.folder == "sentitems" }

    @Test fun sendsWithFilesBigAndSmall() {
        val small = folder.newFile("small").apply { writeBytes(ByteArray(1_000) { it.toByte() }) }
        val big = folder.newFile("big").apply { writeBytes(ByteArray(8_000_000) { (it / 7).toByte() }) }
        link.send(letter(files = listOf(OutgoingFile("Quote Q-0001 café.pdf", "application/pdf", small), OutgoingFile("Photos.pdf", "application/pdf", big))))
        val sent = sent().single()
        assertTrue(drafts().isEmpty())
        assertEquals("<letter-1@example.com>", sent.messageId)
        assertEquals("Re: Harp for our wedding ♫", sent.subject)
        assertEquals("Willow Harp" to SampleMail.OWN, sent.from)
        assertEquals("Hi Zoë,\n\nYes.\n", sent.body.replace("\r\n", "\n"))
        assertEquals("<b@x>", sent.headers["String 0x1042"])
        assertEquals("<a@x> <b@x>", sent.headers["String 0x1039"]!!.replace(Regex("\\s+"), " "))
        assertEquals(listOf("Quote Q-0001 café.pdf", "Photos.pdf"), sent.files.map { it.name })
        assertArrayEquals(small.readBytes(), sent.files[0].bytes)
        assertArrayEquals(big.readBytes(), sent.files[1].bytes)
        assertTrue(link.isInSent("letter-1@example.com"))
    }

    @Test fun aRefusalIsNotSentAndLeavesNoDraft() {
        val refused = problem { link.send(letter("nobody@example.com")) }!!
        assertEquals(MailProblem.REFUSED to "At least one recipient isn't valid.", refused.problem to refused.detail)
        assertTrue(outlook.mails.isEmpty())
        val file = OutgoingFile("a.pdf", "application/pdf", folder.newFile().apply { writeText("pdf") })
        outlook.before = { if (it.endsWith("/attachments")) Web.Reply(413, """{"error":{"code":"ErrorMessageSizeExceeded","message":"The message exceeds the maximum supported size."}}""") else null }
        assertEquals("The message exceeds the maximum supported size.", problem { link.send(letter(files = listOf(file))) }?.detail)
        assertTrue(outlook.mails.isEmpty())
        // An address that no mail server would take never leaves the phone.
        outlook.asked.clear()
        assertEquals(MailProblem.REFUSED, problem { link.send(letter("zoe..marlow@example.com")) }?.problem)
        assertFalse(outlook.asked.any { it.startsWith("POST") })
    }

    @Test fun losingTheConnectionBeforeTheEndIsNotSent() {
        outlook.before = { if (it == "POST /me/messages") dropped() else null }
        assertEquals(MailProblem.OFFLINE, problem { link.send(letter()) }?.problem)
        val file = OutgoingFile("a.pdf", "application/pdf", folder.newFile().apply { writeText("pdf") })
        outlook.before = { if (it.endsWith("/attachments")) dropped() else null }
        assertEquals(MailProblem.OFFLINE, problem { link.send(letter(files = listOf(file))) }?.problem)
        outlook.before = { if (it.endsWith("/send")) throw UnknownHostException() else null }
        assertEquals(MailProblem.OFFLINE, problem { link.send(letter()) }?.problem)
        outlook.before = { null }
        assertTrue(outlook.mails.isEmpty())
    }

    @Test fun anUnclearEndIsUnsureAndNeverRepeated() {
        var offline = false
        outlook.before = { if (offline || it.endsWith("/send")) { offline = true; dropped() } else null }
        assertEquals(MailProblem.UNSURE, problem { link.send(letter()) }?.problem)
        assertEquals(1, outlook.asked.count { it.endsWith("/send") })
        outlook.before = { if (it.endsWith("/send")) Web.Reply(503, "") else null }
        assertEquals(MailProblem.UNSURE, problem { link.send(letter()) }?.problem)
        // The harpist decides to send it again. The draft that was left behind is replaced.
        assertEquals(1, drafts().size)
        outlook.before = { null }
        link.send(letter())
        assertEquals(0 to 1, drafts().size to sent().size)
    }

    @Test fun anAnswerThatGotLostIsCleared() {
        // Microsoft sends it, and then the connection drops. It is no longer a draft, so it went.
        outlook.before = { if (it.endsWith("/send")) { outlook.mails.replaceAll { mail -> mail.copy(folder = "sentitems") }; dropped() } else null }
        assertNull(problem { link.send(letter()) })
        assertEquals(1, sent().size)
    }

    // The sign-in page

    @Test fun thePageAsksForTheRightThings() {
        assertTrue(Microsoft().registered && MicrosoftApp.ID.matches(Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")))
        val page = outlook.microsoft.page(SignInRequest("the state", "proof", "kate+harp@outlook.com", ""))
        assertTrue(page, "login_hint=kate%2Bharp%40outlook.com" in page && "state=the%20state" in page && "offline_access" in page && "Mail.Send" in page)
        assertTrue(page, "redirect_uri=msauth%3A%2F%2Fapp.harpy.business%2FUgGkEQtStXdIwP6vCf7PAGbnPAI%253D" in page)
        assertFalse(page, "proof" in page)
        // Only whoever opened the page can collect the keys.
        val other = SignInRequest.to("kate@outlook.com", "")
        assertEquals(MailProblem.SIGNED_OUT, problem { outlook.microsoft.keys("the-code", other) }?.problem)
        assertEquals("AADSTS70000: The provided value is not valid.", problem { outlook.microsoft.keys("the-code", other) }?.detail)
    }
}
