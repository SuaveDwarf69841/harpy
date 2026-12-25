package app.harpy.feature.clients

import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.DocumentKind
import app.harpy.data.DocumentStatus
import app.harpy.data.HarpyData
import app.harpy.data.IncomeType
import app.harpy.data.Invoice
import app.harpy.data.InvoiceLine
import app.harpy.data.Payment
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class ClientsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun searchFindsNamePhoneAndEmail() {
        val clients = listOf(Client(1, "Priya Nair", "0400 000 001", "priya@example.com"), Client(2, "Studio 54", "(08) 5550 0000"))
        fun find(text: String) = clients.matching(text).map { it.id }
        assertEquals(listOf(1L, 2L), find(" "))
        assertEquals(listOf(1L), find("nair"))
        assertEquals(listOf(1L), find("PRIYA@"))
        assertEquals(listOf(1L), find("0400000"))
        assertEquals(listOf(2L), find("08 5550"))
        assertEquals(listOf(2L), find("studio 54"))
        assertTrue(find("0499").isEmpty())
    }

    @Test fun totalsAndDeleting() {
        val today = 20_000L
        val data = SampleData.create(today).let { it.copy(clients = it.clients + Client(9, "New Person")) }
        assertEquals("the $300 deposit is already paid", 89_300L, data.owedBy(1, today))
        assertEquals(0L, data.owedBy(2, today))
        assertEquals("the draft and the quote don't count", 48_000L, data.owedBy(3, today))
        assertEquals(1L, data.nextBookingFor(1, today, 0)?.id)
        assertNull(data.nextBookingFor(9, today, 0))
        val now = data.copy(bookings = listOf(Booking(30, clientId = 9, date = today, startMinute = 900, endMinute = 960), Booking(31, clientId = 9, date = today + 7, startMinute = 900, endMinute = 960)))
        assertEquals("one that is over isn't next", listOf(30L, 31L), listOf(959, 960).map { now.nextBookingFor(9, today, it)?.id })
        assertFalse(data.canDeleteClient(1))
        assertTrue(data.canDeleteClient(9))
        assertEquals(1L, data.sameName(Client(name = "priya nair "))?.id)
        assertNull(data.sameName(data.client(1)!!))
        assertNull(data.sameName(Client()))
    }

    @Test fun invoicesStillToBePaidComeFirst() {
        fun invoice(id: Long, date: Long, client: Long = 1) = Invoice(id, DocumentKind.INVOICE, "INV-$id", DocumentStatus.SENT, IncomeType.LESSONS, client, null, date, date + 14)
        val sent = (8L downTo 1L).map { invoice(it, 100 + it) }
        val data = HarpyData(
            invoices = sent + invoice(9, 50, client = 2), invoiceLines = (1L..9L).map { InvoiceLine(it, it, "Lesson", 1, 5_000) },
            payments = (3L..8L).map { Payment(it, it, 110, 5_000) } + Payment(9, 2, 110, 1_000),
        )
        assertEquals("the unpaid one, the part paid one, then the newest", listOf(1L, 2L, 8L, 7L, 6L, 5L, 4L, 3L), data.invoicesOf(1, 120).map { it.id })
    }

    /** Shown without its dialog, because a text field inside any dialog never goes idle under Robolectric. */
    @Test fun pickerOffersToAddTheNameYouSearchedFor() {
        val clients = List(9) { Client(it + 1L, "Client ${'A' + it}") }
        var added = ""
        compose.setContent { HarpyTheme { Surface { ClientPickerList(clients, onPick = {}, onNew = { added = it }) } } }
        compose.onNodeWithText("Client A").assertIsDisplayed()
        compose.onNodeWithText("Search").performTextInput("Mei Lin")
        compose.onNodeWithText("Client A").assertDoesNotExist()
        compose.screenshot("client-picker")
        compose.onNodeWithText("Add “Mei Lin” as a new client").performClick()
        assertEquals("Mei Lin", added)
    }

    @Test fun clients() {
        compose.openHarpy(Routes.CLIENTS)
        compose.screenshot("clients")
        compose.onNodeWithText("Search by name, phone or email").performTextInput("zz")
        compose.onNodeWithText("No match").assertIsDisplayed()
    }

    @Test fun clientsEmptyDark() {
        compose.openHarpy(Routes.CLIENTS, HarpyData(), dark = true)
        compose.onNodeWithText("No clients yet").assertIsDisplayed()
        compose.screenshot("clients-empty-dark")
    }

    @Test fun client() {
        compose.openHarpy(Routes.client(3))
        compose.onNodeWithText("Call").assertIsDisplayed()
        compose.screenshot("client")
        compose.onNodeWithText("Still owed to you").performScrollTo()
        compose.screenshot("client-lower")
    }

    @Test fun clientDark() {
        compose.openHarpy(Routes.client(1), dark = true)
        compose.screenshot("client-dark")
    }

    @Test fun editClient() {
        compose.openHarpy(Routes.editClient(1))
        compose.onNodeWithText("This client can't be deleted while they have bookings, invoices, contracts or students.").assertExists()
        compose.screenshot("client-edit")
    }

    @Test fun aClientNeedsAName() {
        compose.openHarpy(Routes.editClient())
        compose.onNodeWithText("Add client").performClick()
        compose.onNodeWithText("Add a name so you can find them again.").assertIsDisplayed()
        compose.screenshot("client-new")
    }

    @Test fun smallPhoneWithLargeText() {
        org.robolectric.RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.client(2))
        compose.screenshot("large-client")
        compose.onNodeWithText("Add quote").performScrollTo()
        compose.screenshot("large-client-lower")
    }

    @Test fun aLongListOfLessonsStartsShort() {
        val lessons = (1L..12L).map { Booking(100 + it, "", BookingType.LESSON, clientId = 2, date = LocalDate.now().toEpochDay() + 7 * it, startMinute = 600, endMinute = 645, studentId = 1) }
        compose.openHarpy(Routes.client(2), SampleData.create().copy(bookings = lessons))
        compose.onAllNodesWithText("Lesson, Isla").assertCountEquals(5)
        compose.onNodeWithText("Show all 12 coming up").performScrollTo().performClick()
        compose.onAllNodesWithText("Lesson, Isla").assertCountEquals(12)
    }
}
