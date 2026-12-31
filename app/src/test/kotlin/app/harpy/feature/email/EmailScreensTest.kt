package app.harpy.feature.email

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.IdlingPolicies
import app.harpy.SampleData
import app.harpy.TestHarpyApp
import app.harpy.UnregisteredHarpyApp
import app.harpy.data.ClientContact
import app.harpy.data.DocumentStatus
import app.harpy.feature.clients.withContacts
import app.harpy.feature.music.LiveApp
import app.harpy.insert
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class EmailScreensTest {
    @get:Rule val compose = createComposeRule()
    @Before fun impatient() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val app: TestHarpyApp = ApplicationProvider.getApplicationContext()
    private val provider = app.provider
    private val mail = app.mail
    private val sample = SampleData.create()

    private fun wait(check: (MailState) -> Boolean): MailState = runBlocking { withTimeout(10_000) { mail.state.first(check) } }

    /** Connected before the screens open. With [stored] the records are in the database too, which [LiveApp] would otherwise do. */
    private fun connect(stored: Boolean = true) {
        if (stored) runBlocking { app.db.insert(sample) }
        SampleMail.fill(provider)
        wait { it.ready }
        runBlocking { assertNull(mail.connect(SampleMail.OWN, "right", MailProvider.GOOGLE, "Willow Harp")) }
        wait { state -> state.checkedAt > 0 && !state.checking && state.messages.size == 6 }
    }

    private fun email(id: String) = mail.state.value.messages.first { it.messageId == id }

    private fun shown(text: String) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** Like [wait], once a screen is open, because what a tap starts needs the main thread too. */
    private fun until(check: (MailState) -> Boolean): MailState {
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            check(mail.state.value)
        }
        return mail.state.value
    }

    private fun popup(name: String) = compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/$name.png")
    private fun field(label: String) = compose.onNode(hasText(label) and hasSetTextAction())

    // Connecting

    @Test fun connectingAGmailAccount() {
        SampleMail.fill(provider)
        wait { it.ready }
        LiveApp(compose, Routes.EMAIL_SETUP)
        field("Email address").performTextReplacement("willow")
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Type your whole email address.").assertIsDisplayed()
        field("Email address").performTextReplacement("willow.harp@gmail.com")
        compose.screenshot("email-connect")
        compose.onNodeWithText("Continue").performClick()
        shown("Open app passwords")
        compose.screenshot("email-gmail")
        field("App password").performScrollTo().performTextInput("wron gpas swor dxxx")
        compose.onNodeWithText("Connect").performClick()
        shown("Gmail didn't accept that")
        compose.screenshot("email-gmail-wrong")
        provider.password = "rightpassword"
        field("App password").performScrollTo().performTextReplacement("righ tpas swor d")
        compose.onNodeWithText("Connect").performClick()
        shown("Harp for our wedding")
        assertEquals("willow.harp@gmail.com", mail.state.value.account?.address)
        // The set-up screen is gone, so Back doesn't lead to it.
        compose.onNodeWithContentDescription("Email settings").assertIsDisplayed()
    }

    /** Follows the page that a tap opened in the browser, and comes back from it. */
    private fun page(): String {
        compose.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); shadowOf(app).peekNextStartedActivity() != null }
        return shadowOf(app).nextStartedActivity.also { assertEquals(Intent.ACTION_VIEW, it.action) }.dataString!!
    }

    @Test fun connectingAnOutlookAccount() {
        app.outlook.add(SampleMail.from("Priya Nair", "priya@example.com", "Harp for our wedding", "p1"))
        app.outlook.whose = "willow@outlook.com"
        wait { it.ready }
        LiveApp(compose, Routes.EMAIL_SETUP)
        field("Email address").performTextReplacement("willow@outlook.com")
        compose.onNodeWithText("Continue").performClick()
        shown("You sign in on Microsoft's own page")
        compose.onNodeWithText("App password").assertDoesNotExist()
        compose.screenshot("email-outlook")
        compose.onNodeWithText("Sign in with Microsoft").performClick()
        val no = Uri.parse(page()).getQueryParameter("state")
        mail.returned(Uri.parse("${MicrosoftApp.RETURN}?error=access_denied&error_description=The+user+has+denied+access.&state=$no"))
        shown("Microsoft didn't let Harpy in")
        compose.screenshot("email-outlook-refused")
        compose.onNodeWithText("Sign in with Microsoft").performClick()
        mail.returned(Uri.parse(app.outlook.sayYes(page())))
        shown("Harp for our wedding")
        assertEquals("willow@outlook.com", mail.state.value.account?.address)
        compose.onNodeWithContentDescription("Email settings").assertIsDisplayed()
    }

    @Test fun signingInToOutlookAgain() {
        wait { it.ready }
        runBlocking { mail.returned(Uri.parse(app.outlook.sayYes(mail.startSignIn(SampleMail.OWN, "")!!))).join() }
        wait { it.checkedAt > 0 && !it.checking }
        mail.signInSeen()
        app.outlook.signOutEveryone()
        runBlocking { mail.checkNow() }
        compose.openHarpy(Routes.EMAIL, dark = true)
        shown("Microsoft has signed Harpy out")
        compose.onNodeWithText("Sign in again").performClick()
        shown("You sign in on Microsoft's own page")
        compose.screenshot("email-outlook-again-dark")
        compose.onNodeWithText("Sign in with Microsoft").performClick()
        mail.returned(Uri.parse(app.outlook.sayYes(page())))
        shown("Connected through Outlook")
        compose.screenshot("email-outlook-settings")
    }

    @Config(application = UnregisteredHarpyApp::class)
    @Test fun outlookIsExplained() {
        wait { it.ready }
        compose.openHarpy(Routes.EMAIL_SETUP, sample.copy(settings = sample.settings.copy(email = "willow@outlook.com")), dark = true)
        compose.onNodeWithText("Continue").performClick()
        shown("Outlook isn't ready yet")
        compose.onNodeWithText("Connect").assertDoesNotExist()
        compose.onNodeWithText("Sign in with Microsoft").assertDoesNotExist()
        compose.screenshot("email-outlook-dark")
    }

    @Test fun aBusinessAddressCanBeGivenItsServers() {
        provider.hosts = setOf("secure.host.example:993", "secure.host.example:465")
        wait { it.ready }
        compose.openHarpy(Routes.EMAIL_SETUP, sample.copy(settings = sample.settings.copy(email = "kate@willow.example")))
        compose.onNodeWithText("Continue").performClick()
        shown("Use the password you use for this address.")
        field("Password").performTextInput("right")
        compose.onNodeWithText("Connect").performClick()
        shown("Harpy couldn't find the servers")
        field("Incoming (IMAP) server").performScrollTo().performTextInput("secure.host.example")
        field("Outgoing (SMTP) server").performScrollTo().performTextInput("secure.host.example")
        compose.screenshot("email-servers")
        compose.onNodeWithText("Connect").performClick()
        until { it.connected }
        shown("No email yet")
    }

    @Test fun settingsAndDisconnecting() {
        connect()
        compose.openHarpy(Routes.EMAIL_SETUP)
        compose.screenshot("email-settings")
        compose.onNodeWithText("Disconnect email").performScrollTo().performClick()
        popup("email-disconnect")
        compose.onNodeWithText("Disconnect").performClick()
        assertTrue(until { !it.connected }.messages.isEmpty())
    }

    // Reading

    @Test fun theListShowsWhoWhatAndWhichBooking() {
        connect()
        compose.openHarpy(Routes.EMAIL)
        compose.onNodeWithText("Priya Nair").assertIsDisplayed()
        compose.onNodeWithText("You: ", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Unread, Wedding, ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Summer string sale").assertDoesNotExist()
        compose.screenshot("email-list")
        compose.onNodeWithText("Clients only").performClick()
        compose.onNodeWithText("Marcus Bell").assertDoesNotExist()
        compose.onNodeWithText("Newsletters").performClick()
        compose.onNodeWithText("Summer string sale").assertIsDisplayed()
    }

    @Test fun theListDark() {
        connect()
        runBlocking { mail.startDraft(MailDraft(sendTo = "tom@example.com", subject = "January lesson times", state = DraftState.FAILED, changedAt = 1)) }
        provider.trouble = MailProblem.OFFLINE
        runBlocking { mail.checkNow() }
        compose.openHarpy(Routes.EMAIL, dark = true)
        compose.onNodeWithText("Not sent").assertIsDisplayed()
        compose.onNodeWithText("New email couldn't be checked").assertIsDisplayed()
        compose.screenshot("email-list-dark")
    }

    @Test fun anEmptyInvitation() {
        wait { it.ready }
        compose.openHarpy(Routes.EMAIL)
        compose.onNodeWithText("Connect email").assertIsDisplayed()
        compose.screenshot("email-none")
    }

    @Test fun aConversationWithAClient() {
        connect()
        compose.openHarpy(Routes.conversation(email("p3").id))
        shown("Wonderful, thank you!")
        compose.onNodeWithText("Run sheet.pdf").assertExists()
        compose.onNodeWithText("On Tue, 22 Dec", substring = true).assertDoesNotExist()
        compose.screenshot("email-conversation")
        until { state -> state.messages.first { it.messageId == "p3" }.seen }
        compose.onNodeWithText("Could you play from 3 pm", substring = true).performClick()
        shown("through the ceremony?")
        compose.onNodeWithText("Show earlier emails").performScrollTo().performClick()
        compose.onNodeWithText("On Tue, 22 Dec", substring = true).assertExists()
        compose.onNodeWithText("Run sheet.pdf").performScrollTo().performClick()
        popup("email-receipt")
        compose.onNodeWithText("Open").performClick()
        compose.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); shadowOf(app).peekNextStartedActivity() != null }
        assertEquals(Intent.ACTION_CHOOSER, shadowOf(app).nextStartedActivity.action)
    }

    @Test fun aConversationDark() {
        connect()
        compose.openHarpy(Routes.conversation(email("p3").id), dark = true)
        shown("Wonderful, thank you!")
        compose.screenshot("email-conversation-dark")
        compose.onNodeWithText("Choose the booking", substring = true).assertDoesNotExist()
    }

    @Test fun aStrangerBecomesAClient() {
        connect(stored = false)
        val live = LiveApp(compose, Routes.conversation(email("m1").id))
        shown("my mother loved the harp")
        compose.screenshot("email-stranger")
        compose.onNodeWithText("Add as a client").performClick()
        val client = live.until { data -> data.clients.any { it.name == "Marcus Bell" } }.clients.first { it.name == "Marcus Bell" }
        assertEquals("marcus@example.com", client.email)
    }

    /** Not everybody who writes is a new client. Some are with one the harpist has already. */
    @Test fun aStrangerIsAddedToAClient() {
        connect(stored = false)
        val live = LiveApp(compose, Routes.conversation(email("m1").id))
        shown("my mother loved the harp")
        compose.onNodeWithText("Add to a client you have").performClick()
        popup("email-stranger-client")
        compose.onNodeWithText("Priya Nair").performClick()
        val data = live.until { it.contactsOf(1).isNotEmpty() }
        assertEquals(ClientContact(1, 1, "Marcus Bell", email = "marcus@example.com"), data.contactsOf(1).single())
        assertEquals("she keeps her own", sample.client(1), data.client(1))
        shown("Wedding, ")
        compose.onNodeWithText("Marcus Bell isn't in your clients").assertDoesNotExist()
        compose.screenshot("email-contact")
    }

    @Test fun theBookingCanBeChanged() {
        connect()
        val twice = sample.copy(bookings = sample.bookings + sample.bookings[0].copy(id = 20, title = "Rehearsal", date = sample.bookings[0].date - 1))
        compose.openHarpy(Routes.conversation(email("p3").id), twice)
        shown("Wonderful, thank you!")
        compose.onNodeWithText("Change booking").performClick()
        popup("email-booking-choice")
        compose.onNodeWithText("None of them").performClick()
        until { it.choices.singleOrNull()?.bookingId == null && it.choices.isNotEmpty() }
        shown("Choose the booking this is about")
    }

    // Writing

    @Test fun replyingSendsOnceAndOnlyOnSend() {
        connect()
        compose.openHarpy(Routes.conversation(email("p3").id))
        shown("Wonderful, thank you!")
        compose.onNodeWithText("Reply").performClick()
        shown("Subject")
        field("Message").performTextReplacement("Hi Priya,\n\nHappy to play it.\n\nWarm regards,\nWillow Harp")
        compose.screenshot("email-reply")
        assertTrue(provider.sent.isEmpty())
        compose.onNodeWithText("Send").performClick()
        until { it.drafts.isEmpty() }
        shown("Harp for our wedding")
        val sent = provider.sent.single()
        assertEquals(listOf("priya@example.com"), sent.to)
        assertEquals("Re: Harp for our wedding", sent.subject)
        assertEquals("p1 p2 p3", sent.answers)
        assertTrue(sent.text.startsWith("Hi Priya,\n\nHappy to play it."))
        assertTrue(sent.text.contains("> Wonderful, thank you!"))
        shown("Happy to play it.")
        compose.screenshot("email-replied")
    }

    @Test fun leavingKeepsADraftAndAnUntouchedOneGoes() {
        connect()
        compose.openHarpy(Routes.EMAIL)
        compose.onNodeWithContentDescription("Write email").performClick()
        shown("Subject")
        compose.onNodeWithContentDescription("Back").performClick()
        until { it.drafts.isEmpty() }
        shown("Priya Nair")
        compose.onNodeWithContentDescription("Write email").performClick()
        shown("Subject")
        field("To").performTextInput("har")
        compose.onNodeWithText("Harbour View Events").performClick()
        field("Subject").performTextInput("Tomorrow")
        compose.screenshot("email-new")
        compose.onNodeWithContentDescription("Back").performClick()
        val draft = until { it.waiting.isNotEmpty() }.waiting.single()
        assertEquals("events@example.com" to "Tomorrow", draft.sendTo to draft.subject)
        shown("Not sent yet")
        assertTrue(provider.sent.isEmpty())
    }

    @Test fun aWrongAddressOrNoSubjectIsCaught() {
        connect()
        val id = runBlocking { mail.startDraft(MailDraft(sendTo = "priya@", text = "Hi")) }
        compose.openHarpy(Routes.writeEmail(id))
        compose.onNodeWithText("Send").performClick()
        compose.onNodeWithText("isn't a complete email address", substring = true).assertExists()
        field("To").performTextReplacement("priya@example.com")
        compose.onNodeWithText("Send").performClick()
        compose.onNodeWithText("Send without a subject?").assertIsDisplayed()
        compose.onNodeWithText("Add one").performClick()
        assertTrue(provider.sent.isEmpty())
    }

    @Test fun aFailureStaysOnScreenAndOnHome() {
        connect()
        provider.onSend = { throw MailTrouble(MailProblem.REFUSED, "You have sent too many emails today.") }
        val id = runBlocking { mail.startDraft(MailDraft(sendTo = "priya@example.com", subject = "Parking", text = "Hi")) }
        compose.openHarpy(Routes.writeEmail(id))
        compose.onNodeWithText("Send").performClick()
        shown("This wasn't sent")
        compose.onNodeWithText("too many emails", substring = true).assertIsDisplayed()
        compose.screenshot("email-failed")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Your email to Priya Nair wasn't sent").performScrollTo().assertIsDisplayed()
        compose.screenshot("home-email")
    }

    @Test fun aDoubtfulSendAsksTheHarpist() {
        connect()
        provider.onSend = { throw MailTrouble(MailProblem.UNSURE) }
        val id = runBlocking { mail.startDraft(MailDraft(sendTo = "priya@example.com", subject = "Parking", text = "Hi")) }
        compose.openHarpy(Routes.writeEmail(id), dark = true)
        compose.onNodeWithText("Send").performClick()
        shown("This may already have been sent")
        compose.onNodeWithText("Send it again").assertIsDisplayed()
        compose.screenshot("email-unsure-dark")
        compose.onNodeWithText("It was sent").performClick()
        until { it.drafts.isEmpty() }
        assertTrue(provider.sent.isEmpty())
    }

    // With the rest of Harpy

    @Test fun anInvoiceGoesByEmailAndIsMarkedSent() {
        connect(stored = false)
        val live = LiveApp(compose, Routes.invoice(4))
        compose.onNodeWithText("Send as PDF").performClick()
        shown("INV-0004")
        shown("Subject")
        compose.onAllNodesWithText("accounts@example.com").onFirst().assertExists()
        live.settle()
        compose.screenshot("email-invoice")
        assertEquals(DocumentStatus.DRAFT, live.load().invoice(4)!!.status)
        compose.onNodeWithText("Send").performClick()
        live.until { it.invoice(4)!!.status == DocumentStatus.SENT }
        assertTrue(provider.sent.single().files.single().name.endsWith(".pdf"))
    }

    @Test fun theSignatureIsAddedOnceAndThenGoesOnEveryEmail() {
        connect(stored = false)
        val live = LiveApp(compose, Routes.invoice(4))
        compose.onNodeWithText("Send as PDF").performClick()
        shown("Subject")
        compose.onNodeWithText("Add a signature").performScrollTo().performClick()
        field("Signature").performTextInput("Willow Harp\nHarpist\n0400 000 009 ")
        compose.screenshot("email-signature")
        compose.onNodeWithText("Save").performClick()
        live.until { it.settings.emailSignature == "Willow Harp\nHarpist\n0400 000 009" }
        compose.onNodeWithText("Add a signature").assertDoesNotExist()
        compose.screenshot("email-invoice-signed")
        compose.onNodeWithText("Send").performClick()
        live.until { it.invoice(4)!!.status == DocumentStatus.SENT }
        val sent = provider.sent.single().text
        assertTrue(sent, sent.startsWith("Hi ") && sent.endsWith(".\n\nWillow Harp\nHarpist\n0400 000 009"))
        assertEquals("only once", 2, sent.split("0400 000 009").size)
        assertTrue(sent, "regards" !in sent)
    }

    @Test fun theUsualWordingCanBeChangedFromAnInvoiceThatIsBeingSent() {
        connect(stored = false)
        val live = LiveApp(compose, Routes.invoice(4))
        compose.onNodeWithText("Send as PDF").performClick()
        shown("Subject")
        compose.onNodeWithText("Change the wording for every invoice").performScrollTo().performClick()
        shown("What each one says")
        field("Message").performTextReplacement("Hello [name], [invoice] is attached. [what to pay]")
        compose.onNodeWithText("Save").performClick()
        live.until { it.settings.invoiceEmail.startsWith("Hello") }
        shown("Subject")
        compose.onNode(hasSetTextAction() and hasText("Hello ", substring = true)).assertExists()
        compose.onNodeWithText("Send").performClick()
        live.until { it.invoice(4)!!.status == DocumentStatus.SENT }
        val sent = provider.sent.single().text
        assertTrue(sent, sent.startsWith("Hello Harbour View Events, invoice INV-0004 for Christmas in the atrium"))
    }

    @Test fun clientsAndBookingsShowTheirEmails() {
        connect()
        compose.openHarpy(Routes.booking(1))
        compose.onNodeWithText("Harp for our wedding").performScrollTo().assertIsDisplayed()
        compose.screenshot("booking-email")
    }

    @Test fun aClientsEmails() {
        connect()
        compose.openHarpy(Routes.client(3))
        compose.onNodeWithText("New Year's Eve quote").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Find older emails").performScrollTo().performClick()
        shown("Everything from this client is here.")
        compose.screenshot("client-email")
    }

    @Test fun writingToAnotherContact() {
        connect(stored = false)
        LiveApp(compose, Routes.client(1), sample.withContacts())
        compose.onNodeWithText("Write email").performScrollTo().performClick()
        compose.onNodeWithText("Sam Lee, Groom").performClick()
        shown("Subject")
        field("To").assertTextContains("sam@example.com")
        compose.onNodeWithText("Jo Marsh, Planner").performClick()
        field("To").assertTextContains("sam@example.com, jo@example.com")
        compose.screenshot("email-contacts-to")
        field("Subject").performTextInput("The day")
        field("Message").performTextInput("Hello both")
        compose.onNodeWithText("Send").performClick()
        until { it.drafts.isEmpty() }
        assertEquals(listOf("sam@example.com", "jo@example.com"), provider.sent.single().to)
        shown("You: Hello both")
    }

    @Test fun nothingAboutEmailShowsUntilItIsConnected() {
        wait { it.ready }
        compose.openHarpy(Routes.client(3))
        compose.onNodeWithText("Emails").assertDoesNotExist()
        compose.onNodeWithText("Find older emails").assertDoesNotExist()
        compose.onAllNodesWithText("Email").onFirst().performClick()
        assertEquals("mailto", (shadowOf(app).nextStartedActivity).let { it.data ?: it.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.data }?.scheme)
    }

    // The largest text on a small phone

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun largeTextList() = large(Routes.EMAIL, "large-email-list", "Priya Nair")

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun largeTextConversation() = large(null, "large-email-conversation", "Wonderful, thank you!")

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun largeTextSettings() = large(Routes.EMAIL_SETUP, "large-email-settings", "Tell me about")

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun largeTextGmailSteps() {
        RuntimeEnvironment.setFontScale(2f)
        wait { it.ready }
        compose.openHarpy(Routes.EMAIL_SETUP, sample.copy(settings = sample.settings.copy(email = "willow@gmail.com")))
        compose.onNodeWithText("Continue").performClick()
        shown("Open app passwords")
        compose.screenshot("large-email-gmail")
    }

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun largeTextOutlook() {
        RuntimeEnvironment.setFontScale(2f)
        wait { it.ready }
        compose.openHarpy(Routes.EMAIL_SETUP, sample.copy(settings = sample.settings.copy(email = "kate@willow.example")))
        app.provider.servers = listOf("willow-example.mail.protection.outlook.com")
        compose.onNodeWithText("Continue").performClick()
        shown("Microsoft runs the email for this address")
        compose.screenshot("large-email-outlook")
    }

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun largeTextWriting() {
        RuntimeEnvironment.setFontScale(2f)
        connect()
        val file = java.io.File(app.cacheDir, "a").apply { writeText("pdf") }
        val id = runBlocking { mail.startDraft(MailDraft(sendTo = "priya@example.com", subject = "Your quote for the wedding", text = "Hi Priya"), listOf(OutgoingFile("Quote Q-0001 Willow Harp.pdf", "application/pdf", file))) }
        compose.openHarpy(Routes.writeEmail(id))
        compose.screenshot("large-email-writing")
    }

    private fun large(route: String?, name: String, text: String) {
        RuntimeEnvironment.setFontScale(2f)
        connect()
        compose.openHarpy(route ?: Routes.conversation(email("p3").id))
        shown(text)
        compose.screenshot(name)
    }
}
