package app.harpy.feature.email

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.Client
import app.harpy.data.ClientContact
import app.harpy.data.HarpyData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ConversationsTest {
    private val own = "kate@example.com"
    private val day = LocalDate.of(2026, 12, 1)
    private fun at(days: Long) = day.plusDays(days).atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private var next = 1L

    private fun from(address: String, subject: String, id: String, answers: String = "", days: Long = 0, name: String = "") =
        MailMessage(next++, MailFolder.INBOX, messageId = id, answers = answers, subject = subject, fromAddress = address, fromName = name, toAddresses = own, date = at(days))

    private fun to(address: String, subject: String, id: String, answers: String = "", days: Long = 0) =
        MailMessage(next++, MailFolder.SENT, messageId = id, answers = answers, subject = subject, fromAddress = own, toAddresses = address, date = at(days), mine = true, seen = true)

    @Test fun answersJoinTheEmailTheyAnswer() {
        val all = conversationsOf(
            listOf(
                from("priya@example.com", "Harp for our wedding", "a@x"), to("priya@example.com", "Re: Harp for our wedding", "b@x", "a@x", 1),
                from("priya@example.com", "Re: Harp for our wedding", "c@x", "a@x b@x", 2), from("tom@example.com", "Lesson", "d@x", days = 1),
            ),
            own,
        )
        assertEquals(listOf(listOf("a@x", "b@x", "c@x"), listOf("d@x")), all.map { c -> c.emails.map { it.messageId } })
        assertEquals("Harp for our wedding", all[0].subject)
        assertEquals(listOf("priya@example.com"), all[0].others(own))
        assertTrue(all[0].unread)
    }

    @Test fun answersToAnEmailThatIsNotHereStillJoinEachOther() {
        val all = conversationsOf(listOf(from("p@example.com", "Re: Hi", "b@x", "gone@x"), from("p@example.com", "Re: Hi", "c@x", "gone@x", 1)), own)
        assertEquals(1, all.size)
    }

    @Test fun anAnswerThatDoesNotSayWhatItAnswersIsMatchedBySubjectAndPerson() {
        val first = to("priya@example.com", "Your quote", "a@x")
        assertEquals(1, conversationsOf(listOf(first, from("priya@example.com", "RE: Your quote", "b@x", days = 3)), own).size)
        assertEquals(2, conversationsOf(listOf(first, from("tom@example.com", "RE: Your quote", "b@x", days = 3)), own).size)
        assertEquals(2, conversationsOf(listOf(first, from("priya@example.com", "RE: Your quote", "b@x", days = 90)), own).size)
        // The same words again, but not as an answer, is something new.
        assertEquals(2, conversationsOf(listOf(first, from("priya@example.com", "Your quote", "b@x", days = 3)), own).size)
    }

    @Test fun anEmailInTwoFoldersShowsOnce() {
        val self = from(own, "Note to self", "a@x")
        val all = conversationsOf(listOf(self, self.copy(id = 99, folder = MailFolder.SENT)), own)
        assertEquals(listOf(self.id), all.single().emails.map { it.id })
    }

    private val data = HarpyData(
        clients = listOf(Client(1, "Priya Nair", email = "Priya@Example.com, p.nair@work.example"), Client(2, "Tom", email = "tom@example.com")),
        bookings = listOf(
            Booking(1, clientId = 1, date = day.minusDays(100).toEpochDay()), Booking(2, clientId = 1, date = day.plusDays(20).toEpochDay()),
            Booking(3, clientId = 1, date = day.plusDays(5).toEpochDay(), status = BookingStatus.CANCELLED), Booking(4, clientId = 1, date = day.plusDays(200).toEpochDay()),
            Booking(5, clientId = 2, date = day.minusDays(3).toEpochDay()),
        ),
    )
    private fun one(vararg messages: MailMessage) = conversationsOf(messages.toList(), own).single()

    @Test fun aClientIsKnownByAnyOfTheirAddresses() {
        assertEquals(1L, data.clientIn(one(from("p.nair@work.example", "Hi", "a@x")), own)?.id)
        assertEquals(1L, data.clientIn(one(to("priya@example.com", "Hi", "a@x")), own)?.id)
        assertNull(data.clientIn(one(from("nair@work.example", "Hi", "a@x")), own))
        assertNull(HarpyData(clients = listOf(Client(1, "No address"))).clientAt(""))
    }

    @Test fun anAccountsDepartmentBelongsToItsClient() {
        val two = data.copy(clients = listOf(Client(1, "Mia", email = "mia@example.com", businessName = "Perth Events", invoiceEmail = "accounts@example.com"), Client(2, "Perth accounts", email = "accounts@example.com")))
        assertEquals("somebody's own address counts first", 2L, two.clientAt("accounts@example.com")?.id)
        val one = two.copy(clients = two.clients.take(1))
        assertEquals(1L, one.clientAt("Accounts@example.com")?.id)
        assertEquals("Perth Events" to "Mia", one.nameAt("accounts@example.com", emptyList()) to one.nameAt("mia@example.com", emptyList()))
    }

    private val together = data.copy(
        clientContacts = listOf(
            ClientContact(1, 1, "Sam Lee", "Groom", email = "sam@example.com"), ClientContact(2, 1, role = "Home", email = "home@example.com"),
            ClientContact(3, 1, "Jo Marsh", "Planner", email = "jo@example.com"), ClientContact(4, 2, "Jo Marsh", "Planner", email = "jo@example.com, tom@example.com"),
        ),
    )

    @Test fun everybodyThereIsToReachBelongsToTheirClient() {
        assertEquals(1L, together.clientIn(one(from("Sam@example.com", "Hi", "a@x")), own)?.id)
        assertEquals(2L, together.bookingFor(one(from("sam@example.com", "Hi", "a@x")), own, emptyList())?.id)
        assertEquals("an address of the client's own counts first", 2L, together.clientAt("tom@example.com")?.id)
        assertEquals(listOf("Sam Lee", "Priya Nair", "Tom"), listOf("sam@example.com", "home@example.com", "tom@example.com").map { together.nameAt(it, emptyList()) })
        assertEquals(listOf("Priya@Example.com", "p.nair@work.example", "sam@example.com", "home@example.com", "jo@example.com"), together.addressesOf(together.client(1)!!))
        val accounts = together.copy(clients = together.clients.map { it.copy(businessName = "Nair Events", invoiceEmail = "sam@example.com") })
        assertEquals("their own name, and not the business", "Sam Lee", accounts.nameAt("sam@example.com", emptyList()))
    }

    @Test fun whoElseItCanGoToIsOfferedWhileWriting() {
        fun offered(sendTo: String) = together.suggestedFor(sendTo).map { it.who }
        assertEquals("the others about the same client", listOf("Priya Nair, Home", "Sam Lee, Groom", "Jo Marsh, Planner"), offered("priya@example.com"))
        assertEquals(listOf("Priya Nair", "Priya Nair, Home", "Jo Marsh, Planner"), offered("sam@example.com, "))
        assertEquals("by the name of the client", listOf("Priya Nair", "Priya Nair, Home"), offered("nair"))
        assertEquals(listOf("Sam Lee, Groom"), offered("tom@example.com, groo"))
        assertEquals("and by the address", listOf("Sam Lee, Groom"), offered("sam@"))
        assertEquals(emptyList<String>(), offered(""))
        assertEquals("nobody known", emptyList<String>(), offered("new@example.com"))
        fun chosen(sendTo: String) = together.withSuggestion(sendTo, together.suggestedFor(sendTo).last())
        assertEquals("priya@example.com, jo@example.com", chosen("priya@example.com"))
        assertEquals("tom@example.com, sam@example.com", chosen("tom@example.com,groo"))
        assertEquals("sam@example.com", chosen(" sam "))
        assertEquals("the first of two", "Priya@Example.com", together.withSuggestion("pri", together.suggestedFor("pri").first()))
    }

    @Test fun anEnquiryFormIsFromThePersonWhoFilledItIn() {
        val form = from("forms@website.example", "New enquiry", "a@x").copy(replyTo = "tom@example.com")
        assertEquals(2L, data.clientIn(one(form), own)?.id)
        assertEquals("tom@example.com", one(form).others(own).first())
    }

    @Test fun aConversationIsAboutTheNextBookingUnlessToldOtherwise() {
        val chat = one(from("priya@example.com", "Hi", "a@x"))
        assertEquals(2L, data.bookingFor(chat, own, emptyList())?.id)
        assertEquals(4L, data.bookingFor(chat, own, listOf(BookingChoice("a@x", 4)))?.id)
        assertNull(data.bookingFor(chat, own, listOf(BookingChoice("a@x", null))))
        // The chosen booking has been deleted since.
        assertEquals(2L, data.bookingFor(chat, own, listOf(BookingChoice("a@x", 77)))?.id)
        assertEquals(5L, data.bookingFor(one(from("tom@example.com", "Thanks", "b@x")), own, emptyList())?.id)
        assertNull(data.bookingFor(one(from("new@example.com", "Hi", "c@x")), own, emptyList()))
    }

    @Test fun onlyTheRightEmailIsAnnounced() {
        val client = from("priya@example.com", "Time change", "a@x", name = "P")
        val stranger = from("new@example.com", "Enquiry", "b@x", name = "Sam")
        val news = from("news@shop.example", "Sale", "c@x").copy(bulk = true)
        val state = MailState(ready = true, messages = listOf(client, stranger, news))
        fun titles(alerts: MailAlerts) = data.emailNotices(listOf(client, stranger, news), state, alerts).map { it.title }.toSet()
        assertEquals(emptySet<String>(), titles(MailAlerts.NEVER))
        assertEquals(setOf("Priya Nair"), titles(MailAlerts.CLIENTS))
        assertEquals(setOf("Priya Nair", "Sam"), titles(MailAlerts.ALL))
        assertEquals("conversation/${client.id}", data.emailNotices(listOf(client), state, MailAlerts.ALL).single().route)
    }
}
