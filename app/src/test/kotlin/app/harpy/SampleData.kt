package app.harpy

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import java.time.LocalDate

/** A made-up harpist's business, with dates relative to [today] so every screen has something to show. */
object SampleData {
    fun create(today: Long = LocalDate.now().toEpochDay()) = HarpyData(
        settings = Settings(
            businessName = "Willow Harp", abn = "51 824 753 556", phone = "0400 000 000", email = "hello@example.com",
            address = "1 Example Street, Fremantle WA 6160", paymentDetails = "Willow Harp\nBSB 000-000\nAccount 00000000",
            travelFeeCentsPerKm = 150, defaultCar = "Subaru Outback", nextQuoteNumber = 2, nextInvoiceNumber = 5,
        ),
        clients = listOf(
            Client(1, "Priya Nair", "0400 000 001", "priya@example.com"),
            Client(2, "Tom Whitlam", "0400 000 002", "tom@example.com", notes = "Lessons for his daughter Isla"),
            Client(
                3, "Harbour View Events", "08 5550 0000", "events@example.com", "2 Example Road, Perth WA 6000",
                businessName = "Harbour View Events Pty Ltd", abn = "10 000 000 000", invoiceEmail = "accounts@example.com",
            ),
        ),
        bookings = listOf(
            Booking(
                1, "", BookingType.WEDDING, BookingStatus.CONFIRMED, 1, today + 1, 15 * 60, 17 * 60 + 30, 45, 45, "Sandalford Estate",
                "3210 West Swan Road, Caversham WA", 620, "3:00 pm prelude as guests arrive\n3:30 pm processional\n4:15 pm drinks",
                "Black formal", "Gravel path from the car park, no stairs. Marquee gives shade until 5 pm.", "Ask for Jo at the gate.", harp = HarpType.PEDAL,
            ),
            Booking(2, "Isla's lesson", BookingType.LESSON, clientId = 2, date = today + 3, startMinute = 960, endMinute = 1005, studentId = 1, harp = HarpType.LEVER),
            Booking(3, "Christmas in the atrium", BookingType.EVENT, clientId = 3, date = today + 9, startMinute = 1110, endMinute = 1260, travelMinutes = 25, setupMinutes = 40, venue = "Harbour View Hotel", returnKmTenths = 384, harp = HarpType.PEDAL, paCents = 15_000),
            Booking(4, "", BookingType.FUNERAL, BookingStatus.ENQUIRY, null, today + 9, 660, 720, 30, 30, "Karrakatta Chapel"),
            Booking(5, "", BookingType.EVENT, BookingStatus.COMPLETED, 3, today - 12, 1080, 1260, 25, 40, "Harbour View Hotel", returnKmTenths = 384),
        ),
        students = listOf(Student(1, 2, "Isla", "Grade 2", "Play at the school concert in June")),
        lessonNotes = listOf(
            LessonNote(1, 1, null, today - 4, "Bars 1 to 16 of Greensleeves, both hands", "Greensleeves to bar 24, slowly\nC major scale, two octaves"),
            LessonNote(2, 1, null, today - 11, "Placing both hands before playing", "Greensleeves bars 1 to 16, hands apart"),
        ),
        packing = listOf("Harp and cover", "Tuning key", "Spare strings", "Stool").mapIndexed { i, s -> PackingItem(i + 1L, 1, s, i < 2, i) },
        songs = listOf(
            Song(1, "Canon in D", "Johann Pachelbel", "Ceremony, Processional, Classical", 5, "D major"),
            Song(2, "Clair de Lune", "Claude Debussy", "Romantic, Classical", 5, "D flat, pedal harp only"),
            Song(3, "She Moved Through the Fair", "Traditional", "Celtic, Background", 4),
            Song(4, "A Thousand Years", "Christina Perri", "Romantic, Pop, Processional", 4, "Lever change F sharp in bridge"),
        ),
        setListItems = listOf(
            SetListItem(1, 1, 1, "Canon in D", "Processional", true, 0),
            SetListItem(2, 1, 4, "A Thousand Years", "Signing", true, 1),
            SetListItem(3, 1, null, "Theme from their favourite film", "Recessional", true, 2),
        ),
        packages = listOf(
            ServicePackage(1, "Ceremony", "Prelude, ceremony and signing, up to 1 hour", 65_000),
            ServicePackage(2, "Ceremony and drinks", "Up to 3 hours", 110_000),
            ServicePackage(3, "Cocktail hour", "", 48_000, pedalCents = 48_000, leverCents = 38_000),
            ServicePackage(4, "PA system", "Speaker, stand and microphone", 15_000, isPa = true),
        ),
        invoices = listOf(
            Invoice(1, DocumentKind.INVOICE, "INV-0001", DocumentStatus.SENT, IncomeType.EVENTS, 1, 1, today - 30, today + 1, 30_000, today - 16),
            Invoice(2, DocumentKind.INVOICE, "INV-0002", DocumentStatus.SENT, IncomeType.EVENTS, 3, 5, today - 20, today - 6),
            Invoice(3, DocumentKind.INVOICE, "INV-0003", DocumentStatus.SENT, IncomeType.LESSONS, 2, null, today - 8, today + 6),
            Invoice(4, DocumentKind.INVOICE, "INV-0004", DocumentStatus.DRAFT, IncomeType.EVENTS, 3, 3, today, today + 14),
            Invoice(5, DocumentKind.QUOTE, "Q-0001", DocumentStatus.SENT, IncomeType.EVENTS, 3, null, today - 2, today + 28),
        ),
        invoiceLines = listOf(
            InvoiceLine(1, 1, "Ceremony and drinks", 1, 110_000, 0), InvoiceLine(2, 1, "Travel, 62 km", 1, 9_300, 1),
            InvoiceLine(3, 2, "Cocktail hour", 1, 48_000), InvoiceLine(4, 3, "45 minute lesson", 4, 5_500),
            InvoiceLine(5, 4, "Atrium performance", 1, 72_000), InvoiceLine(6, 5, "New Year's Eve, 4 hours", 1, 160_000),
        ),
        payments = listOf(Payment(1, 1, today - 18, 30_000), Payment(2, 3, today - 3, 22_000, "Cash")),
        expenses = listOf(
            Expense(1, today - 5, "Harp Strings Direct", ExpenseCategory.STRINGS, 18_450),
            Expense(2, today - 25, "Musicians' Insurance", ExpenseCategory.INSURANCE, 42_000),
            Expense(3, today - 40, "Phone plan", ExpenseCategory.PHONE, 5_500, businessPercent = 40),
        ),
        trips = listOf(Trip(1, today - 40, "Rehearsal", "Home", "Fremantle", 215, "Subaru Outback")),
        equipment = listOf(
            Equipment(1, EquipmentKind.HARP, "Concert grand harp", "CG-47-0193", "Lever and Pedal Harps", today - 900, 3_850_000, lastValueCents = 2_290_000, lastValueYear = FinancialYear.of(today).endYear - 1),
            Equipment(2, EquipmentKind.HARP, "Celtic harp", "", "Lever and Pedal Harps", today - 60, 389_000, businessPercent = 80),
            Equipment(3, EquipmentKind.SOUND, "Battery amp", "", "Fremantle Music", today - 200, 64_900),
        ),
        harpProfiles = listOf(HarpProfile(1, toBuy = "3C,4F"), HarpProfile(2, HarpType.LEVER, topString = 4, bottomString = 41)),
        careJobs = listOf(
            CareJob(1, 1, "Regulation", CareKind.REGULATION, 12, countFrom = today - 400),
            CareJob(2, 1, "New bass wires", CareKind.STRINGS, 24, countFrom = today - 900, strings = "5G,5F,6E,6D,6C,6B,6A,6G,6F,7E,7D,7C"),
            CareJob(3, 2, "Lever regulation", CareKind.REGULATION, 36, countFrom = today - 60),
        ),
        careEntries = listOf(
            CareEntry(6, 1, null, today - 6, CareKind.STRINGS, strings = "3C,4F", notes = "Gut, medium gauge"),
            CareEntry(5, 1, null, today - 75, CareKind.STRINGS, strings = "2A,2G"),
            CareEntry(4, 1, null, today - 160, CareKind.REPAIR, "Buzz on 5th octave A", doneBy = "Rosa Keller", notes = "New felt on the A pedal"),
            CareEntry(3, 1, 1, today - 350, CareKind.REGULATION, "Regulation", doneBy = "Rosa Keller"),
            CareEntry(2, 1, 2, today - 350, CareKind.STRINGS, "New bass wires", "5G,5F,6E,6D,6C,6B,6A,6G,6F,7E,7D,7C", "Rosa Keller"),
            CareEntry(1, 1, null, today - 700, CareKind.STRINGS, strings = "0G,0F,1E,1D,1C,1B,1A,1G,1F", notes = "Nylon"),
        ),
    )
}

