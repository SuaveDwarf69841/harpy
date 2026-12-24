package app.harpy.feature.email

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.harpy.MainActivity
import app.harpy.SampleData
import app.harpy.TestHarpyApp
import app.harpy.insert
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.IOException

/** An Outlook account from the sign-in page to the last reply, with only Microsoft itself made up. */
@RunWith(RobolectricTestRunner::class)
class OutlookTest {
    private val app: TestHarpyApp = ApplicationProvider.getApplicationContext()
    private val outlook = app.outlook
    private val mail = app.mail

    private fun run(work: suspend () -> Unit) = runBlocking { withTimeout(8_000) { mail.ready(); work() } }
    private suspend fun until(mailbox: Mailbox = mail, check: (MailState) -> Boolean): MailState = mailbox.state.first(check)
    private suspend fun restarted(): Mailbox = app.provider.mailbox(app, outlook.microsoft) { app.db }.also { it.start() }

    private suspend fun signIn(address: String = SampleMail.OWN, mailbox: Mailbox = mail): SignIn {
        val answer = outlook.sayYes(mailbox.startSignIn(address, "Willow Harp")!!)
        mailbox.returned(Uri.parse(answer)).join()
        return mailbox.state.value.signIn
    }

    /** The same emails as SampleMail gives the other provider. */
    private suspend fun connected() {
        app.db.insert(SampleData.create())
        val source = FakeProvider().also(SampleMail::fill)
        source.everything().forEach { outlook.add(it.message, it.body) }
        assertEquals(SignIn.Done(first = true), signIn())
        until { state -> state.checkedAt > 0 && !state.checking && state.messages.size == 6 && state.messages.count { it.downloaded } == 4 }
    }

    @Test fun signingInBringsInTheMailbox() = run {
        connected()
        val state = mail.state.value
        assertEquals(SampleMail.OWN to MailProvider.MICROSOFT, state.account!!.address to state.account!!.provider)
        assertEquals(3, state.conversations.first().emails.size)
        assertEquals(setOf("n1"), state.messages.filter { it.bulk }.map { it.messageId }.toSet())
        assertTrue(state.messages.first { it.messageId == "p3" }.preview.startsWith("Wonderful, thank you!"))
        // Nothing came from the mail servers that other providers have.
        assertTrue(app.provider.hostsAsked.isEmpty())
    }

    @Test fun onlyTheAnswerToOurOwnQuestionCounts() = run {
        mail.returned(Uri.parse("msauth://app.harpy.business/x?code=the-code&state=guess")).join()
        val page = mail.startSignIn(SampleMail.OWN, "")!!
        listOf("msauth://app.harpy.business/x?code=the-code&state=guess", "msauth://app.harpy.business/x", "msauth:junk").forEach { mail.returned(Uri.parse(it)).join() }
        assertEquals(SignIn.Idle, mail.state.value.signIn)
        assertTrue(outlook.asked.isEmpty())
        val answer = Uri.parse(outlook.sayYes(page))
        mail.returned(answer).join()
        assertTrue(mail.state.value.connected)
        // It works once.
        mail.signInSeen()
        mail.returned(answer).join()
        assertEquals(SignIn.Idle, mail.state.value.signIn)
    }

    @Test fun theAnswerIsUnderstoodAfterAndroidClosedHarpy() = run {
        val answer = outlook.sayYes(mail.startSignIn(SampleMail.OWN, "Willow Harp")!!)
        val again = restarted()
        again.returned(Uri.parse(answer)).join()
        assertEquals("Willow Harp", again.state.value.account?.name)
    }

    @Test fun sayingNoConnectsNothing() = run {
        val state = Uri.parse(mail.startSignIn(SampleMail.OWN, "")!!).getQueryParameter("state")
        mail.returned(Uri.parse("${MicrosoftApp.RETURN}?error=access_denied&error_description=The+user+has+denied+access.%0d%0aTrace+ID%3a+1&state=$state")).join()
        val failed = mail.state.value.signIn as SignIn.Failed
        assertEquals(MailProblem.NOT_ALLOWED to "The user has denied access.", failed.trouble.problem to failed.trouble.detail)
        assertFalse(mail.state.value.connected)
        assertFalse(File(app.noBackupFilesDir, "mail/sign-in").exists())
    }

    @Test fun theMailboxSaysWhoseItIs() = run {
        outlook.whose = "willow@outlook.com"
        assertEquals(SignIn.Done(first = true), signIn("nickname@outlook.com"))
        assertEquals("willow@outlook.com", mail.state.value.account?.address)
        // Signing in again as someone else would throw this mailbox's drafts away.
        mail.startDraft(MailDraft(changedAt = 1))
        outlook.whose = "someone.else@outlook.com"
        val failed = signIn("willow@outlook.com") as SignIn.Failed
        assertEquals(MailProblem.OTHER_ACCOUNT, failed.trouble.problem)
        assertEquals("willow@outlook.com", mail.state.value.account?.address)
        assertEquals(1, until { it.drafts.isNotEmpty() }.drafts.size)
    }

