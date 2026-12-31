package app.harpy.feature.followups

import app.harpy.data.*
import app.harpy.feature.bookings.toTell
import app.harpy.feature.reminders.needsAttention
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FollowUpsTest {
    private val today = LocalDate.of(2026, 9, 14).toEpochDay()
    private val clients = listOf(Client(1, "Priya", email = "priya@example.com"), Client(2, "Harbour Events"), Client(3, "Mia"))
    private fun data(vararg bookings: Booking, quotes: List<Invoice> = emptyList(), done: List<FollowUp> = emptyList(), settings: Settings = Settings(businessName = "Willow Harp")) =
        HarpyData(settings = settings, clients = clients, bookings = bookings.toList(), invoices = quotes, followUps = done)
    private fun booking(id: Long, date: Long, type: BookingType = BookingType.WEDDING, status: BookingStatus = BookingStatus.CONFIRMED, added: Long? = null, client: Long? = 1, series: Long? = null, title: String = "") =
        Booking(id, title, type, status, client, date, venue = "Rose Hall", addedOn = added, seriesId = series)
    private fun quote(id: Long, sent: Long, until: Long, booking: Long? = null, status: DocumentStatus = DocumentStatus.SENT) =
        Invoice(id, DocumentKind.QUOTE, "Q-000$id", status, clientId = 1, bookingId = booking, issueDate = sent, dueDate = until)
    private fun HarpyData.found(on: Long = today) = toFollowUp(on).map { it.kind to it.recordId }

    @Test fun anEnquiryGoesQuietAfterAWeek() {
        fun enquiry(added: Long?, date: Long = today + 60, type: BookingType = BookingType.WEDDING) = data(booking(1, date, type, BookingStatus.ENQUIRY, added))
        assertEquals(listOf(FollowUpKind.ENQUIRY to 1L), enquiry(today - 7).found())
        assertTrue(enquiry(today - 6).found().isEmpty())
        assertTrue("nobody knows when it came in", enquiry(null).found().isEmpty())
        assertTrue("the day has gone", enquiry(today - 30, today - 1).found().isEmpty())
        assertTrue(enquiry(today - 9, type = BookingType.FUNERAL).found().isEmpty())
        val item = enquiry(today - 7).toFollowUp(today).single()
        assertEquals("No answer yet from Priya", item.title)
        assertEquals(
            "Hi Priya,\n\nI'm just checking in about harp music for your wedding on 13 November 2026 at Rose Hall. Would you still like to go ahead? I'm happy to answer any questions.",
            item.message,
        )
        assertTrue(enquiry(today - 7, type = BookingType.LESSON).toFollowUp(today).single().message.contains("checking in about harp lessons."))
    }

    @Test fun aSentQuoteTakesOverFromTheEnquiry() {
        val enquiry = booking(1, today + 60, status = BookingStatus.ENQUIRY, added = today - 20)
        assertEquals(listOf(FollowUpKind.QUOTE to 4L), data(enquiry, quotes = listOf(quote(4, today - 8, today + 20, 1))).found())
        assertTrue("give them time to read it", data(enquiry, quotes = listOf(quote(4, today - 2, today + 26, 1))).found().isEmpty())
        assertEquals("it ran out with no answer", listOf(FollowUpKind.ENQUIRY to 1L), data(enquiry, quotes = listOf(quote(4, today - 30, today - 1, 1))).found())
        assertEquals(listOf(FollowUpKind.ENQUIRY to 1L), data(enquiry, quotes = listOf(quote(4, today - 8, today + 20, 1, DocumentStatus.DRAFT))).found())
        assertTrue(data(quotes = listOf(quote(4, today - 8, today + 20, status = DocumentStatus.ACCEPTED))).found().isEmpty())
    }

    @Test fun thanksGoOutOnceAfterTheDay() {
        assertEquals(listOf(FollowUpKind.THANKS to 1L), data(booking(1, today - 2)).found())
        listOf(booking(1, today - 1), booking(1, today - 31), booking(1, today - 5, BookingType.LESSON), booking(1, today - 5, BookingType.FUNERAL), booking(1, today - 5, status = BookingStatus.CANCELLED), booking(1, today - 5, client = null))
            .forEach { assertTrue("$it", data(it).found().isEmpty()) }
        assertEquals("one for each client", listOf(FollowUpKind.THANKS to 2L), data(booking(1, today - 9), booking(2, today - 4)).found())
        assertTrue("a regular night isn't over", data(booking(1, today - 5, BookingType.EVENT, series = 9), booking(2, today + 2, BookingType.EVENT, series = 9)).found().isEmpty())
        val settings = Settings(businessName = "Willow Harp", reviewLink = " https://example.com/review ")
        val message = data(booking(1, today - 2), settings = settings).toFollowUp(today).single().message
        assertTrue(message, message.endsWith("a short review would mean a lot to me:\nhttps://example.com/review"))
        assertFalse(data(booking(1, today - 2)).toFollowUp(today).single().message.contains("review"))
    }

    @Test fun anniversariesShowTheWeekBefore() {
        fun wedding(day: LocalDate) = data(booking(1, day.toEpochDay()))
        val item = wedding(LocalDate.of(2025, 9, 21)).toFollowUp(today).single()
        assertEquals("First wedding anniversary, Priya", item.title)
        assertTrue(wedding(LocalDate.of(2025, 9, 22)).found().isEmpty())
        assertTrue(wedding(LocalDate.of(2025, 9, 13)).found().isEmpty())
        assertEquals("Second wedding anniversary, Priya", wedding(LocalDate.of(2024, 9, 14)).toFollowUp(today).single().title)
        assertTrue("not for the wedding itself", wedding(LocalDate.of(2026, 9, 16)).found().none { it.first == FollowUpKind.ANNIVERSARY })
        // Across New Year, and on a day that most years don't have.
        assertEquals(1, wedding(LocalDate.of(2025, 1, 2)).found(LocalDate.of(2026, 12, 29).toEpochDay()).size)
        assertEquals(1, wedding(LocalDate.of(2024, 2, 29)).found(LocalDate.of(2027, 2, 28).toEpochDay()).size)
        assertEquals("21st wedding anniversary, Priya", wedding(LocalDate.of(2005, 9, 16)).toFollowUp(today).single().title)
        val again = wedding(LocalDate.of(2025, 9, 21)).copy(followUps = listOf(item.done()))
        assertTrue(again.found().isEmpty())
        assertEquals(1, again.found(LocalDate.of(2027, 9, 18).toEpochDay()).size)
    }

    @Test fun theDetailsAreCheckedTheWeekBefore() {
        fun kinds(days: Long, type: BookingType = BookingType.WEDDING, status: BookingStatus = BookingStatus.CONFIRMED) = data(booking(1, today + days, type, status)).found()
        assertEquals(listOf(FollowUpKind.DETAILS to 1L), kinds(7))
        assertEquals(listOf(FollowUpKind.DETAILS to 1L), kinds(2))
        assertTrue(kinds(8).isEmpty())
        assertTrue("too late to change much", kinds(1).isEmpty())
        assertEquals(listOf(FollowUpKind.DETAILS to 1L), kinds(5, type = BookingType.EVENT))
        assertTrue(kinds(5, type = BookingType.LESSON).isEmpty())
        assertTrue(kinds(5, type = BookingType.FUNERAL).isEmpty())
        val nights = (1L..3).map { booking(it, today - 8 + it * 7, BookingType.EVENT, series = 9) }
        assertTrue("they already know how a regular night goes", data(*nights.toTypedArray()).found().none { it.first == FollowUpKind.DETAILS })
        assertEquals("but not the first", listOf(FollowUpKind.DETAILS to 2L), data(nights[1], nights[2]).found())
        assertTrue(kinds(5, status = BookingStatus.ENQUIRY).isEmpty())
        val wedding = data(booking(1, today + 7))
        val item = wedding.toFollowUp(today).single()
        assertEquals("Check the details with Priya", item.title)
        assertEquals("a week is too long to wait", 1, wedding.copy(followUps = listOf(item.askLater(today))).found(today + 1).size)
        assertTrue(wedding.copy(followUps = listOf(item.done())).found(today + 1).isEmpty())
        assertTrue(wedding.copy(settings = Settings(followDetails = false)).found().isEmpty())
    }

    @Test fun theDetailsMessageSaysWhatIsKnownAndAsksForTheRest() {
        val bare = Booking(1, type = BookingType.WEDDING, clientId = 1, date = today + 7, startMinute = 900, endMinute = 1050, setupMinutes = 45, travelMinutes = 30, venue = "Rose Hall", address = "2 Hill St")
        fun message(booking: Booking, songs: List<String> = emptyList()) =
            data(booking).copy(setListItems = songs.mapIndexed { i, title -> SetListItem(id = i + 1L, bookingId = 1, title = title, position = i) }).toFollowUp(today).single().message
        assertEquals(
            "Hi Priya,\n\nI'm looking forward to playing at your wedding on Monday 21 September 2026. Here is what I have written down.\n\n" +
                "Where: Rose Hall, 2 Hill St\n\nWhen I'll arrive: 2:15 pm, to set up\n\nWhen I'll play: 3:00 pm to 5:30 pm\n\n" +
                "Could you also tell me:\n- the best way to bring the harp in, and where I can park\n- the order of the day\n- any music you'd like\n\nAnd please let me know if anything has changed.",
            message(bare),
        )
        val full = message(bare.copy(accessNotes = "Lift at the back", runningOrder = "3:00 pm guests\n3:30 pm processional"), listOf("Canon in D", "Clair de Lune"))
        assertTrue(full, "Getting the harp in: Lift at the back\n\nDetails:\n3:00 pm guests\n3:30 pm processional\n\nMusic:\nCanon in D\nClair de Lune\n\nPlease let me know if anything has changed." in full)
        val event = message(bare.copy(type = BookingType.EVENT, title = "Christmas in the atrium"))
        assertTrue(event, "I'm looking forward to playing for Christmas in the atrium on Monday 21 September 2026." in event)
        assertTrue(event, "Could you also tell me:\n- the best way to bring the harp in, and where I can park\n- any music you'd like\n\n" in event)
        assertTrue("I'm looking forward to playing for you on Monday" in message(bare.copy(type = BookingType.OTHER)))
        assertTrue("Could you also tell me any music you'd like?" in message(bare.copy(accessNotes = "Lift", runningOrder = "3 pm guests")))
        // Knowing the genre, only the pieces are still to ask about.
        val asked = bare.copy(accessNotes = "Lift", runningOrder = "3 pm guests", genres = "Classical\nBossa nova")
        message(asked).let { assertTrue(it, "Details: 3 pm guests\n\nGenre of music: Classical, Bossa nova\n\nCould you also tell me any pieces you'd especially like? And" in it) }
        message(asked, listOf("Canon in D")).let { assertTrue(it, "Genre of music: Classical, Bossa nova\n\nMusic: Canon in D\n\nPlease let me know if anything has changed." in it) }
    }

    @Test fun anAgencyIsNotToldItsTheirWedding() {
        val played = booking(1, today - 3, client = 2)
        val next = booking(2, today + 7, client = 2)
        val lastYear = booking(3, LocalDate.of(2025, 9, 16).toEpochDay(), client = 2)
        val (check, thanks) = data(played, next, lastYear).toFollowUp(today).also { assertEquals("and no anniversary", listOf(FollowUpKind.DETAILS, FollowUpKind.THANKS), it.map { one -> one.kind }) }
        assertEquals("The wedding on 21 September 2026", check.subject)
        assertTrue(check.message, "I'm looking forward to playing at the wedding on Monday 21 September 2026." in check.message)
        assertTrue(thanks.message, "Thank you for having me play at the wedding at Rose Hall. I hope everyone enjoyed the day." in thanks.message)
        // A few days of one wedding are still one wedding, and one that was called off isn't another.
        val own = data(played, booking(2, today + 7, client = 2), booking(3, today + 90, status = BookingStatus.CANCELLED, client = 2)).toFollowUp(today)
        assertTrue(own.first().message, "playing at your wedding on" in own.first().message && own.last().message.contains("Congratulations again"))
    }

    @Test fun aChangeToPassOnIsListedToo() {
        val moved = data(booking(1, today + 40)).copy(untoldChanges = listOf(UntoldChange(1, today + 33, 900, "Rose Hall")))
        assertEquals(listOf("Let Priya know"), moved.needsAttention(today, 600).map { it.title })
        val funeral = data(booking(1, today + 5, BookingType.FUNERAL)).copy(untoldChanges = listOf(UntoldChange(1, today + 4, 900, "Rose Hall")))
        assertTrue("a funeral is only offered on the booking", funeral.needsAttention(today, 600).isEmpty())
        assertEquals(1, funeral.toTell(today).size)
    }

    @Test fun answersAreRemembered() {
        val quiet = data(booking(1, today + 60, status = BookingStatus.ENQUIRY, added = today - 9))
        val item = quiet.toFollowUp(today).single()
        assertTrue(quiet.copy(followUps = listOf(item.done())).found().isEmpty())
        assertEquals(1, quiet.copy(followUps = listOf(item.done())).found(today + 7).size)
        assertTrue(quiet.copy(followUps = listOf(item.stop())).found(today + 40).isEmpty())
        val thanks = data(booking(1, today - 3))
        assertTrue(thanks.copy(followUps = listOf(thanks.toFollowUp(today).single().done())).found(today + 7).isEmpty())
        assertEquals(1, thanks.copy(followUps = listOf(thanks.toFollowUp(today).single().askLater(today))).found(today + 7).size)
    }

    @Test fun eachKindCanBeTurnedOff() {
        val all = data(booking(1, today + 60, status = BookingStatus.ENQUIRY, added = today - 9), booking(2, today - 3, client = 2), booking(3, LocalDate.of(2025, 9, 16).toEpochDay(), client = 3))
        assertEquals(listOf(FollowUpKind.ENQUIRY, FollowUpKind.THANKS, FollowUpKind.ANNIVERSARY), all.found().map { it.first })
        assertTrue(all.copy(settings = Settings(followQuiet = false, followThanks = false, followAnniversaries = false)).found().isEmpty())
    }

    @Test fun homeListsThemOnOneLine() {
        fun titles(data: HarpyData) = data.needsAttention(today, 600).map { it.title }
        val one = data(booking(1, today + 60, status = BookingStatus.ENQUIRY, added = today - 9))
        assertEquals(listOf("No answer yet from Priya"), titles(one))
        val two = one.copy(bookings = one.bookings + booking(3, LocalDate.of(2025, 9, 16).toEpochDay(), client = 3))
        assertEquals(listOf("2 clients to write to"), titles(two))
        assertEquals("only listed once when it's about to expire", listOf("Q-0004 for Priya is about to expire"), titles(data(quotes = listOf(quote(4, today - 20, today + 1)))))
    }
}
