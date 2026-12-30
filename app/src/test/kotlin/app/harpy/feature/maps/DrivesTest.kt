package app.harpy.feature.maps

import app.harpy.data.Booking
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.data.Trip
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivesTest {
    private val home = "1 Example Street, Fremantle WA 6160"
    private val barn = FoundPlace("ChIJbarn", "Banksia Barn", "3210 Example Road, Caversham WA", named = true)
    private val barnAddress = "3210 Example Rd, Caversham WA 6055"
    private val saturday = LocalDate.of(2027, 1, 30).toEpochDay()
    private val new = PlaceForm(Booking(date = saturday, startMinute = 900, endMinute = 960, travelMinutes = 30, setupMinutes = 45), Lookup())
    private val drive = Drive(1_975, 31_240, traffic = true)

    private fun PlaceForm.edit(change: Booking.() -> Booking) = copy(booking = booking.change())
    private fun PlaceForm.typedMinutes(minutes: Int) = PlaceForm(booking.copy(travelMinutes = minutes), lookup.copy(ownMinutes = true))
    private fun PlaceForm.travel() = booking.travelMinutes to booking.returnKmTenths
    private fun PlaceForm.driven(drive: Drive? = this@DrivesTest.drive) = answered(DriveAnswer(question(home, needsDate = false)!!, drive))
    private fun chosen() = new.choose(barn, underAddress = false).found(barnAddress)

    @Test fun whereTheySetOffFrom() {
        fun start(address: String = "", own: String = "", trips: List<Trip> = emptyList()) = HarpyData(settings = Settings(address = address, startAddress = own), trips = trips).driveStart()
        fun trip(from: String) = Trip(date = saturday, purpose = "Wedding", fromPlace = from, toPlace = "Banksia Barn", kmTenths = 100, returnTrip = true)
        assertEquals("", start())
        assertEquals(home, start("1 Example Street,\nFremantle WA 6160"))
        assertEquals("12 Sample Street, Fremantle", start(home, trips = listOf(trip("12 Sample Street, Fremantle"))))
        assertEquals("nobody can work out a drive from Home", home, start(home, trips = listOf(trip("Home"))))
        for (box in listOf("PO Box 12, Fremantle WA 6959", "P.O. Box 12, Fremantle", "GPO Box 12, Perth", "Locked Bag 5, Perth")) assertEquals(box, "", start(box))
        assertEquals("what they told Harpy comes first", "The Studio, Example Lane", start(home, "The Studio, Example Lane", listOf(trip("12 Sample Street"))))
    }

    @Test fun aPlaceFromTheListFillsInEverything() {
        val choosing = new.edit { copy(venue = "banks") }.choose(barn, underAddress = false)
        assertEquals("Banksia Barn" to "", choosing.booking.venue to choosing.booking.address)
        assertNull("its address is still to come", choosing.question(home, needsDate = false))
        val found = choosing.found("Banksia Barn, $barnAddress")
        assertEquals("the name isn't said twice", barnAddress, found.booking.address)
        assertEquals(DriveQuestion(home, barnAddress, "ChIJbarn", saturday * 1440 + 14 * 60 + 15), found.question(home, needsDate = false))
        assertNull("nobody knows where from", found.question("", needsDate = false))
        assertNull("nor when, so there is no traffic", found.question(home, needsDate = true)!!.arrive)

        val done = found.driven()
        assertEquals("32 min 55 s is 35 minutes, and 31.24 km is 62.5 there and back", 35 to 625L, done.travel())
        assertFalse(done.differs)
        assertEquals("Google Maps says 33 min and 31.2 km each way from $home. That's in the usual traffic, to be there by 2:15 pm.", done.lookup.words())
    }

    @Test fun aStreetAddressIsNotAVenue() {
        val street = FoundPlace("ChIJstreet", "12 Sample Street", "Fremantle WA", named = false)
        assertEquals("", new.edit { copy(venue = "12 sam") }.choose(street, underAddress = false).booking.venue)
        assertEquals("one that was named stays", "Priya's garden", new.edit { copy(venue = "Priya's garden") }.choose(street, underAddress = true).booking.venue)
        assertEquals("a place found under Address names the venue too", "Banksia Barn", new.choose(barn, underAddress = true).booking.venue)
        assertEquals("unless it has a name", "The barn", new.edit { copy(venue = "The barn") }.choose(barn, underAddress = true).booking.venue)
    }

    @Test fun anAddressCanBeTyped() {
        val typed = new.edit { copy(address = "5/12 Sample Street,\nFremantle") }
        assertNull("nothing is asked while they type", typed.question(home, needsDate = false))
        val done = typed.typedAddress()
        assertEquals("5/12 Sample Street, Fremantle" to "", done.question(home, needsDate = false)!!.let { it.to to it.place })
        assertEquals("blank again", null, done.driven().edit { copy(address = "") }.typedAddress().question(home, needsDate = false))

        val gate = chosen().driven().edit { copy(address = "$barnAddress, use the back gate") }
        assertEquals("more about the same place", gate, gate.typedAddress())
        assertEquals("another place", "ChIJbarn" to "", gate.lookup.place to gate.edit { copy(address = "7 Example Road") }.typedAddress().lookup.place)
    }

    @Test fun whatTheHarpistTypedStays() {
        val typed = new.typedMinutes(50).choose(barn, underAddress = false).found(barnAddress).driven()
        assertEquals("the kilometres weren't typed", 50 to 625L, typed.travel())
        assertTrue(typed.differs)
        assertEquals(35 to 625L, typed.useGoogles().travel())
        assertEquals("from now on Google's are kept up with", 45, typed.useGoogles().driven(drive.copy(seconds = 2_500)).booking.travelMinutes)
        assertEquals("a later time doesn't change it", 50, typed.driven(drive.copy(seconds = 2_500)).booking.travelMinutes)
        val hall = typed.choose(FoundPlace("ChIJhall", "Hall", "", named = true), underAddress = false).found("Sample Ave").driven()
        assertEquals("but it was for the last place", 35, hall.booking.travelMinutes)
    }

    @Test fun aVenueFromBeforeIsAskedAboutAgain() {
        val past = Booking(date = saturday - 90, venue = "Banksia Barn", address = "3210 Example Road,\nCaversham", travelMinutes = 60, returnKmTenths = 600, accessNotes = "Ramp")
        val before = new.playedBefore(past)
        assertEquals("right away, as it was then", 60 to 600L, before.travel())
        val now = before.driven()
        assertEquals(35 to 625L, now.travel())
        assertTrue(now.lookup.words(), now.lookup.words().endsWith("Last time you allowed 1 hr."))
        assertFalse("only when it was more", "Last time" in new.playedBefore(past.copy(travelMinutes = 35)).driven().lookup.words())
    }

    @Test fun whatGoogleSaid() {
        val found = chosen()
        fun words(drive: Drive?, needsDate: Boolean = false) = found.answered(DriveAnswer(found.question(home, needsDate)!!, drive)).lookup.words()
        assertEquals("Google Maps says 33 min and 31.2 km each way from $home. That's without traffic. Choose the date to allow for it.", words(drive.copy(traffic = false), needsDate = true))
        assertEquals("Google Maps says 33 min and 31.2 km each way from $home. That's without traffic.", words(drive.copy(traffic = false)))
        assertTrue(words(drive.copy(endUnsure = true)).endsWith("It only knew part of the address, so check that it's right."))
        assertTrue(words(drive.copy(startUnsure = true)).endsWith("It only knew part of the address you set off from."))
        assertEquals("Google Maps knows no way to drive there. Check the address, or fill in the travel yourself.", words(null))
        assertEquals("the travel is left alone", 30 to 0L, found.driven(null).travel())
        assertEquals("", Lookup().words())
    }

    @Test fun aLateAnswerForAnotherPlaceIsDropped() {
        val typed = new.choose(barn, underAddress = false).edit { copy(address = "7 Example Road") }.let { it.copy(lookup = it.lookup.copy(choosing = null)) }
        assertEquals("they typed one themselves while it was on its way", typed, typed.found(barnAddress))
    }
}
