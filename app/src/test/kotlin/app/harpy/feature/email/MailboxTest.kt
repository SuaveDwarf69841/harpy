package app.harpy.feature.email

import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import app.harpy.SampleData
import app.harpy.TestHarpyApp
import app.harpy.data.ClientContact
import app.harpy.data.DocumentStatus
import app.harpy.feature.backup.attachments
import app.harpy.insert
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CountDownLatch

/** Everything between the provider and the screens, with a provider that exists only in memory. */
@RunWith(RobolectricTestRunner::class)
class MailboxTest {
    private val app: TestHarpyApp = ApplicationProvider.getApplicationContext()
    private val provider = app.provider
    private val mail = app.mail

    private fun run(work: suspend () -> Unit) = runBlocking { withTimeout(8_000) { mail.ready(); work() } }
    private suspend fun until(check: (MailState) -> Boolean): MailState = mail.state.first(check)
    private suspend fun connect(address: String = SampleMail.OWN, kind: MailProvider = MailProvider.GOOGLE, password: String = "right") = mail.connect(address, password, kind, "Willow Harp")

    /** Connected, with everything in and the client's texts read. */
    private suspend fun connected(kind: MailProvider = MailProvider.GOOGLE) {
        app.db.insert(SampleData.create())
        SampleMail.fill(provider)
        assertNull(connect(kind = kind))
        until { state -> state.checkedAt > 0 && !state.checking && state.messages.size == 6 && state.messages.count { it.downloaded } == 4 }
    }

    private suspend fun draft(to: String = "priya@example.com", text: String = "Hello", invoiceId: Long? = null, files: List<OutgoingFile> = emptyList()): Long =
        mail.startDraft(MailDraft(invoiceId = invoiceId), files).also { mail.save(it, to, "Hi", text) }

    /** Starts Harpy again on the same phone. */
    private suspend fun restarted(): Mailbox = provider.mailbox(app) { app.db }.also { it.start() }

    @Test fun connectingBringsInRecentEmailAndOnlyClientsTexts() = run {
        provider.add(SampleMail.from("Old", "old@example.com", "Years ago", "old", hoursAgo = 24.0 * 100))
        connected()
        val state = mail.state.value
        assertFalse(state.messages.any { it.messageId == "old" })
        // The newsletter and the stranger stay with the provider until they're opened.
        assertEquals(setOf("n1", "m1"), state.messages.filter { !it.downloaded }.map { it.messageId }.toSet())
        assertEquals("Harp for our wedding", state.conversations.first().subject)
        assertEquals(3, state.conversations.first().emails.size)
        assertTrue(state.messages.first { it.messageId == "p3" }.preview.startsWith("Wonderful, thank you!"))
    }

    @Test fun aWrongPasswordKeepsNothing() = run {
        assertEquals(MailProblem.WRONG_PASSWORD, connect(password = "wrong")?.problem)
        assertFalse(mail.state.value.connected)
        assertNull(restarted().state.value.account)
        // It isn't tried on one server after another.
        provider.hostsAsked.clear()
        connect("kate@willow.example", MailProvider.OTHER, "wrong")
        assertEquals(1, provider.hostsAsked.size)
    }

    @Test fun findsTheServersOfABusinessAddress() = run {
        provider.servers = listOf("mx.host.example")
        assertEquals(MailProvider.OTHER, mail.identify("kate@willow.example"))
        provider.hosts = setOf("mx.host.example:993", "smtp.willow.example:587")
        assertNull(connect("kate@willow.example", MailProvider.OTHER))
        val account = mail.state.value.account!!
        assertEquals(MailHost("mx.host.example", 993) to MailHost("smtp.willow.example", 587), account.incoming to account.outgoing)
        assertTrue(account.outgoing.upgrades)
        provider.servers = listOf("aspmx.l.google.com")
        assertEquals(MailProvider.GOOGLE, mail.identify("kate@willow.example"))
        provider.hosts = emptySet()
        assertEquals(MailProblem.NO_SERVER, connect("kate@elsewhere.example", MailProvider.OTHER)?.problem)
    }

    @Test fun theSignInSurvivesARestartAndIsNeverInPlainSight() = run {
        connected()
        val again = restarted()
        assertEquals(SampleMail.OWN, again.state.value.account?.address)
        assertEquals(6, again.state.value.messages.size)
        app.dataDir.walkTopDown().filter { it.isFile }.forEach { file ->
            assertFalse(file.path, String(file.readBytes(), Charsets.ISO_8859_1).contains("\"password\""))
        }
    }

