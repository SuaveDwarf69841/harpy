package app.harpy

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import java.time.LocalDate
import kotlin.random.Random

/**
 * What a busy harpist has after five years: 16 students a week and 80 events a year. Something that
 * looks at every invoice for every booking is quick with sample data, and takes a minute with this.
 */
fun yearsOfWork(today: Long = LocalDate.now().toEpochDay()): HarpyData = with(Random(7)) {
    val start = today - 5 * 365
    val bookings = mutableListOf<Booking>()
    val invoices = mutableListOf<Invoice>()
    val lines = mutableListOf<InvoiceLine>()
    val payments = mutableListOf<Payment>()
    val covered = mutableListOf<InvoiceBooking>()
    val notes = mutableListOf<LessonNote>()
    val songs = List(300) { Song(it + 1L, "Piece ${it + 1}", tags = "Calm") }
    val setLists = mutableListOf<SetListItem>()
    val packing = mutableListOf<PackingItem>()
    fun invoice(kind: DocumentKind, status: DocumentStatus, type: IncomeType, client: Long, booking: Long?, issued: Long, due: Long, cents: Long, quantity: Int = 1): Long {
        val id = invoices.size + 1L
        invoices += Invoice(id, kind, kind.number(id.toInt()), status, type, client, booking, issued, due)
        lines += InvoiceLine(id, id, "Playing", quantity, cents)
        return id
    }
    fun paid(invoice: Long, day: Long, cents: Long) { payments += Payment(payments.size + 1L, invoice, day, cents) }

    for (student in 1L..16) for (week in 0..269) {
        val day = start + 7 * week + student % 7
        val id = bookings.size + 1L
        bookings += Booking(id, type = BookingType.LESSON, status = if (day < today && nextInt(3) > 0) BookingStatus.COMPLETED else BookingStatus.CONFIRMED, clientId = student, studentId = student, date = day, startMinute = 900, endMinute = 945, seriesId = student)
        if (day < today) notes += LessonNote(id, student, id, day, "Scales", "C major")
        if (week % 4 == 3 && day < today - 30) {
            val invoice = invoice(DocumentKind.INVOICE, DocumentStatus.SENT, IncomeType.LESSONS, student, null, day, day + 14, 6_000, 4)
            (0L..3).forEach { covered += InvoiceBooking(invoice, id - it) }
            paid(invoice, day + 5, 24_000)
        }
    }
    for (event in 0L..439) {
        val day = start + event * (5 * 365 + 180) / 440
        val id = bookings.size + 1L
        val client = nextLong(17, 181)
        bookings += Booking(id, type = if (event % 2 == 0L) BookingType.WEDDING else BookingType.EVENT, status = if (day < today) BookingStatus.COMPLETED else BookingStatus.CONFIRMED, clientId = client, date = day, travelMinutes = 40, setupMinutes = 45, venue = "Venue ${event % 40}", returnKmTenths = 300)
        repeat(8) { packing += PackingItem(packing.size + 1L, id, "Item $it", position = it) }
        repeat(6) { setLists += SetListItem(setLists.size + 1L, id, nextLong(1, 301), "Piece $it", position = it) }
        if (event % 2 == 0L) invoice(DocumentKind.QUOTE, DocumentStatus.ACCEPTED, IncomeType.EVENTS, client, id, day - 90, day - 60, 90_000)
        if (event % 8 != 0L) paid(invoice(DocumentKind.INVOICE, DocumentStatus.SENT, IncomeType.EVENTS, client, id, day - 60, day, 90_000), day - 50, if (day < today) 90_000 else 20_000)
    }
    HarpyData(
        clients = List(180) { Client(it + 1L, "Client ${it + 1}", email = "client$it@example.com") }, students = List(16) { Student(it + 1L, it + 1L, "Student ${it + 1}") },
        bookings = bookings.sortedBy { it.date }, invoices = invoices.sortedByDescending { it.issueDate }, invoiceLines = lines, payments = payments.sortedBy { it.date }, invoiceBookings = covered, lessonNotes = notes,
        songs = songs, setListItems = setLists, packing = packing,
        expenses = List(800) { Expense(it + 1L, start + it * 5L * 365 / 800, "Shop ${it % 30}", ExpenseCategory.STRINGS, nextLong(500, 60_000)) }.reversed(),
        trips = bookings.filter { it.type != BookingType.LESSON && it.date < today }.map { Trip(it.id, it.date, "Playing", kmTenths = 300, bookingId = it.id) },
        bankLines = List(1_500) { BankLine(it + 1L, today - it / 4, "SHOP ${it % 90} PERTH", -nextLong(500, 60_000)) },
        homeHours = List(600) { HomeHours(it + 1L, today - it, 60) },
        settings = Settings(businessName = "Willow Harp", nextInvoiceNumber = 5_000), taxYearDetails = listOf(TaxYearDetails(FinancialYear.of(today).endYear, 3_000_000)),
    )
}
