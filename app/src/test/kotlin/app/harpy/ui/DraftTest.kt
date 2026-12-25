package app.harpy.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.Client
import app.harpy.feature.bookings.BookingForm
import app.harpy.feature.music.LiveApp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A record that changes on the website while its form is open on the phone. */
@RunWith(RobolectricTestRunner::class)
class DraftTest {
    @get:Rule val compose = createComposeRule()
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
}
