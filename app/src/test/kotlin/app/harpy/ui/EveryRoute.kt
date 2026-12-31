package app.harpy.ui

import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.feature.contracts.withContracts
import app.harpy.feature.gigs.withGigs
import java.time.LocalDate

private val today = LocalDate.now().toEpochDay()
private val year = FinancialYear.of(today).endYear

/** Sample records, with something on every screen in [everyRoute]. */
internal fun dataForEveryScreen() = SampleData.create().withContracts(today).withGigs(today).let { base ->
    base.copy(
        // One booking that was called off, and lessons that nobody has been invoiced for.
        bookings = base.bookings.map { if (it.id == 3L) it.copy(status = BookingStatus.CANCELLED) else if (it.id == 1L) it.copy(genres = "Classical\nBossa nova") else it } +
            listOf(4L, 5L).map { Booking(20 + it, type = BookingType.LESSON, clientId = 2, date = today - it, startMinute = 960, endMinute = 1005, studentId = 1) } +
            Booking(30, type = BookingType.OTHER, clientId = 3, date = today + 2, otherType = "recording session") +
            Booking(31, type = BookingType.OTHER, clientId = 1, date = today + 4, otherType = "aged care concert", genres = "Folk"),
        ownBookingTypes = listOf(OwnBookingType(1, "corporate event"), OwnBookingType(2, "aged care concert", 1)),
        ownGenres = listOf(OwnGenre(1, "Bossa nova"), OwnGenre(2, "Musicals", 1)),
        expenses = base.expenses + Expense(4, today - 1, "Ute Hire Co", ExpenseCategory.OTHER, 8_500, otherCategory = "Harp transport"),
        equipment = base.equipment + Equipment(4, EquipmentKind.OTHER, "Clip-on", otherKind = "Tuner"),
        timeOff = listOf(TimeOff(1, today + 5, today + 25, "Summer holidays")),
        // Isla's lesson moved, and her father has paid too much.
        untoldChanges = listOf(UntoldChange(2, today + 2, 900)),
        payments = base.payments + Payment(3, 3, today - 2, 5_500),
        invoices = base.invoices + Invoice(6, DocumentKind.INVOICE, "INV-0005", DocumentStatus.DRAFT, IncomeType.LESSONS, 2, null, today, today + 14),
        invoiceLines = base.invoiceLines + InvoiceLine(7, 6, "45 minute lesson", 2, 5_500),
        otherIncome = listOf(OtherIncome(1, today - 12, OtherIncomeKind.TIPS, "Harbour View Hotel", 6_500), OtherIncome(2, today - 15, OtherIncomeKind.OTHER, "", 25_000, otherKind = "Arranging music")),
        homeHours = listOf(HomeHours(1, today - 1, 90), HomeHours(2, today - 35, 120, HomeWork.ADMIN, "Invoices and email"), HomeHours(3, today - 36, 45, HomeWork.OTHER, otherWork = "Arranging music")),
        bankLines = listOf(BankLine(1, today - 2, "Transfer from Harbour View Events INV-0002", 48_000), BankLine(2, today - 3, "WATTLE GROCER 1234 PERTH", -8_215), BankLine(3, today - 10, "WATTLE GROCER 1234 PERTH", -6_140)),
        deleted = listOf(DeletedRecord(1, System.currentTimeMillis(), "Expense, Strings Direct", "{}")),
    )
}

internal val everyRoute = listOf(
    Routes.HOME, Routes.CALENDAR, Routes.MONEY, Routes.MUSIC, Routes.TAX, Routes.WELCOME, Routes.SEARCH, Routes.SETTINGS, Routes.BACKUP, Routes.RESTORE, Routes.CLIENTS, Routes.PACKAGES, Routes.EXPENSES, Routes.TRIPS,
    Routes.PHONE_CALENDAR, Routes.EQUIPMENT, Routes.HARPS, Routes.EMAIL_SETUP, Routes.DELETED, Routes.APP_LOCK, Routes.FOLLOW_UPS, Routes.OTHER_INCOME, Routes.HOME_HOURS, Routes.TIME_OFF, Routes.MAPS, Routes.SYNC, Routes.joinSync("harpy.example.com", "HARPYSYNCTESTCDE23456789"), Routes.INVOICE_EMAIL, Routes.BRANDING, Routes.CONTRACTS,
    Routes.yearChecklist(year), Routes.bankCheck(year), Routes.addBankLines(2), Routes.booking(1), Routes.booking(2), Routes.booking(3), Routes.booking(5), Routes.editBooking(1), Routes.editBooking(30), Routes.editBooking(31), Routes.editBooking(), Routes.client(2), Routes.client(3), Routes.editClient(3), Routes.student(1),
    Routes.editStudent(1), Routes.editLessonNote(1), Routes.invoice(1), Routes.invoice(3), Routes.invoice(5), Routes.invoice(6), Routes.editInvoice(4), Routes.LESSONS_TO_BILL, Routes.editInvoice(clientId = 2, toBill = true), Routes.editInvoice(clientId = 2), Routes.invoicePaper(1), Routes.receipt(1), Routes.contract(1), Routes.editContract(1), Routes.signContract(1),
    Routes.contractPaper(1), Routes.wording(ContractKind.PERFORMANCE), Routes.editSong(1), Routes.editSong(bookingId = 1), Routes.song(1), Routes.setList(1), Routes.packing(1), Routes.editExpense(3), Routes.editExpense(4), Routes.editOtherIncome(1), Routes.editOtherIncome(2), Routes.editTrip(1),
    Routes.GIGS, Routes.GIG_LINKS, Routes.gig(1), Routes.gig(2), Routes.gig(3), Routes.editGig(1), Routes.editGig(3), Routes.editGig(), Routes.editGig(bookingId = 3), Routes.booking(40), Routes.gigMusicians(1), Routes.gigMusicians(3), Routes.gigSound(1), Routes.gigSound(3), Routes.gigCounts(1), Routes.gigCounts(2), Routes.gigCounts(3),
    Routes.demos(), Routes.demos(1), Routes.demos(3), Routes.MUSICIANS, Routes.musician(1), Routes.musician(4), Routes.editMusician(1), Routes.editMusician(gigId = 1),
    Routes.editEquipment(1), Routes.editEquipment(4), Routes.harp(1), Routes.harpSetup(1), Routes.editCare(6, harpId = 1), Routes.editCareJob(1, 1),
)