    @Test fun nothingAboutEmailIsBackedUp() = run {
        connected()
        val id = draft(files = listOf(OutgoingFile("a.pdf", "application/pdf", File(app.cacheDir, "a.pdf").apply { writeText("pdf") })))
        assertNotNull(mail.state.value.drafts.single { it.id == id })
        assertTrue(attachments(app.filesDir).isEmpty())
        // Harpy's own backups copy filesDir and this database. Android's copy neither when they are in noBackupFilesDir.
        val tables = app.db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master").use { rows -> generateSequence { if (rows.moveToNext()) rows.getString(0) else null }.toList() }
        assertTrue(tables.none { it.startsWith("draft") || it == "messages" })
        assertTrue(File(app.noBackupFilesDir, "mail/mail.db").exists())
        assertFalse(app.databaseList().any { "mail" in it })
    }

    @Test fun followsWhatHappensInOtherApps() = run {
        connected()
        provider.markSeen(listOf(mail.state.value.messages.first { it.messageId == "p3" }.uid), true)
        provider.take("h1") // Archived elsewhere, and from a client.
        provider.take("m1") // Archived, but not from a client.
        provider.take("p1").also { provider.bin += "p1" }
        mail.checkNow()
        val state = until { it.messages.size == 4 }
        assertTrue(state.messages.first { it.messageId == "p3" }.seen)
        assertEquals(MailFolder.ARCHIVE, state.messages.first { it.messageId == "h1" }.folder)
        assertEquals(setOf("p2", "p3", "h1", "n1"), state.messages.map { it.messageId }.toSet())
    }

    @Test fun everybodyThereIsToReachCountsAsTheirClient() = run {
        app.db.insert(SampleData.create().copy(clientContacts = listOf(ClientContact(1, 1, "Marcus Bell", "Father", email = "Marcus@example.com"))))
        SampleMail.fill(provider)
        assertNull(connect())
        // The text of his email comes in by itself, and it stays here once it is archived elsewhere.
        until { state -> state.checkedAt > 0 && !state.checking && state.messages.any { it.messageId == "m1" && it.downloaded } }
        provider.take("m1")
        mail.checkNow()
        assertEquals(MailFolder.ARCHIVE, until { state -> state.messages.none { it.messageId == "m1" && it.folder == MailFolder.INBOX } }.messages.first { it.messageId == "m1" }.folder)
    }

    @Test fun aRenumberedMailboxGivesNoDoubles() = run {
        connected()
        val fetched = provider.bodiesFetched
        provider.validity = 2
        assertTrue(mail.checkNow().isEmpty())
        assertEquals(6, mail.state.value.messages.size)
        assertEquals(fetched, provider.bodiesFetched)
    }

    @Test fun beingOfflineLosesNothing() = run {
        connected()
        provider.trouble = MailProblem.OFFLINE
        mail.checkNow()
        assertEquals(MailProblem.OFFLINE, mail.state.value.trouble?.problem)
        assertEquals(6, mail.state.value.messages.size)
        assertFalse(mail.state.value.checking)
        provider.trouble = null
        mail.checkNow()
        assertNull(mail.state.value.trouble)
    }

    @Test fun readingIsToldToTheProvider() = run {
        connected()
        mail.markSeen(mail.state.value.messages.filter { it.messageId == "p3" }, true).join()
        assertTrue(provider.isSeen("p3"))
        until { state -> state.messages.first { it.messageId == "p3" }.seen }
    }

    @Test fun findsAClientsOlderEmailWhenAsked() = run {
        provider.add(SampleMail.from("Priya", "priya@example.com", "Our engagement party", "old", hoursAgo = 24.0 * 400), folder = MailFolder.ARCHIVE)
        connected()
        assertEquals(1, mail.findOlder(listOf("Priya@example.com")).getOrThrow())
        until { state -> state.messages.any { it.messageId == "old" && it.downloaded } }
        assertEquals(0, mail.findOlder(listOf("priya@example.com")).getOrThrow())
    }

    @Test fun opensAnAttachedFileOnlyWhenAsked() = run {
        connected()
        val message = mail.state.value.messages.first { it.messageId == "p3" }
        val file = mail.fetch(mail.attachments(listOf(message.id)).getValue(message.id).first()).getOrThrow()
        assertEquals("Run sheet.pdf", file.name)
        assertEquals("file 1 of p3", file.readText())
    }

    // Sending

