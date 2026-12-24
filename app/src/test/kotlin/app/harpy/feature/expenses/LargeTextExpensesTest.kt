package app.harpy.feature.expenses

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.platform.Receipts
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Pictures of these screens on a small phone with Android's largest text, to be looked at. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp-xhdpi")
class LargeTextExpensesTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val sample = SampleData.create().let { sample ->
        sample.copy(
            settings = sample.settings.copy(gstRegistered = true),
            expenses = sample.expenses.map { it.copy(receiptFile = "sample.jpg") },
            bookings = sample.bookings + Booking(8, "Aged care concert", BookingType.OTHER, date = today, venue = "Riverside Lodge"),
        )
    }

    @Test fun expenses() = look(Routes.EXPENSES, "large-expenses")
    @Test fun expense() = look(Routes.editExpense(1), "large-expense", photo = true)
    @Test fun newExpense() = look(Routes.editExpense(), "large-expense-new")
    @Test fun trips() = look(Routes.TRIPS, "large-trips")
    @Test fun trip() = look(Routes.editTrip(bookingId = 8), "large-trip")
    @Test fun equipment() = look(Routes.EQUIPMENT, "large-equipment")
    @Test fun editEquipment() = look(Routes.editEquipment(1), "large-equipment-edit")

    private fun look(route: String, name: String, photo: Boolean = false) {
        drawReceipt(Receipts.file(ApplicationProvider.getApplicationContext<HarpyApp>(), "sample.jpg"), 900, 1200)
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(route, sample)
        if (photo) compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Receipt photo")).fetchSemanticsNodes().isNotEmpty() }
        compose.screenshot(name)
        listOf("2", "3", "4").forEach { part ->
            compose.onAllNodes(hasScrollAction())[0].performTouchInput { swipe(Offset(60f, bottom - 80), Offset(60f, top + 40), 600) }
            compose.screenshot("$name-$part")
        }
    }
}
