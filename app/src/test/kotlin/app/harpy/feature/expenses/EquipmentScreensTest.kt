package app.harpy.feature.expenses

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Equipment
import app.harpy.data.EquipmentKind
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EquipmentScreensTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val sample = SampleData.create()
    private val withSold = sample.copy(
        settings = sample.settings.copy(gstRegistered = true),
        equipment = sample.equipment + Equipment(4, EquipmentKind.HARP, "Student harp", soldDate = today, soldCents = 110_000, soldGstCents = 10_000),
    )

    @Test fun register() {
        compose.openHarpy(Routes.EQUIPMENT, withSold)
        compose.onNodeWithText("$43,039.00").assertIsDisplayed()
        compose.onNodeWithText("Student harp").assertIsDisplayed()
        compose.screenshot("equipment")
        compose.onNodeWithText("Celtic harp").performClick()
        compose.onNodeWithText("Edit equipment").assertIsDisplayed()
    }

    @Test fun registerDark() {
        compose.openHarpy(Routes.EQUIPMENT, withSold, dark = true)
        compose.screenshot("equipment-dark")
    }

    @Test fun registerEmpty() {
        compose.openHarpy(Routes.EQUIPMENT, HarpyData())
        compose.onNodeWithContentDescription("Add equipment").assertIsDisplayed()
        compose.screenshot("equipment-empty")
    }

    @Test fun aHarpNeedsOnlyAName() {
        val app = LiveApp(compose, Routes.editEquipment(kind = EquipmentKind.HARP), HarpyData())
        compose.onNodeWithText("Save equipment").performClick()
        compose.onNodeWithText("Give it a name").assertIsDisplayed()
        compose.onAllNodesWithText("Tax history").assertCountEquals(0)
        compose.screenshot("equipment-new")
        compose.onNodeWithText("Name").performTextInput("Borrowed harp ")
        compose.onNodeWithText("Save equipment").performClick()
        val saved = app.until { it.equipment.isNotEmpty() }
        assertEquals(Equipment(1, EquipmentKind.HARP, "Borrowed harp"), saved.equipment.single())
        assertEquals(listOf("Borrowed harp"), saved.harps().map { it.name })
    }

    @Test fun keepsWhatTheAccountantAlreadyClaimed() {
        val settings = ApplicationProvider.getApplicationContext<HarpyApp>().db.settings()
        // The app itself may already have put blank settings there as it started.
        runBlocking { settings.insertIfMissing(withSold.settings); settings.update(withSold.settings) }
        val app = LiveApp(compose, Routes.editEquipment(1), withSold)
        compose.onNodeWithText("Value left for your business").performScrollTo().assertIsDisplayed()
        compose.screenshot("equipment-tax")
        compose.onNodeWithText("Effective life").performScrollTo()
        compose.onNodeWithText("I sold it or no longer have it").performScrollTo().performClick()
        compose.onNodeWithText("What you got for it").performScrollTo().performTextInput("22000")
        compose.onNodeWithText("$2,000.00 goes on your activity statement.").performScrollTo().assertIsDisplayed()
        compose.screenshot("equipment-sold")
        compose.onNodeWithText("Save equipment").performClick()
        val harp = app.until { it.equipment(1)!!.soldDate != null }.equipment(1)!!
        assertEquals(sample.equipment(1)!!.copy(soldDate = today, soldCents = 2_200_000, soldGstCents = 200_000), harp)
    }

    @Test fun equipmentTaxDark() {
        compose.openHarpy(Routes.editEquipment(1), withSold, dark = true)
        compose.onNodeWithText("Value left for your business").performScrollTo()
        compose.screenshot("equipment-tax-dark")
    }

    @Test fun gearEnteredAsAnExpenseGoesToTheRegister() {
        val app = LiveApp(compose, Routes.editExpense(category = ExpenseCategory.EQUIPMENT, supplier = "Fremantle Music & Co", date = today - 2), HarpyData())
        compose.onNodeWithText("Fremantle Music & Co").assertIsDisplayed()
        compose.onNodeWithText("Amount paid").performTextInput("649")
        compose.onNodeWithText("Save to equipment").performClick()
        compose.onNodeWithText("Say what you bought").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("What you bought").performTextInput("Battery amp")
        compose.screenshot("expense-gear")
        compose.onNodeWithText("Save to equipment").performClick()
        val saved = app.until { it.equipment.isNotEmpty() }
        assertEquals(emptyList<Any>(), saved.expenses)
        assertEquals(
            Equipment(1, EquipmentKind.OTHER, "Battery amp", supplier = "Fremantle Music & Co", boughtDate = today - 2, amountCents = 64_900), saved.equipment.single(),
        )
    }

    @Test fun onlyHarpsHaveACareLog() {
        compose.openHarpy(Routes.editEquipment(3))
        compose.onAllNodesWithText("Care log").assertCountEquals(0)
    }

    @Test fun theCareLogOpensFromTheHarp() {
        compose.openHarpy(Routes.editEquipment(1))
        compose.screenshot("equipment-harp")
        compose.onNodeWithText("Care log").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Edit equipment").assertCountEquals(0)
    }
}