    @Test fun sendsOnceAndKeepsItInTheConversation() = run {
        connected()
        val pdf = File(app.cacheDir, "INV.pdf").apply { writeText("pdf") }
        val id = draft(invoiceId = 4, files = listOf(OutgoingFile("INV-0004.pdf", "application/pdf", pdf)))
        pdf.delete() // The draft has its own copy.
        var words = ""
        provider.onSend = { words = it.files.single().file.readText() }
        val (one, two) = mail.send(id) to mail.send(id)
        assertSame(one, two)
        assertNull(one.await())
        assertEquals("pdf", words)
        assertEquals(listOf("priya@example.com"), provider.sent.single().to)
        val state = until { state -> state.drafts.isEmpty() && state.messages.any { it.folder == MailFolder.SENT && it.subject == "Hi" } }
        assertTrue(state.files.isEmpty())
        assertTrue(MailDb.outbox(app).list()!!.isEmpty())
        assertEquals(DocumentStatus.SENT, app.db.load().invoice(4)!!.status)
        // The provider's own copy is the same email, and now it lists the file.
        mail.checkNow()
        val sent = until { state -> state.messages.any { it.subject == "Hi" && it.uid > 0 } }.messages.single { it.subject == "Hi" }
        assertEquals(listOf("INV-0004.pdf"), mail.attachments(listOf(sent.id))[sent.id]?.map { it.name })
    }

    @Test fun addsACopyToSentForProvidersThatDoNot() = run {
        connected(MailProvider.TELSTRA)
        assertNull(mail.send(draft()).await())
        while (provider.ids(MailFolder.SENT).size < 2) delay(10)
        assertEquals(provider.sent.single().messageId, provider.ids(MailFolder.SENT).last())
    }

    @Test fun anEmailThatWasTurnedDownWaitsForTheHarpist() = run {
        connected()
        provider.onSend = { throw MailTrouble(MailProblem.REFUSED, "Too many emails today") }
        val id = draft(invoiceId = 4)
        assertEquals(MailProblem.REFUSED, mail.send(id).await()?.problem)
        val failed = mail.state.value.drafts.single()
        assertEquals(DraftState.FAILED, failed.state)
        assertTrue(failed.problem.contains("Too many emails today"))
        assertEquals(DocumentStatus.DRAFT, app.db.load().invoice(4)!!.status)
        provider.onSend = {}
        mail.checkNow()
        assertTrue("Nothing is sent again by itself", provider.sent.isEmpty())
        assertNull(mail.send(id).await())
        assertEquals(failed.messageId, provider.sent.single().messageId)
    }

    @Test fun aLostConnectionIsNeverSentTwiceByItself() = run {
        connected()
        provider.onSend = { throw MailTrouble(MailProblem.UNSURE) }
        val id = draft()
        assertEquals(MailProblem.UNSURE, mail.send(id).await()?.problem)
        provider.onSend = {}
        mail.checkNow()
        mail.save(id, "priya@example.com", "Hi", "Changed")
        assertEquals(DraftState.UNSURE, mail.state.value.drafts.single().state)
        assertTrue(provider.sent.isEmpty())
        mail.wasSent(mail.state.value.drafts.single()).join()
        assertTrue(until { it.drafts.isEmpty() }.messages.any { it.subject == "Hi" })
        assertTrue(provider.sent.isEmpty())
    }

    @Test fun anUnsureEmailIsSettledByTheProvidersOwnCopy() = run {
        connected()
        provider.onSend = { mail ->
            provider.add(SampleMail.mine("priya@example.com", "Hi", mail.messageId))
            throw MailTrouble(MailProblem.UNSURE)
        }
        mail.send(draft(invoiceId = 4)).await()
        assertEquals(1, mail.state.value.drafts.size)
        mail.checkNow()
        assertEquals(1, until { it.drafts.isEmpty() }.messages.count { it.subject == "Hi" })
        assertEquals(DocumentStatus.SENT, app.db.load().invoice(4)!!.status)
    }

    @Test fun beingClosedHalfWayThroughLeavesItUnsure() = run {
        connected()
        val hold = CountDownLatch(1)
        val started = CountDownLatch(1)
        provider.onSend = { started.countDown(); hold.await(); throw MailTrouble(MailProblem.OFFLINE) }
        val id = draft()
        val going = mail.send(id)
        started.await()
        assertEquals(DraftState.UNSURE, restarted().state.value.drafts.single { it.id == id }.state)
        hold.countDown()
        going.await()
    }