    @Test fun theKeysAreRenewedKeptAndHidden() = run {
        connected()
        repeat(2) {
            outlook.expire()
            mail.checkNow()
            assertNull(mail.state.value.trouble)
        }
        val again = restarted()
        again.checkNow()
        assertNull(again.state.value.trouble)
        app.dataDir.walkTopDown().filter { it.isFile }.forEach { file ->
            val inside = String(file.readBytes(), Charsets.ISO_8859_1)
            assertFalse(file.path, "long-" in inside || "short-" in inside)
        }
        // Turning on notifications while a key is being renewed must not bring the old key back.
        outlook.expire()
        again.change { it.copy(alerts = MailAlerts.CLIENTS) }
        again.checkNow()
        assertNull(restarted().also { it.checkNow() }.state.value.trouble)
        assertEquals(MailAlerts.CLIENTS, restarted().state.value.account?.alerts)
    }

    @Test fun beingSignedOutAsksForTheHarpist() = run {
        connected()
        outlook.signOutEveryone()
        mail.checkNow()
        assertEquals(MailProblem.SIGNED_OUT, mail.state.value.trouble?.problem)
        assertEquals(6, mail.state.value.messages.size)
        assertEquals(SignIn.Done(first = false), signIn())
        until { it.trouble == null && !it.checking && it.signIn != SignIn.Working }
    }

    @Test fun repliesOnceAndTheSentCopyIsTheSameEmail() = run {
        connected()
        val id = mail.startDraft(MailDraft(answers = "p1 p2 p3"))
        mail.save(id, "priya@example.com", "Re: Harp for our wedding", "Happy to play it.")
        assertNull(mail.send(id).await())
        assertEquals(1, outlook.asked.count { it.endsWith("/send") })
        mail.checkNow()
        val conversation = mail.state.value.conversations.first()
        assertEquals(4, conversation.emails.size)
        assertEquals(7, mail.state.value.messages.size)
        assertTrue(conversation.latest.mine)
    }

    @Test fun aLostAnswerIsSettledByTheSentFolder() = run {
        connected()
        val id = mail.startDraft(MailDraft())
        mail.save(id, "priya@example.com", "Parking", "Is there parking?")
        var offline = false
        outlook.before = { if (offline || it.endsWith("/send")) { offline = true; throw IOException() } else null }
        assertEquals(MailProblem.UNSURE, mail.send(id).await()?.problem)
        assertEquals(DraftState.UNSURE, mail.state.value.drafts.single().state)
        // It had gone after all.
        outlook.before = { null }
        outlook.mails.replaceAll { if (it.folder == "drafts") it.copy(folder = "sentitems") else it }
        mail.checkNow()
        assertTrue(until { it.drafts.isEmpty() }.messages.any { it.subject == "Parking" })
        assertEquals(1, outlook.asked.count { it.endsWith("/send") })
    }

    @Test fun readingAndDeletingAreFollowedBothWays() = run {
        connected()
        val fresh = mail.state.value.messages.first { it.messageId == "p3" }
        mail.markSeen(listOf(fresh), true).join()
        assertTrue(outlook.mail("p3").seen)
        outlook.move("h1", "archive")
        outlook.move("m1", "deleteditems")
        outlook.move("p1", "deleteditems")
        mail.checkNow()
        val left = until { state -> state.messages.none { it.messageId == "m1" } }.messages.map { it.messageId to it.folder }
        assertTrue("$left", "h1" to MailFolder.ARCHIVE in left && left.none { it.first == "p1" })
    }

    @Test fun disconnectingForgetsTheKeys() = run {
        connected()
        mail.startSignIn(SampleMail.OWN, "")
        mail.disconnect()
        assertEquals(emptyList<String>(), File(app.noBackupFilesDir, "mail").listFiles()!!.map { it.name }.filter { "login" in it || "sign" in it })
    }

    @Test fun thePageLeadsBackToHarpy() = run {
        val answer = Uri.parse(outlook.sayYes(mail.startSignIn(SampleMail.OWN, "Willow Harp")!!))
        val back = Intent(Intent.ACTION_VIEW, answer).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageName)
        assertEquals(MicrosoftReturn::class.java.name, app.packageManager.resolveActivity(back, 0)?.activityInfo?.name)
        val activity = Robolectric.buildActivity(MicrosoftReturn::class.java, back).create().get()
        assertTrue(activity.isFinishing)
        assertEquals(MainActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
        until { it.connected }
    }
}
