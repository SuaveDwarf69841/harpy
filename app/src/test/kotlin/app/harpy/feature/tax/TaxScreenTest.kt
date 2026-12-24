package app.harpy.feature.tax

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowPdf::class])
class TaxScreenTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.now().toEpochDay()

    @Test fun thisYear() {
        compose.openHarpy(Routes.TAX, TaxSample.create(today))
        compose.onNodeWithText("Send to accountant").assertIsDisplayed()
        compose.screenshot("tax")
        compose.onNodeWithText("Change rate").performScrollTo()
        compose.screenshot("tax-middle")
        compose.onNodeWithText("Your accountant decides", substring = true).performScrollTo()
        compose.screenshot("tax-lower")
    }

    @Test fun dark() {
        compose.openHarpy(Routes.TAX, TaxSample.create(today), dark = true)
        compose.screenshot("tax-dark")
        compose.onNodeWithText("Your accountant decides", substring = true).performScrollTo()
        compose.screenshot("tax-lower-dark")
    }

    @Test fun gstRegistered() {
        compose.openHarpy(Routes.TAX, TaxSample.create(today, registered = true))
        compose.onNodeWithText("Your accountant decides", substring = true).performScrollTo()
        compose.screenshot("tax-gst")
        compose.onNodeWithText("GST registration").assertDoesNotExist()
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
        compose.onNodeWithText("Send to accountant").performClick()
        val application = shadowOf(context as android.app.Application)
        var chooser: Intent? = null
        compose.waitUntil(20_000) { application.nextStartedActivity?.also { chooser = it } != null }
        assertEquals(Intent.ACTION_CHOOSER, chooser!!.action)
        compose.waitUntil { compose.onAllNodes(hasText("Send to accountant")).fetchSemanticsNodes().isNotEmpty() }
        val zip = File(context.cacheDir, "shared").walk().single { it.extension == "zip" }
        assertEquals("Willow Harp tax ${FinancialYear.of(today).label}.zip", zip.name)
        ZipFile(zip).use { file -> assertTrue(file.entries().asSequence().any { it.name.startsWith("Receipts/R001 ") }) }
    }
}
