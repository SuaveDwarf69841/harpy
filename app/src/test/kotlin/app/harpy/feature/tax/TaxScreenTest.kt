package app.harpy.feature.tax

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.platform.Receipts
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
class TaxScreenTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.now().toEpochDay()

    /** Pictures of the whole screen, one phone height at a time. */
    private fun look(name: String, data: HarpyData, dark: Boolean = false) {
        compose.openHarpy(Routes.TAX, data, dark = dark)
        compose.screenshot(name)
        listOf("Running costs", "Harps and equipment", "Car travel").forEachIndexed { i, title ->
            compose.onAllNodesWithText(title).onLast().performScrollTo()
            compose.screenshot("$name-${i + 2}")
        }
        compose.onNodeWithText("Your accountant decides", substring = true).performScrollTo()
        compose.screenshot("$name-end")
    }

    @Test fun thisYear() = look("tax", TaxSample.create(today))

    @Test fun dark() = look("tax-dark", TaxSample.create(today, registered = true), dark = true)

    @Test fun gstRegistered() {
        look("tax-gst", TaxSample.create(today, registered = true))
        compose.onNodeWithText("GST registration").assertDoesNotExist()
        compose.onNodeWithText("Activity statements (BAS)").assertExists()
    }

    @Test fun aStatementOpensAndCloses() {
        compose.openHarpy(Routes.TAX, TaxSample.create(today, registered = true))
        val box = compose.onNodeWithText("G1  Total sales", substring = true)
        val shown = compose.onAllNodesWithText("1B  GST on purchases", substring = true)
        val open = shown.fetchSemanticsNodes().size
        assertEquals("the next one to lodge starts open", 1, open)
        box.assertExists()
        compose.onNodeWithText(Quarter.of(today).let { now -> TaxSample.create(today, registered = true).basQuarters(now.year, today).last { it.quarter.dueDay >= today }.quarter.label }).performScrollTo().performClick()
        compose.waitUntil(5_000) { shown.fetchSemanticsNodes().isEmpty() }
    }

    @Test fun largestText() {
        RuntimeEnvironment.setFontScale(2f)
        RuntimeEnvironment.setQualifiers("+w320dp-h640dp-xhdpi")
        look("tax-large", TaxSample.create(today, registered = true))
    }

    @Test fun wagesAndInstalmentsAreSaved() {
        val year = FinancialYear.of(today)
        val db = (context as HarpyApp).db
        compose.openHarpy(Routes.TAX, TaxSample.create(today))
        compose.onNodeWithText("Add wages or instalments").performScrollTo().performClick()
        compose.onNodeWithText("Wages and other income").performTextInput("30000")
        compose.onNodeWithText("Tax instalments paid").performTextInput("1500")
        compose.screenshot("tax-details")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { runBlocking { db.tax().taxYears() } == listOf(TaxYearDetails(year.endYear, 30_000_00, 1_500_00)) }
    }

    @Test fun savedWagesAndInstalmentsAreShown() {
        val year = FinancialYear.of(today).endYear
        compose.openHarpy(Routes.TAX, TaxSample.create(today).copy(taxYearDetails = listOf(TaxYearDetails(year, 30_000_00, 1_500_00))))
        compose.onNodeWithText("Change wages or instalments").assertExists()
        compose.onNodeWithText("Instalments you've paid").assertExists()
        compose.onNodeWithText("-$1,500").assertExists()
        compose.screenshot("tax-instalments")
    }

    @Test fun depreciationRulesAreSavedWithoutTouchingOtherSettings() {
        val db = (context as HarpyApp).db
        // Harpy makes a calendar key by itself when there isn't one, which could land in the middle of this.
        val data = TaxSample.create(today).run { copy(settings = settings.copy(calendarKey = "a1b2c3d4")) }
        runBlocking { db.settings().insertIfMissing(Settings()); db.settings().update(data.settings) }
        compose.openHarpy(Routes.TAX, data)
        compose.onNodeWithText("Small business rules").performScrollTo().performClick()
        compose.onNodeWithText("Effective life, prime cost").performClick()
        fun saved() = runBlocking { db.settings().get() }
        // The save reads the row first, and goes on from there once the main thread is free.
        compose.waitUntil(5_000) { compose.waitForIdle(); saved()?.depreciation == DepreciationRules.PRIME_COST }
        assertEquals(data.settings.copy(depreciation = DepreciationRules.PRIME_COST), saved())
    }

    @Test fun effectiveLifeAsksForWhatIsMissing() {
        val data = TaxSample.create(today)
        compose.openHarpy(Routes.TAX, data.copy(settings = data.settings.copy(depreciation = DepreciationRules.PRIME_COST)))
        compose.onNodeWithText("Effective life, prime cost").performScrollTo()
        compose.screenshot("tax-effective-life")
        assertEquals(3, compose.onAllNodesWithText("Add effective life").fetchSemanticsNodes().size)
    }

    @Test fun aSlowStartToTheYear() {
        compose.openHarpy(Routes.TAX)
        compose.onNodeWithText("Nothing yet").assertIsDisplayed()
        compose.screenshot("tax-slow-start")
    }

    @Test fun empty() {
        compose.openHarpy(Routes.TAX, HarpyData())
        compose.onNodeWithText("Nothing recorded", substring = true).assertIsDisplayed()
        compose.screenshot("tax-empty")
    }

    @Test fun carRateCanBeChangedAndPutBack() {
        val year = FinancialYear.of(today).endYear
        val db = (context as HarpyApp).db
        fun savedRates() = runBlocking { db.tax().kmRates() }
        compose.openHarpy(Routes.TAX, TaxSample.create(today).copy(kmRates = listOf(KmRate(year, 95))))
        compose.onNodeWithText("Your rate: 95c per km").performScrollTo()
        compose.onNodeWithText("Change rate").performClick()
        compose.onNodeWithText("Use 91c again").assertExists()
        compose.onNodeWithText("Rate for ${FinancialYear(year).label}").performTextClearance()
        compose.onNodeWithText("Enter the rate in cents").assertExists()
        compose.onNodeWithText("Save rate").assertIsNotEnabled()
        compose.onNodeWithText("Rate for ${FinancialYear(year).label}").performTextInput("97")
        compose.screenshot("tax-rate")
        compose.onNodeWithText("Save rate").performScrollTo().performClick()
        compose.waitUntil(5_000) { savedRates() == listOf(KmRate(year, 97)) }

        compose.onNodeWithText("Change rate").performScrollTo().performClick()
        compose.onNodeWithText("Use 91c again").performScrollTo().performClick()
        compose.waitUntil(5_000) { savedRates().isEmpty() }
    }

    @Test fun reachedTheGstThreshold() {
        val data = TaxSample.create(today)
        compose.openHarpy(Routes.TAX, data.copy(invoiceLines = data.invoiceLines + InvoiceLine(900, 100, "Festival", 1, 2_000_000)), dark = true)
        compose.onNodeWithText("You need to register for GST").performScrollTo().assertIsDisplayed()
        compose.screenshot("tax-gst-reached-dark")
    }

    @Test fun oneTapSharesTheExport() {
        val data = TaxSample.create(today)
        data.expenses.mapNotNull { it.receiptFile }.filter { it != "missing.jpg" }.forEach { Receipts.file(context, it).writeText("photo $it") }
        compose.openHarpy(Routes.TAX, data)
        compose.onNodeWithText("Send to accountant").performScrollTo().performClick()
        val application = shadowOf(context as android.app.Application)
        var chooser: Intent? = null
        compose.waitUntil(20_000) { application.nextStartedActivity?.also { chooser = it } != null }
        assertEquals(Intent.ACTION_CHOOSER, chooser!!.action)
        assertEquals("Harpy isn't a place to send it", "app.harpy.MainActivity", (chooser!!.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS)!!.single() as android.content.ComponentName).className)
        compose.waitUntil { compose.onAllNodes(hasText("Send to accountant")).fetchSemanticsNodes().isNotEmpty() }
        val zip = File(context.cacheDir, "shared").walk().single { it.extension == "zip" }
        assertEquals("Willow Harp tax ${FinancialYear.of(today).label}.zip", zip.name)
        ZipFile(zip).use { file -> assertTrue(file.entries().asSequence().any { it.name.startsWith("Receipts/R001 ") }) }
    }

    @Test fun aQuarterIsSentFromItsStatement() {
        compose.openHarpy(Routes.TAX, TaxSample.create(today, registered = true))
        val quarter = Quarter.of(today)
        compose.onNodeWithText("Send this quarter").performScrollTo().assertIsDisplayed()
        compose.screenshot("tax-send-quarter")
        compose.onNodeWithText("Send this quarter").performClick()
        val application = shadowOf(context as android.app.Application)
        compose.waitUntil(20_000) { application.nextStartedActivity?.action == Intent.ACTION_CHOOSER }
        assertEquals("Willow Harp BAS ${quarter.label}.zip", File(context.cacheDir, "shared").walk().single { it.extension == "zip" }.name)
    }
}
