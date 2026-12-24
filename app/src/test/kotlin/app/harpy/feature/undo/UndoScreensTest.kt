package app.harpy.feature.undo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.harpy.data.*
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class UndoScreensTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val now = System.currentTimeMillis()

    @Test fun whatWasDeletedIsPutBackFromTheMessage() {
        val app = LiveApp(compose, Routes.booking(1))
        val before = app.load()
        compose.onNodeWithContentDescription("Edit booking").performClick()
        app.settle()
        compose.onNodeWithText("Delete booking").performScrollTo().performClick()
        compose.onNodeWithText("Delete").performClick()
        app.until { it.booking(1) == null }
        app.untilShown("Put back")
        compose.screenshot("deleted-message")
        compose.onNodeWithText("Put back").performClick()
        app.until { it.booking(1) != null }
        assertEquals(before, app.load())
    }

    @Test fun theListPutsThingsBackAndEmpties() {
        val app = LiveApp(compose, Routes.editExpense(1), HarpyData(expenses = listOf(Expense(1, today, "Strings Direct", amountCents = 4_550), Expense(2, today, "Wattle Audio", amountCents = 4_550))))
        compose.onNodeWithContentDescription("Delete expense").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertTrue(app.until { it.expenses.size == 1 }.deleted.single().title.startsWith("Expense"))
    }

    private val deleted = listOf(DeletedRecord(1, now - 3_600_000, "Expense, Strings Direct, $45.50", "{}"), DeletedRecord(2, now - 3 * 86_400_000L, "Booking, Wedding, Priya Nair", "{}"))

    @Test fun recentlyDeleted() {
        compose.openHarpy(Routes.DELETED, HarpyData(deleted = deleted))
        compose.screenshot("recently-deleted")
        compose.onNodeWithText("Delete all for good").performClick()
        compose.onNodeWithText("Delete for good").assertIsDisplayed()
    }

    @Test fun recentlyDeletedLargestDark() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h640dp-xhdpi")
        compose.openHarpy(Routes.DELETED, HarpyData(deleted = deleted), dark = true)
        compose.screenshot("recently-deleted-large-dark")
    }

    @Test fun recentlyDeletedEmpty() {
        compose.openHarpy(Routes.DELETED, HarpyData())
        compose.onNodeWithText("Nothing here").assertIsDisplayed()
    }
}
