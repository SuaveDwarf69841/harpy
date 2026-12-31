package app.harpy.feature.clients

import android.content.Intent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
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
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Client
import app.harpy.data.ClientContact
import app.harpy.feature.music.LiveApp
import app.harpy.feature.search.SearchIndex
import app.harpy.feature.undo.putBack
import app.harpy.insert
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ClientContactsTest {
    @get:Rule val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()
    private val data = SampleData.create().withContacts()
    private val priya = data.client(1)!!

    // What there is to reach somebody by

    @Test fun theClientComesFirstAndThenEverybodyElse() {
        assertEquals(listOf("Priya Nair" to "0400 000 001", "Priya Nair, Work" to "08 5550 0001", "Sam Lee, Groom" to "0400 000 010"), data.phonesOf(priya).map { it.who to it.at })
        assertEquals(listOf("Priya Nair" to "priya@example.com", "Sam Lee, Groom" to "sam@example.com", "Jo Marsh, Planner" to "jo@example.com"), data.emailsOf(priya).map { it.who to it.at })
        assertEquals("0400 000 001\n08 5550 0001 (Work)", data.phonesOf(priya).ownLines())
        assertEquals("priya@example.com", data.emailsOf(priya).ownLines())
        assertEquals(listOf("Sam Lee", "Jo Marsh"), data.peopleFor(1).map { it.title })
        assertEquals("priya@example.com, sam@example.com, jo@example.com", data.emailsOf(priya).together().at)
        assertTrue(data.phonesOf(Client(9, "New")).isEmpty())
    }

    @Test fun somebodyWithoutANameOrANumberIsKept() {
        val celebrant = ClientContact(5, 2, role = "The celebrant")
        assertTrue(celebrant.isPerson)
        assertEquals("The celebrant", celebrant.title)
        assertEquals("0400 000 009", ClientContact(phone = " 0400 000 009 ").title)
        assertTrue(ClientContact(id = -1, name = " ").isEmpty)
        val with = data.copy(clientContacts = listOf(celebrant))
        assertEquals("nothing to reach them by", 1, with.phonesOf(with.client(2)!!).size)
    }

    @Test fun aMessageGreetsWhoeverItGoesTo() {
        val mia = Client(1, "Mia Hart", greetingName = "Mia")
        val sam = Reach("Sam Lee", "Groom", "0400 000 010", isOther = true)
        assertEquals("Hi Sam Lee,\n\nHi Mia, as they say.", sam.greeted("Hi Mia,\n\nHi Mia, as they say.", mia))
        assertEquals("Hi Mia,\n\nHello", Reach("Mia Hart", "Work", "08 5550 0001").greeted("Hi Mia,\n\nHello", mia))
        assertEquals("the harpist's own wording stays", "Dear both,", sam.greeted("Dear both,", mia))
    }

    // Saving

    @Test fun aFormKeepsWhatChangedElsewhere() {
        val (sam, work, jo) = data.contactsOf(1)
        fun saved(draft: List<ClientContact>, now: List<ClientContact> = listOf(sam, work, jo)) = caughtUp(listOf(sam, work, jo), draft, now)
        assertEquals(listOf(sam, work, jo), saved(listOf(sam, work, jo)))
        assertEquals("one removed, one new, and one never filled in", listOf(sam, jo, ClientContact(name = "Ana")), saved(listOf(sam, jo, ClientContact(-1, name = " Ana "), ClientContact(-2))))
        val moved = sam.copy(phone = "0400 000 099")
        val new = ClientContact(9, 1, "Added on the website")
        assertEquals("both changes to Sam", listOf(moved.copy(role = "Husband"), work, jo, new), saved(listOf(sam.copy(role = "Husband"), work, jo), listOf(moved, work, jo, new)))
        assertEquals("removed on the website", listOf(work, jo), saved(listOf(sam, work, jo), listOf(work, jo)))
        assertEquals("but not while it was being worked on here", listOf(sam.copy(id = 0, role = "Husband"), work, jo), saved(listOf(sam.copy(role = "Husband"), work, jo), listOf(work, jo)))
    }

    @Test fun oneTakenOffCanBePutBack() = runBlocking {
        app.db.insert(data)
        val (sam, work, jo) = app.db.load().contactsOf(1)
        app.db.saveClient(priya.copy(notes = "Loves Satie"), listOf(jo, sam))
        val now = app.db.load()
        assertEquals("in the order given", listOf(jo.copy(position = 0), sam.copy(position = 1)), now.contactsOf(1))
        assertEquals("another client keeps theirs", 1, now.contactsOf(3).size)
        assertEquals("Contact, Work", now.deleted.single().title)
        app.db.putBack(now.deleted.single())
        val back = app.db.load()
        assertEquals(setOf(sam.id, work.id, jo.id), back.contactsOf(1).map { it.id }.toSet())
        assertEquals("and nothing else changes back", "Loves Satie", back.client(1)!!.notes)
        app.db.saveClient(back.client(1)!!, emptyList())
        assertEquals("Contact, Jo Marsh and 2 more", app.db.load().deleted.single().title)
        app.db.clients().save(Client(name = "New"), listOf(ClientContact(name = "Ana"))).let { assertEquals("Ana", app.db.load().contactsOf(it).single().name) }
    }

    @Test fun anAddressSomeoneWroteFromIsKeptWithTheClient() {
        val tom = data.client(2)!!.copy(email = "")
        assertEquals("their first", tom.copy(email = "tom@example.com") to emptyList<ClientContact>(), data.adding(tom, " tom whitlam", "tom@example.com"))
        assertEquals("another one", ClientContact(email = "priya@example.net"), data.adding(priya, "Priya Nair", "priya@example.net").second.last())
        assertEquals("somebody else", tom to listOf(ClientContact(name = "Ana Whitlam", email = "ana@example.com")), data.adding(tom, "Ana Whitlam ", "ana@example.com"))
        val noEmail = data.copy(clientContacts = data.clientContacts.map { it.copy(email = "") })
        assertEquals("somebody whose number was there", listOf("sam@example.net", "", ""), noEmail.adding(priya, "sam lee", "sam@example.net").second.map { it.email })
        assertEquals(listOf(1L, 1L, null, null), listOf("Priya Nair", "sam LEE ", "", "Nobody").map { data.calledAlready(it)?.id })
    }

    // Finding

    @Test fun aClientIsFoundByAnyoneWithThem() {
        fun find(text: String) = data.clients.matching(text, data.students, data.clientContacts).map { it.id }
        assertEquals(listOf(1L), find("sam l"))
        assertEquals(listOf(1L), find("planner"))
        assertEquals(listOf(1L, 3L), find("5550"))
        assertEquals(listOf(1L), find("(08) 5550 0001"))
        assertEquals(listOf(3L), find("functions@"))
        fun by(text: String) = data.foundBy(priya, text)?.inOneLine
        assertEquals("Sam Lee, Groom, 0400 000 010", by("sam"))
        assertEquals("Work, 08 5550 0001", by("0855500001"))
        assertEquals("Jo Marsh, Planner, jo@example.com", by("priya jo"))
        assertEquals(listOf(null, null, null), listOf("", "nair", "0400 000 001").map(::by))
        val index = SearchIndex(data, 20_000)
        assertEquals(listOf(1L) to listOf(1L), index.find("sam lee").run { clients.map { it.id } to bookings.map { it.id } })
        assertEquals(listOf(1L), index.find("0400000010").clients.map { it.id })
    }

    // The screens

    private fun fields(label: String) = compose.onAllNodes(hasText(label) and hasSetTextAction())
    private fun popup(name: String) = compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/$name.png")
    private fun opened(): Intent = shadowOf(app).nextStartedActivity.let { it.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) ?: it }

    @Test fun addingNamesNumbersAndEmails() {
        val live = LiveApp(compose, Routes.editClient(2))
        val another = compose.onNodeWithText("+ Another name, number or email")
        another.performScrollTo()
        compose.screenshot("client-contacts-none")
        another.performClick()
        compose.onNodeWithText("Leave it empty to add a number or email for Tom Whitlam").performScrollTo().assertIsDisplayed()
        fields("What it’s for").onFirst().performTextInput("Work")
        fields("Phone").onLast().performTextInput(" 08 5550 0002 ")
        compose.screenshot("client-contacts-number")
        another.performScrollTo().performClick()
        fields("Name").onLast().performScrollTo().performTextInput("Ana Whitlam")
        fields("Who they are").onLast().performTextInput("Mum")
        fields("Email").onLast().performScrollTo().performTextInput("ana@example.com")
        compose.screenshot("client-contacts-form")
        another.performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        val saved = live.until { it.contactsOf(2).size == 2 }.contactsOf(2)
        assertEquals(listOf(ClientContact(1, 2, role = "Work", phone = "08 5550 0002", position = 0), ClientContact(2, 2, "Ana Whitlam", "Mum", email = "ana@example.com", position = 1)), saved)
    }

    @Test fun takingOneOff() {
        val live = LiveApp(compose, Routes.editClient(1), data)
        compose.onNodeWithContentDescription("Remove Sam Lee").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Remove Sam Lee").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove Work").assertExists()
        compose.onNodeWithText("Save").performClick()
        assertEquals(listOf("Work", "Jo Marsh"), live.until { it.contactsOf(1).size == 2 }.contactsOf(1).map { it.title })
        assertEquals("Contact, Sam Lee", live.load().deleted.single().title)
    }

    @Test fun aNewClientOnABookingCanHaveThemAtOnce() {
        val live = LiveApp(compose, Routes.editBooking(date = 21_000))
        compose.onNodeWithText("Choose a client").performScrollTo().performClick()
        compose.onNodeWithText("Add a new client").performClick()
        fields("Name").onFirst().performScrollTo().performTextInput("Mia Hart")
        val another = compose.onNodeWithText("+ Another name, number or email")
        repeat(2) { another.performScrollTo().performClick() }
        fields("Name").onLast().performScrollTo().performTextInput("Leo Hart")
        compose.screenshot("booking-new-client-contacts")
        compose.onNodeWithText("Add booking").performClick()
        val saved = live.until { data -> data.clients.any { it.name == "Mia Hart" } }
        val mia = saved.clients.first { it.name == "Mia Hart" }
        assertEquals("and the one left empty isn't kept", listOf("Leo Hart"), saved.contactsOf(mia.id).map { it.title })
        assertEquals(mia.id, saved.bookings.first { it.date == 21_000L }.clientId)
    }

    @Test fun aClientIsChosenByTheirGroom() {
        val many = data.copy(clients = data.clients + List(6) { Client(10L + it, "Client $it") })
        var picked: Client? = null
        compose.setContent { HarpyTheme { Surface { ClientPickerList(many.clients, onPick = { picked = it }, onNew = {}, students = many.students, contacts = many.clientContacts, orNone = false) } } }
        compose.onNodeWithText("No client").assertDoesNotExist()
        fields("Search").onFirst().performTextInput("sam")
        compose.onNodeWithText("Priya Nair (Sam Lee)").performClick()
        assertEquals(priya, picked)
    }

    @Test fun anEmptyOneIsNoReasonToAsk() {
        compose.openHarpy(Routes.editClient(2))
        compose.onNodeWithText("+ Another name, number or email").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard your changes?").assertDoesNotExist()
    }

    @Test fun aClientWithContacts() {
        compose.openHarpy(Routes.client(1), data)
        compose.onNodeWithText("0400 000 001\n08 5550 0001 (Work)").assertIsDisplayed()
        compose.screenshot("client-contacts")
        compose.onNodeWithContentDescription("Call Sam Lee").performScrollTo().performClick()
        assertEquals("tel:0400%20000%20010", opened().dataString)
        compose.onNodeWithContentDescription("Email Jo Marsh").performScrollTo().performClick()
        assertEquals("mailto:jo@example.com", opened().dataString)
    }

    @Test fun callingAsksWho() {
        compose.openHarpy(Routes.client(1), data)
        compose.onNodeWithText("Call").performClick()
        compose.onNodeWithText("Who do you want to call?").assertIsDisplayed()
        popup("client-contacts-call")
        compose.onNodeWithText("Sam Lee, Groom").performClick()
        assertEquals(Intent.ACTION_DIAL to "tel:0400%20000%20010", opened().let { it.action to it.dataString })
        compose.onAllNodesWithText("Email").onFirst().performClick()
        compose.onNodeWithText("All of them").performClick()
        assertEquals("mailto:priya@example.com,%20sam@example.com,%20jo@example.com", opened().dataString)
        compose.onNodeWithText("Who do you want to email?").assertDoesNotExist()
    }

    @Test fun aClientWithOneNumberIsCalledAtOnce() {
        compose.openHarpy(Routes.client(2), data)
        compose.onNodeWithText("Call").performClick()
        assertEquals("tel:0400%20000%20002", opened().dataString)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun aReadyMessageGoesToWhoeverIsChosen() {
        compose.openHarpy(Routes.FOLLOW_UPS, data.copy(bookings = data.bookings.map { if (it.id == 1L) it.copy(date = it.date + 4) else it }))
        compose.onAllNodesWithText("Text").onFirst().performScrollTo().performClick()
        popup("client-contacts-text")
        compose.onNodeWithText("Sam Lee, Groom").performClick()
        val text = opened()
        assertEquals("smsto:0400%20000%20010", text.dataString)
        assertTrue(text.getStringExtra("sms_body"), text.getStringExtra("sms_body")!!.startsWith("Hi Sam Lee,\n\n"))
    }

    @Test fun aBookingShowsEverybody() {
        compose.openHarpy(Routes.booking(1), data)
        compose.onNodeWithText("Sam Lee, Groom").performScrollTo().assertIsDisplayed()
        compose.screenshot("booking-contacts")
    }

    @Test fun theListSaysWhoWasFound() {
        compose.openHarpy(Routes.CLIENTS, data)
        compose.onNodeWithText("Search by name, phone or email").performTextInput("sam")
        compose.onNodeWithText("Sam Lee, Groom, 0400 000 010", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Harbour View Events").assertDoesNotExist()
        compose.screenshot("clients-contact")
    }

    @Test fun inTheDark() {
        compose.openHarpy(Routes.client(1), data, dark = true)
        compose.onNodeWithText("Jo Marsh").performScrollTo()
        compose.screenshot("client-contacts-dark")
    }

    @Test fun formInTheDark() {
        compose.openHarpy(Routes.editClient(1), data, dark = true)
        compose.onNodeWithContentDescription("Remove Sam Lee").performScrollTo()
        compose.screenshot("client-contacts-form-dark")
    }

    @Test fun largestText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.client(1), data)
        compose.onNodeWithText("Sam Lee").performScrollTo()
        compose.screenshot("large-client-contacts")
        compose.onNodeWithText("Call").performScrollTo().performClick()
        popup("large-client-contacts-call")
    }

    @Test fun largestTextForm() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.editClient(1), data)
        compose.onNodeWithContentDescription("Remove Sam Lee").performScrollTo()
        compose.screenshot("large-client-contacts-form")
    }
}