    @Test fun aDraftThatWasNeverTouchedIsForgotten() = run {
        connected()
        val touched = draft()
        mail.startDraft(MailDraft(sendTo = "tom@example.com"))
        assertEquals(listOf(touched), restarted().state.value.drafts.map { it.id })
    }

    @Test fun aFileThatIsTooBigIsTurnedAway() = run {
        connected()
        val big = File(app.cacheDir, "big.mp4").apply { java.io.RandomAccessFile(this, "rw").use { it.setLength(19_000_000) } }
        val id = draft()
        assertEquals(FileProblem.TOO_BIG, mail.attach(id, OutgoingFile("big.mp4", "video/mp4", big)))
        assertTrue(MailDb.outbox(app).list()!!.isEmpty())
        assertEquals(FileProblem.UNREADABLE, mail.attach(id, android.net.Uri.parse("content://nowhere/1")))
    }

    // Leaving and moving

    @Test fun disconnectingTakesEverythingOffThePhone() = run {
        connected()
        draft(files = listOf(OutgoingFile("a.pdf", "application/pdf", File(app.cacheDir, "a.pdf").apply { writeText("pdf") })))
        mail.disconnect()
        assertEquals(MailState(ready = true), mail.state.value)
        assertFalse(File(app.noBackupFilesDir, "mail/login").exists())
        assertTrue(MailDb.outbox(app).list()!!.isEmpty())
        assertNull(restarted().state.value.account)
        // The provider still has all of it.
        assertEquals(5, provider.ids(MailFolder.INBOX).size)
        assertNull(connect())
        assertTrue(until { it.messages.size == 6 }.drafts.isEmpty())
    }

    @Test fun anotherAccountDoesNotShowTheFirstOnesEmail() = run {
        connected()
        provider.take("p1")
        assertNull(connect("second@example.com"))
        until { state -> !state.checking && state.messages.size == 5 }
        assertTrue(mail.state.value.messages.none { it.messageId == "p1" })
    }

    @Test fun aRestoreForgetsNumbersThatNowMeanSomethingElse() = run {
        connected()
        val id = draft(invoiceId = 4)
        mail.choose(mail.state.value.conversations.first(), 3).join()
        until { it.choices.isNotEmpty() }
        mail.afterRestore()
        val state = until { it.choices.isEmpty() }
        assertNull(until { s -> s.drafts.single { it.id == id }.invoiceId == null }.drafts.single().invoiceId)
        assertEquals(6, state.messages.size)
    }

    // While Harpy is closed

    @Test fun checksInTheBackgroundOnlyWhenAsked() = run {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        fun planned() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(MailCheck.NAME).get().filter { it.state == WorkInfo.State.ENQUEUED }
        connected()
        assertTrue(planned().isEmpty())
        mail.change { it.copy(alerts = MailAlerts.CLIENTS) }
        assertEquals(1, planned().size)
        provider.add(SampleMail.from("Tom", "tom@example.com", "Isla's lesson", "t1"))
        provider.add(SampleMail.from("Someone", "someone@example.com", "Hello", "s1"))
        assertEquals(ListenableWorker.Result.success(), TestListenableWorkerBuilder<MailCheckWorker>(app).build().doWork())
        until { state -> state.messages.any { it.messageId == "t1" } }
        mail.disconnect()
        assertTrue(planned().isEmpty())
    }

    @Test fun onlyNewEmailFromTheRightPeopleIsNews() = run {
        connected()
        provider.add(SampleMail.from("Tom Whitlam", "tom@example.com", "Isla's lesson", "t1"), MailBody("Can we do 5 pm?"))
        provider.add(SampleMail.from("Someone", "someone@example.com", "Hello", "s1"))
        provider.add(SampleMail.from("Shop", "shop@example.com", "Sale", "b1", bulk = true))
        val new = mail.checkNow()
        assertEquals(3, new.size)
        val state = until { state -> state.messages.any { it.messageId == "t1" && it.downloaded } }
        val data = app.db.load()
        assertEquals(listOf("Tom Whitlam" to listOf("Isla's lesson", "Can we do 5 pm?")), data.emailNotices(new, state, MailAlerts.CLIENTS).map { it.title to it.lines })
        assertEquals(listOf("Someone", "Tom Whitlam"), data.emailNotices(new, state, MailAlerts.ALL).map { it.title }.sorted())
        assertTrue(data.emailNotices(new, state, MailAlerts.NEVER).isEmpty())
        assertTrue(mail.checkNow().isEmpty())
    }
}
