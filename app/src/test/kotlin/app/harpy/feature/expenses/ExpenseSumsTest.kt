package app.harpy.feature.expenses

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.Expense
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.data.Trip
import app.harpy.domain.businessCents
import app.harpy.domain.byCar
import app.harpy.domain.deductibleCents
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpenseSumsTest {
    private val today = LocalDate.of(2026, 12, 24).toEpochDay()

    @Test fun businessShareRoundsToTheNearestCent() {
        assertEquals(2_200L, Expense(date = 0, amountCents = 5_500, businessPercent = 40).businessCents)
        assertEquals(330L, Expense(date = 0, amountCents = 1_001, businessPercent = 33).businessCents)
        assertEquals("half a cent rounds up", 50L, Expense(date = 0, amountCents = 99, businessPercent = 50).businessCents)
        assertEquals(5_500L, Expense(date = 0, amountCents = 5_500).businessCents)
    }

    @Test fun gstIsTheBusinessShareAndComesOffTheExpense() {
        assertEquals(200L, GstDraft(GstOnReceipt.ALL).claimable(5_500, 40))
        assertEquals(0L, GstDraft(GstOnReceipt.NONE, 500).claimable(5_500, 40))
        assertEquals(128L, GstDraft(GstOnReceipt.SOME, 320).claimable(5_500, 40))
        assertEquals(2_000L, Expense(date = 0, amountCents = 5_500, businessPercent = 40, gstCents = 200).deductibleCents)
        assertTrue(GstDraft(GstOnReceipt.SOME, 501).tooMuch(5_500))
        assertFalse(GstDraft(GstOnReceipt.SOME, 500).tooMuch(5_500))
    }

    @Test fun gstOpensTheWayItWasEntered() {
        for (percent in 1..100) for (entered in listOf(GstDraft(GstOnReceipt.ALL), GstDraft(GstOnReceipt.NONE), GstDraft(GstOnReceipt.SOME, 320), GstDraft(GstOnReceipt.SOME, 777))) {
            val stored = entered.claimable(9_999, percent)
            val opened = GstDraft.from(9_999, percent, stored)
            if (stored > 0) assertEquals("$percent%", entered.on, opened.on)
            assertEquals("saving again must not drift, $percent%", stored, opened.claimable(9_999, percent))
        }
        assertEquals(GstDraft(GstOnReceipt.NONE), GstDraft.from(0, 0, 0))
    }

    @Test fun eachCarHasItsOwnLimitWhateverTheSpelling() {
        val cars = listOf(
            Trip(date = 1, car = "subaru ", kmTenths = 30_000), Trip(date = 3, car = "Subaru", kmTenths = 25_000),
            Trip(date = 2, car = "", kmTenths = 100),
        ).byCar()
        assertEquals(listOf("Subaru", ""), cars.map { it.car })
        assertEquals(listOf(50_000L, 100L), cars.map { it.claimableTenths })
        assertEquals(listOf(5_000L, 0L), cars.map { it.overTenths })
    }

    @Test fun yearsRunNewestFirstAndAlwaysHaveThisOne() {
        val days = listOf(LocalDate.of(2025, 6, 30), LocalDate.of(2025, 7, 1), LocalDate.of(2024, 12, 1)).map { it.toEpochDay() }
        assertEquals(listOf("2026-27", "2025-26", "2024-25"), yearsWith(days, today).map { it.label })
        assertEquals(listOf("2026-27"), yearsWith(emptyList(), today).map { it.label })
    }

    @Test fun onlyBookingsDrivenToAreSuggested() {
        val gig = Booking(1, date = today - 3, returnKmTenths = 620, venue = "Hall")
        val data = HarpyData(
            bookings = listOf(
                gig, gig.copy(id = 2, date = today, status = BookingStatus.COMPLETED, returnKmTenths = 0),
                gig.copy(id = 3, date = today + 1), gig.copy(id = 4, status = BookingStatus.CANCELLED), gig.copy(id = 5, status = BookingStatus.ENQUIRY),
                Booking(6, "Lesson at home", BookingType.LESSON, date = today - 1), gig.copy(id = 7, date = today - 5),
            ),
            trips = listOf(Trip(1, today - 5, bookingId = 7)),
        )
        assertEquals(listOf(2L, 1L), data.bookingsWithoutTrip(today).map { it.id })
    }

    @Test fun tripIsFilledInFromItsBooking() {
        val booking = Booking(9, clientId = 1, date = today, venue = "Sandalford Estate", address = "Caversham WA", returnKmTenths = 620)
        val data = HarpyData(clients = listOf(Client(1, "Priya Nair")), bookings = listOf(booking), settings = Settings(defaultCar = "Outback"))
        assertEquals(Trip(0, today, "Wedding, Priya Nair", "Home", "Sandalford Estate, Caversham WA", 620, "Outback", 9, returnTrip = true), data.tripFrom(booking))
        val noDefault = data.copy(settings = Settings(), trips = listOf(Trip(1, today, car = "Van"), Trip(2, today - 1, car = "van")))
        assertEquals("the last car used", "Van", noDefault.tripFrom(booking).car)
        assertEquals("", data.copy(settings = Settings()).tripFrom(booking).car)
    }

    @Test fun earlierEntriesAreSuggestedOnce() {
        val data = HarpyData(
            expenses = listOf("Strings Direct", "strings direct ", "Harp Shop", "", "Telco", "Luthier").mapIndexed { i, s -> Expense(i + 1L, today - i, s) },
            trips = listOf(Trip(1, today, "Rehearsal", toPlace = "Fremantle"), Trip(2, today, "rehearsal", toPlace = "Fremantle"), Trip(3, today, "Wedding", bookingId = 1)),
        )
        assertEquals(listOf(1L, 3L, 5L), data.pastSuppliers("").map { it.id })
        assertEquals(listOf("Strings Direct"), data.pastSuppliers("STR").map { it.supplier })
        assertEquals("nothing to offer once it is typed in full", emptyList<Expense>(), data.pastSuppliers("harp shop"))
        assertEquals(listOf(1L), data.pastTrips("").map { it.id })
    }

    private fun paid(supplier: String, vararg days: LocalDate) =
        days.map { Expense(it.toEpochDay(), it.toEpochDay(), supplier, amountCents = 5_500) }.sortedByDescending { it.date }

    private fun due(vararg bills: List<Expense>) = HarpyData(expenses = bills.toList().flatten().sortedByDescending { it.date }).billsDue(today)

    @Test fun regularBillsAreOfferedOnceTheyShouldHaveArrived() {
        val monthly = paid("Phone plan", LocalDate.of(2026, 9, 22), LocalDate.of(2026, 10, 22), LocalDate.of(2026, 11, 22))
        val yearly = paid("Musicians' Insurance", LocalDate.of(2024, 12, 20), LocalDate.of(2025, 12, 12))
        val quarterly = paid("Storage unit", LocalDate.of(2026, 6, 24), LocalDate.of(2026, 9, 24)) + paid("Storage unit", LocalDate.of(2026, 3, 24))
        assertEquals(
            listOf(Triple("Musicians' Insurance", HowOften.YEARLY, LocalDate.of(2026, 12, 12)), Triple("Phone plan", HowOften.MONTHLY, LocalDate.of(2026, 12, 22)), Triple("Storage unit", HowOften.QUARTERLY, LocalDate.of(2026, 12, 24))),
            due(monthly, yearly, quarterly).map { Triple(it.last.supplier, it.howOften, LocalDate.ofEpochDay(it.due)) },
        )
    }

    @Test fun notEverythingBoughtTwiceIsABill() {
        assertEquals("not due yet", 0, due(paid("Phone plan", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1))).size)
        assertEquals("probably cancelled", 0, due(paid("Phone plan", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 1))).size)
        assertEquals("a month apart, but only once", 0, due(paid("Harp Strings Direct", LocalDate.of(2026, 10, 20), LocalDate.of(2026, 11, 20))).size)
        assertEquals("no pattern", 0, due(paid("Harp Strings Direct", LocalDate.of(2026, 5, 2), LocalDate.of(2026, 10, 20), LocalDate.of(2026, 11, 20))).size)
        assertEquals("nameless", 0, due(paid("", LocalDate.of(2026, 9, 22), LocalDate.of(2026, 10, 22), LocalDate.of(2026, 11, 22))).size)
    }

    @Test fun aKnownPlaceBringsItsDistance() {
        val lesson = Booking(5, "Lesson", BookingType.LESSON, date = today, address = "3 Sample St ")
        val data = HarpyData(bookings = listOf(lesson), trips = listOf(Trip(1, today - 7, "Lesson", toPlace = "3 sample st", kmTenths = 184), Trip(2, today - 14, "Lesson", toPlace = "3 Sample St", kmTenths = 200)))
        assertEquals("the latest one", 184L, data.tripFrom(lesson).kmTenths)
        assertEquals("its own distance comes first", 90L, data.tripFrom(lesson.copy(returnKmTenths = 90)).kmTenths)
        assertEquals(0L, data.tripFrom(lesson.copy(address = "4 Sample St")).kmTenths)
        assertEquals("no place, no guess", 0L, data.copy(trips = listOf(Trip(1, today, kmTenths = 50))).tripFrom(lesson.copy(address = "")).kmTenths)
    }

    @Test fun skippedBookingsAreOnlyThereWhenAskedFor() {
        val data = HarpyData(bookings = listOf(Booking(1, "Wedding", date = today, venue = "Vineyard", tripSkipped = true)))
        assertEquals(0, data.bookingsWithoutTrip(today).size)
        assertEquals(1, data.bookingsToDriveTo(today).size)
    }

    @Test fun aDayOfLessonsAtASchoolIsOneDrive() {
        val lessons = (0..4).map { Booking(it + 1L, type = BookingType.LESSON, clientId = it + 1L, date = today - 1, startMinute = 540 + it * 30, endMinute = 570 + it * 30, venue = "Hillside College", returnKmTenths = 300) }
        val evening = Booking(9, "Recital", date = today - 1, startMinute = 19 * 60, endMinute = 20 * 60, venue = "Hillside College", returnKmTenths = 300)
        val data = HarpyData(bookings = lessons + evening)
        assertEquals("the harpist went home before the recital", listOf(1L, 9L), data.bookingsWithoutTrip(today).map { it.id }.sorted())
        assertEquals("any of them can still be chosen", 6, data.bookingsToDriveTo(today).size)
        val trip = data.tripFrom(lessons[0])
        assertEquals(300L to "Lesson and 4 more", trip.kmTenths to trip.purpose)
        val logged = data.copy(trips = listOf(trip.copy(id = 1, bookingId = 3)))
        assertEquals("logged for any of them", listOf(9L), logged.bookingsWithoutTrip(today).map { it.id })
        assertEquals(0, logged.extraDrives(logged.trips))
        val twice = lessons.map { data.tripFrom(it).copy(id = it.id) } + data.tripFrom(evening).copy(id = 9)
        assertEquals("the way Harpy used to add them", 4, data.copy(trips = twice).extraDrives(twice))
        val first = data.copy(bookings = listOf(lessons[0].copy(tripSkipped = true)) + lessons.drop(1))
        assertEquals("the next one, when only the first wasn't driven to", listOf(2L), first.bookingsWithoutTrip(today).map { it.id })
    }
}
