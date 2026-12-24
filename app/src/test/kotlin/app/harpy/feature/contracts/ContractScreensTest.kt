package app.harpy.feature.contracts

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.espresso.IdlingPolicies
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.feature.music.LiveApp
import app.harpy.feature.paper.Signature
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class ContractScreensTest {
    @get:Rule val compose = createComposeRule()
    @Before fun impatient() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val today = LocalDate.now().toEpochDay()
    private val sample = SampleData.create(today).withContracts(today)

    private fun sign() {
        compose.onNodeWithContentDescription("Signing pad", substring = true).performScrollTo().performTouchInput {
            down(Offset(width * 0.1f, height * 0.6f))
            moveTo(Offset(width * 0.3f, height * 0.2f))
            moveTo(Offset(width * 0.5f, height * 0.7f))
            moveTo(Offset(width * 0.8f, height * 0.3f))
            up()
        }
    }

    @Test fun list() {
        compose.openHarpy(Routes.CONTRACTS, sample)
        compose.onNodeWithText("To sign").assertIsDisplayed()
        compose.screenshot("contracts")
    }

    @Test fun listEmptyDark() {
        compose.openHarpy(Routes.CONTRACTS, HarpyData(), dark = true)
        compose.onNodeWithText("No contracts yet").assertIsDisplayed()
        compose.screenshot("contracts-empty-dark")
    }

    @Test fun signedContract() {
        compose.openHarpy(Routes.contract(1), sample)
        compose.onNodeWithText("Send the signed copy").assertIsDisplayed()
        compose.screenshot("contract-signed")
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Cancel contract").performClick()
        compose.onNodeWithText("Cancel this contract?").assertIsDisplayed()
    }

    @Test fun readyToSignDark() {
        compose.openHarpy(Routes.contract(2), sample, dark = true)
        compose.onNodeWithText("Ready to sign").assertIsDisplayed()
        compose.screenshot("contract-ready-dark")
    }

    @Test fun oneForSeveralEveningsListsThem() {
        val evenings = (0L..9L).map { Booking(50 + it, "Lobby music", BookingType.EVENT, BookingStatus.CONFIRMED, 1, today + 20 + 7 * it, 1080, 1200, venue = "Harbour View", seriesId = 50) }
        val quote = Invoice(90, DocumentKind.QUOTE, "Q-0090", DocumentStatus.ACCEPTED, IncomeType.EVENTS, 1, null, today, today + 30)
        val with = sample.copy(
            bookings = sample.bookings + evenings, invoices = sample.invoices + quote, invoiceLines = sample.invoiceLines + InvoiceLine(900, 90, "Lobby music", 10, 40_000),
            invoiceBookings = evenings.map { InvoiceBooking(90, it.id) },
        ).let { it.copy(contracts = it.contracts + it.newContract(50, null, today).copy(id = 40)) }
        compose.openHarpy(Routes.contract(40), with)
        compose.screenshot("contract-several")
        compose.onNodeWithText("Show all 10").performScrollTo().performClick()
        compose.onAllNodesWithText("Lobby music", substring = true).fetchSemanticsNodes().let { assertTrue("${it.size}", it.size >= 10) }
    }

    @Test fun blanksComeFirst() {
        compose.openHarpy(Routes.contract(3), sample)
        compose.screenshot("contract-blanks")
        compose.onNodeWithText("Fill in what's missing").performClick()
        compose.onNodeWithText("Save").assertIsDisplayed()
        compose.screenshot("contract-edit")
    }

    @Test fun signedOnPaper() {
        compose.openHarpy(Routes.contract(2), sample)
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Mark as signed on paper").performClick()
        compose.onNodeWithText("Who signed it").assertIsDisplayed()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/contract-on-paper.png")
    }

    @Test fun asAPage() {
        compose.openHarpy(Routes.contractPaper(1), sample)
        compose.onNodeWithContentDescription("Page 1 of", substring = true).assertIsDisplayed()
        compose.screenshot("contract-page")
    }

    @Test fun usualWording() {
        compose.openHarpy(Routes.wording(ContractKind.PERFORMANCE), sample)
        compose.screenshot("contract-wording")
        compose.onNodeWithText("Setting up", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("arrival time").performScrollTo().assertIsDisplayed()
        compose.screenshot("contract-wording-open")
    }

    @Test fun usualWordingDark() {
        compose.openHarpy(Routes.wording(ContractKind.LESSONS), sample, dark = true)
        compose.screenshot("contract-wording-dark")
    }

    @Test fun writtenFromABookingThenSignedByBoth() {
        // Without the sample contracts, so the booking has none yet.
        runBlocking { ApplicationProvider.getApplicationContext<HarpyApp>().db.settings().update(sample.settings) }
        val live = LiveApp(compose, Routes.booking(1), SampleData.create(today))
        compose.onNodeWithText("Contract").performScrollTo()
        compose.screenshot("booking-contract")
        compose.onNodeWithText("Write one for Priya Nair to sign").performScrollTo().performClick()
        compose.screenshot("contract-new")
        compose.onNodeWithText("Save").performClick()
        live.until { it.contracts.size == 1 }
        live.untilShown("Ready to sign")

        compose.onNodeWithText("Sign now, on this phone").performClick()
        compose.onNodeWithText("Next: your client signs").performClick()
        compose.onNodeWithText("Sign in the box").assertIsDisplayed()
        sign()
        compose.screenshot("contract-harpist-signs")
        compose.onNodeWithText("Next: your client signs").performClick()

        compose.onNodeWithText("Please read and sign").assertIsDisplayed()
        compose.screenshot("contract-client-reads")
        compose.onNodeWithText("Sign the agreement").performClick()
        compose.onNodeWithText("Tick this if you agree").performScrollTo().assertIsDisplayed()
        assertEquals(ContractStatus.DRAFT, live.load().contracts.single().status)
        compose.onNodeWithText("Your full name").performTextReplacement("Priya M Nair")
        compose.onNodeWithText("I've read this agreement", substring = true).performClick()
        sign()
        compose.screenshot("contract-client-signs")
        compose.onNodeWithText("Sign the agreement").performClick()

        val after = live.until { it.contracts.single().status == ContractStatus.SIGNED }
        val contract = after.contracts.single()
        assertEquals("Priya M Nair", contract.signerName)
        assertEquals(today, contract.signedDate)
        assertTrue(Signature.decode(contract.signature).isReal)
        assertEquals("the harpist's signature is kept for next time", contract.harpistSignature, after.branding.signature)
        live.untilShown("Thank you, Priya")
        compose.screenshot("contract-thanks")
        compose.onNodeWithText("Done").performClick()
        live.untilShown("Send the signed copy")
        compose.onAllNodesWithText("Signed").onFirst().assertIsDisplayed()
    }

    @Test fun leavingHalfASignatureAsksFirst() {
        compose.openHarpy(Routes.signContract(2), sample)
        compose.onNodeWithText("Next: your client signs").performClick()
        sign()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Stop signing?").assertIsDisplayed()
        compose.onNodeWithText("Keep signing").performClick()
        compose.onNodeWithText("Please read and sign").assertIsDisplayed()
    }
}