/** Puts [data] into an empty database, parents before children. */
suspend fun HarpyDb.insert(data: HarpyData) {
    // Harpy may or may not have stored its own starting settings by now. Either way the numbers start at 1, and count up as the invoices go in.
    settings().insertIfMissing(data.settings.copy(nextQuoteNumber = 1, nextInvoiceNumber = 1))
    data.clients.forEach { clients().save(it) }
    data.students.forEach { students().save(it) }
    data.bookings.forEach { bookings().save(it) }
    data.lessonNotes.forEach { students().save(it) }
    data.timeOff.forEach { bookings().save(it) }
    bookings().saveOwnTypes(data.ownBookingTypes)
    bookings().saveOwnGenres(data.ownGenres)
    data.untoldChanges.forEach { bookings().remember(it) }
    data.packing.forEach { packing().save(it) }
    data.songs.forEach { music().save(it) }
    music().saveItems(data.setListItems)
    data.gigs.forEach { gigs().save(it) }
    gigs().saveTasks(data.gigTasks)
    data.musicians.forEach { gigs().save(it, data.gearOf(it.id)) }
    gigs().savePlayers(data.gigMusicians)
    data.gigGear.groupBy { it.gigId }.forEach { (gig, gear) -> gigs().saveGear(gig, gear) }
    data.demos.forEach { gigs().save(it) }
    data.gigCounts.forEach { gigs().save(it) }
    data.packages.forEach { invoices().save(it) }
    // An invoice with an id is taken as already saved, so these go in as new ones, which get the same ids in order.
    data.invoices.sortedBy { it.id }.forEach { invoices().save(it.copy(id = 0, number = ""), data.linesOf(it.id)) }
    data.invoiceBookings.groupBy { it.invoiceId }.forEach { (invoice, covered) -> invoices().cover(invoice, covered.map { it.bookingId }) }
    data.payments.forEach { invoices().save(it) }
    data.expenses.forEach { expenses().save(it) }
    data.trips.forEach { expenses().save(it) }
    data.equipment.forEach { expenses().save(it) }
    data.otherIncome.forEach { tax().save(it) }
    tax().saveHours(data.homeHours)
    bank().add(data.bankLines)
    contracts().save(data.branding)
    data.contracts.forEach { contracts().save(it) }
    data.contractWordings.forEach { contracts().save(it) }
    data.harpProfiles.forEach { harps().save(it) }
    data.careJobs.forEach { harps().save(it) }
    data.careEntries.forEach { harps().save(it) }
}
