package app.harpy.feature.expenses

import app.harpy.data.Booking
import app.harpy.data.Client
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.data.Trip
import app.harpy.platform.routeLink
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TripSumsTest {
    private val today = 20_812L
    private val home = "12 Sample Street, Fremantle"

    @Test fun aReturnTripIsCountedOnce() {
        val there = Trip(1, today, returnTrip = true).withLeg(155)
        assertEquals("typed each way, stored as the whole drive", 310L, there.kmTenths)
        assertEquals(155L, there.legTenths)
        assertEquals("one way is just as far, once", 155L, there.withReturn(false).kmTenths)
        assertEquals(there, there.withReturn(false).withReturn(true))
        assertEquals("nothing typed yet", 0L, Trip(1, today, returnTrip = false).withReturn(true).kmTenths)
    }

    @Test fun aTripFromBeforeHarpyAskedKeepsItsTotal() {
        val old = Trip(1, today, kmTenths = 215)
        assertEquals(215L, old.legTenths)
        assertEquals(listOf(215L, 215L), listOf(true, false).map { old.withReturn(it).kmTenths })
        assertEquals("half of 21.5 km, to the nearest 100 m", 108L, old.withReturn(true).legTenths)
    }

    @Test fun routesAreNamed() {
        assertEquals("Home to Fremantle", Trip(date = today, toPlace = "Fremantle").route)
        assertEquals("Fremantle", Trip(date = today, fromPlace = "", toPlace = "Fremantle").route)
        assertEquals("", Trip(date = today).route)
        assertEquals(listOf("Return", "One way", ""), listOf(true, false, null).map { Trip(date = today, returnTrip = it).wayLabel })
    }

    private fun startedFrom(vararg places: String) = HarpyData(trips = places.mapIndexed { i, place -> Trip(i + 1L, today - i, fromPlace = place, toPlace = "Hall", returnTrip = true) })

    @Test fun newTripsStartWhereTheLastOnesDid() {
        assertEquals("Home", HarpyData().usualStart())
        assertEquals(home, startedFrom(home).usualStart())
        assertEquals("the new address, once it is used twice", home, startedFrom(home, "$home ", "Home", "Home").usualStart())
        assertEquals("one night away", "Home", startedFrom("Hotel, Albany", "Home", "Home").usualStart())
        val oneWay = Trip(9, today + 1, fromPlace = "Workshop", toPlace = "Home", returnTrip = false)
        assertEquals("the way back from somewhere", home, startedFrom(home).let { it.copy(trips = listOf(oneWay) + it.trips) }.usualStart())
    }

    @Test fun placesAreOfferedOnce() {
        val data = HarpyData(
            settings = Settings(address = "12 Sample Street,\nFremantle"),
            clients = listOf(Client(1, "Priya", address = "5 Hidden Lane")),
            bookings = listOf(Booking(1, clientId = 1, date = today, venue = "Vineyard", address = "Example Road,\nCaversham")),
            trips = listOf(Trip(1, today, toPlace = "Town Hall"), Trip(2, today, fromPlace = "town hall", toPlace = "Studio"), Trip(3, today, fromPlace = home.uppercase(), toPlace = "Library")),
        )
        assertEquals(listOf(home, "Home", "town hall"), data.startsLike(""))
        assertEquals("what is in the field already", listOf(home, "town hall"), data.startsLike("", not = "Home"))
        assertEquals(listOf("town hall"), data.startsLike("TOWN"))
        assertEquals("starting where another trip ended", listOf("Studio"), data.startsLike("stu"))
        assertEquals(emptyList<String>(), data.startsLike("Town Hall"))
        assertEquals(listOf("Town Hall", "Studio", "Library"), data.endsLike("", null))
        assertEquals("the booking's own, then its client's", listOf("Vineyard, Example Road, Caversham", "5 Hidden Lane", "Town Hall"), data.endsLike("", data.booking(1)))
        assertEquals("found by typing", listOf("5 Hidden Lane"), data.endsLike("hidden", null))
        assertEquals(listOf("Vineyard, Example Road, Caversham"), data.endsLike("vine", null))
    }

    @Test fun anEarlierDistanceComesWithItsStart() {
        val gig = Booking(5, "Gig", date = today, venue = "Vineyard", address = "Example Road,\nCaversham")
        val place = "Vineyard, Example Road, Caversham"
        val fromHotel = Trip(1, today - 1, "Gig", "Hotel", place, 80, returnTrip = true)
        val fromHome = Trip(2, today - 2, "Gig", home, place, 620, returnTrip = true)
        val passingBy = Trip(3, today, "Gig", "Town Hall", place, 40, returnTrip = false)
        fun filled(vararg trips: Trip) = HarpyData(bookings = listOf(gig), trips = trips.toList()).tripFrom(gig).let { Triple(it.fromPlace, it.kmTenths, it.returnTrip) }
        assertEquals("no trip there yet", Triple("Home", 0L, true), filled())
        assertEquals("one way isn't the whole drive", Triple("Home", 0L, true), filled(passingBy))
        assertEquals(Triple("Hotel", 80L, true), filled(fromHotel))
        val usual = Trip(4, today - 3, "Rehearsal", home, "Studio", 100, returnTrip = true)
        assertEquals("from the usual start before a later one from elsewhere", Triple(home, 620L, true), filled(passingBy, fromHotel, fromHome, usual))
        assertEquals("a booking's own distance is already there and back", 700L, HarpyData(trips = listOf(fromHome)).tripFrom(gig.copy(returnKmTenths = 700)).kmTenths)
    }

    @Test fun mapsWorksOutWhereHomeIs() {
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=Caf%C3%A9%20%26%20Bar&travelmode=driving", routeLink("Home ", " Café & Bar").toString())
        assertEquals("https://www.google.com/maps/dir/?api=1&origin=Studio&destination=Hall&travelmode=driving", routeLink("Studio", "Hall").toString())
    }
}
