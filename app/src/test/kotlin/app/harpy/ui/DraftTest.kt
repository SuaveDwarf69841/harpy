package app.harpy.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.Client
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.HomeHours
import app.harpy.data.ServicePackage
import app.harpy.data.TaxYearDetails
import app.harpy.data.TimeOff
import app.harpy.domain.FinancialYear
import app.harpy.feature.bookings.BookingForm
import app.harpy.feature.music.LiveApp
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A record that changes on the website while its form is open on the phone. */
@RunWith(RobolectricTestRunner::class)
class DraftTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val opened = BookingForm(Booking(1, date = 5, startMinute = 900, endMinute = 960, notes = "Ramp at the side"))
    private val now = BookingForm(opened.booking.copy(date = 9, notes = "Use the back door", dressCode = "Black", clientId = 2))

    @Test fun whatWasFilledInStaysAndTheRestIsAsItIsNow() {
        assertEquals(BookingForm(now.booking.copy(notes = "Bring the small harp")), catchUp(opened, BookingForm(opened.booking.copy(notes = "Bring the small harp")), now))
        assertEquals("emptied here", BookingForm(now.booking.copy(notes = "")), catchUp(opened, BookingForm(opened.booking.copy(notes = "")), now))
        assertEquals("nothing filled in", now, catchUp(opened, opened, now))
        assertEquals(now.copy(newClient = Client(name = "Mia")), catchUp(opened, opened.copy(newClient = Client(name = "Mia")), now))
        assertEquals("a list is one thing", listOf(2), catchUp(listOf(1, 2), listOf(2), listOf(1, 2, 3)))
        assertEquals("something new", opened, catchUp(BookingForm(Booking(date = 1, startMinute = 0, endMinute = 60)), opened, null))
    }

    @Test fun savingABookingKeepsWhatTheWebsiteChanged() {
        val app = LiveApp(compose, Routes.editBooking(3))
        compose.onNodeWithText("Dress code").performScrollTo().performTextInput("Black")
        app.write { bookings().save(SampleData.create().booking(3)!!.copy(startMinute = 1_140, notes = "Lift is out")) }
        app.settle()
        compose.onNodeWithText("Save").performClick()
        val saved = app.until { data -> data.booking(3)!!.dressCode == "Black" }.booking(3)!!
        assertEquals(1_140, saved.startMinute)
        assertEquals("Lift is out", saved.notes)
    }

    @Test fun savingAnInvoiceKeepsItsNewPrice() {
        val app = LiveApp(compose, Routes.editInvoice(3))
        compose.onNodeWithText("Note to client").performScrollTo().performTextInput("Thank you")
        val before = app.load()
        val due = before.invoice(3)!!.dueDate + 7
        app.write { invoices().save(before.invoice(3)!!.copy(dueDate = due), before.linesOf(3).map { it.copy(unitCents = 9_900) }, emptyList()) }
        app.settle()
        compose.onNodeWithText("Save").performClick()
        val saved = app.until { data -> data.invoice(3)!!.notes == "Thank you" }
        assertEquals(due, saved.invoice(3)!!.dueDate)
        assertEquals(before.linesOf(3).map { 9_900L }, saved.linesOf(3).map { it.unitCents })
    }

    @Test fun savingAnExpenseKeepsItsNewAmount() {
        val app = LiveApp(compose, Routes.editExpense(1))
        compose.onNodeWithText("Notes").performScrollTo().performTextInput("Two sets")
        app.write { expenses().save(SampleData.create().expenses.first { it.id == 1L }.copy(amountCents = 12_345, gstCents = 1_122)) }
        app.settle()
        compose.onNodeWithText("Save expense").performClick()
        val saved = app.until { data -> data.expenses.first { it.id == 1L }.notes.endsWith("Two sets") }.expenses.first { it.id == 1L }
        assertEquals(12_345L, saved.amountCents)
        assertEquals(1_122L, saved.gstCents)
    }

    /** Opens a pop-up, types in [box], changes the same record [elsewhere], then saves. */
    private fun saving(route: String, opensWith: String, box: String, typed: String, start: HarpyData = SampleData.create(), elsewhere: suspend HarpyDb.() -> Unit, done: (HarpyData) -> Boolean): HarpyData {
        val app = LiveApp(compose, route, start)
        compose.onNode(hasText(opensWith) or hasContentDescription(opensWith)).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText(box).performTextReplacement(typed)
        app.write(elsewhere)
        app.settle()
        compose.onNodeWithText("Save").performClick()
        return app.until(done)
    }

    @Test fun addingWagesKeepsTheRestOfTheYear() {
        val year = FinancialYear.of(today).endYear
        val now = TaxYearDetails(year, taxPaidCents = 50_000, homeRateCents = 72, claimHomeHours = false)
        val saved = saving(Routes.TAX, "Add wages or instalments", "Wages and other income", "30000", elsewhere = { tax().save(now) }) { it.taxYearDetails.any { y -> y.otherIncomeCents == 3_000_000L } }
        assertEquals(listOf(now.copy(otherIncomeCents = 3_000_000)), saved.taxYearDetails)
    }

    @Test fun describingAPackageKeepsItsNewPrice() {
        val saved = saving(Routes.PACKAGES, "Ceremony", "What's included", "Up to 2 hours", elsewhere = { invoices().save(ServicePackage(1, "Ceremony", "Up to 1 hour", 70_000)) }) { it.packages.any { p -> p.description == "Up to 2 hours" } }
        assertEquals(ServicePackage(1, "Ceremony", "Up to 2 hours", 70_000), saved.packages.first { it.id == 1L })
    }

    @Test fun namingTimeOffKeepsItsNewDays() {
        val off = TimeOff(1, today + 40, today + 45, "Holidays")
        val saved = saving(Routes.TIME_OFF, "Holidays", "Name (optional)", "Bali", SampleData.create().copy(timeOff = listOf(off)), { bookings().save(off.copy(lastDay = today + 50)) }) { it.timeOff.single().title == "Bali" }
        assertEquals(off.copy(title = "Bali", lastDay = today + 50), saved.timeOff.single())
    }

    @Test fun aNoteOnHoursAtHomeKeepsTheNewHours() {
        val hours = HomeHours(1, today, 60, notes = "Scales")
        val saved = saving(Routes.HOME_HOURS, "Practice", "Notes", "Wedding songs", SampleData.create().copy(homeHours = listOf(hours)), { tax().saveHours(listOf(hours.copy(minutes = 95))) }) { it.homeHours.single().notes == "Wedding songs" }
        assertEquals(hours.copy(minutes = 95, notes = "Wedding songs"), saved.homeHours.single())
    }

    @Test fun changingASongKeepsWhatElseIsNew() {
        val before = SampleData.create().setListItems.first { it.id == 3L }
        val saved = saving(Routes.setList(1), "Theme from their favourite film", "When to play it", "Entrance", elsewhere = { music().saveItems(listOf(before.copy(title = "Theme from Up", position = 7))) }) { it.setListItems.any { i -> i.moment == "Entrance" } }
        assertEquals(before.copy(title = "Theme from Up", position = 7, moment = "Entrance"), saved.setListItems.first { it.id == 3L })
    }

    @Test fun changingAPaymentKeepsItsNewMethod() {
        val before = SampleData.create().payments.first { it.id == 2L }
        val saved = saving(Routes.receipt(2), "Edit payment", "Amount", "210", elsewhere = { invoices().save(before.copy(method = "Card", date = before.date - 1)) }) { it.payments.any { p -> p.amountCents == 21_000L } }
        assertEquals(before.copy(method = "Card", date = before.date - 1, amountCents = 21_000), saved.payments.first { it.id == 2L })
    }

    @Test fun choosingWhatToSuggestKeepsTheOtherChoices() {
        val start = SampleData.create().let { it.copy(settings = it.settings.copy(followThanks = true, followQuiet = true)) }
        val saved = saving(Routes.FOLLOW_UPS, "Choose what Harpy suggests", "Review link", "https://example.com/r", start, { settings().update(start.settings.copy(followQuiet = false, phone = "0491 570 156")) }) { it.settings.reviewLink.isNotEmpty() }
        assertEquals(start.settings.copy(followQuiet = false, phone = "0491 570 156", reviewLink = "https://example.com/r"), saved.settings.copy(calendarKey = start.settings.calendarKey))
    }
}
