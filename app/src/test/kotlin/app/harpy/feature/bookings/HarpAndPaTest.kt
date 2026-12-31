package app.harpy.feature.bookings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.HarpType
import app.harpy.data.HarpyData
import app.harpy.data.ServicePackage
import app.harpy.feature.invoices.byHarp
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate

/** Choosing the harp, a package and the PA for a booking, and what they cost on the price list, through the real database. */
@RunWith(RobolectricTestRunner::class)
class HarpAndPaTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val ceremony = ServicePackage(1, "Ceremony", "Prelude, ceremony and signing, up to 1 hour").byHarp(65_000, 50_000)
    private val drinks = ServicePackage(2, "Ceremony and drinks", "Up to 3 hours").byHarp(110_000, 85_000)
    private val lesson = ServicePackage(3, "45 minute lesson", "", 7_000)
    private val pa = ServicePackage(4, "PA system", "Speaker, stand and microphone", 15_000, isPa = true)
    private lateinit var app: LiveApp

    private fun open(route: String = Routes.editBooking(date = today + 40, clientId = 1), packages: List<ServicePackage> = listOf(ceremony, drinks, lesson, pa), dark: Boolean = false, change: HarpyData.() -> HarpyData = { this }) {
        app = LiveApp(compose, route, SampleData.create().copy(packages = packages).change(), dark)
    }

    private fun chip(text: String) = compose.onNode(isSelectable() and hasText(text))
    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))
    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun save(button: String = "Add booking") = compose.onNodeWithText(button).performClick()
    /** The dialog's own button, because one on the screen under it can say the same. */
    private fun answer(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isDialog())).performClick()
    private fun choose(price: String) { tap("Package"); compose.onNodeWithText(price).performClick() }
    private fun newest() = app.load().bookings.maxBy { it.id }
    private fun Booking.agreed() = listOf(harp, packageId, feeCents, paCents)

    @OptIn(ExperimentalRoborazziApi::class)
    private fun popup(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    @Test fun theFeeFollowsTheHarpAndThePackage() {
        open()
        chip("Lever harp").performScrollTo().assertIsNotSelected().performClick()
        chip("Lever harp").assertIsSelected()
        tap("Package")
        popup("harp-packages")
        compose.onNodeWithText("Ceremony, pedal harp, $650.00").assertDoesNotExist()
        compose.onNodeWithText("Ceremony, lever harp, $500.00").performClick()
        field("Fee").assertTextContains("500.00")
        chip("Pedal harp").performClick()
        field("Fee").assertTextContains("650.00")
        tap("Include PA")
        field("PA").performScrollTo().assertTextContains("150.00")
        compose.onNodeWithText("Makes it $800.00 altogether.").assertExists()
        chip("Pedal harp").performScrollTo()
        compose.screenshot("harp-booking")
        save()
        app.untilShown("Pedal harp and PA")
        assertEquals(listOf(HarpType.PEDAL, 1L, 65_000L, 15_000L), newest().agreed())
        compose.onNodeWithText("$800.00").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ceremony $650.00, PA $150.00").assertIsDisplayed()
        compose.screenshot("harp-event")
    }

    @Test fun aPackageSaysWhichHarp() {
        open()
        choose("Ceremony, lever harp, $500.00")
        chip("Lever harp").performScrollTo().assertIsSelected()
        field("Fee").performScrollTo().performTextReplacement("450")
        chip("Pedal harp").performScrollTo().performClick()
        field("Fee").assertTextContains("450.00")
        // Tapped again, it isn't chosen any more.
        chip("Pedal harp").performClick()
        chip("Pedal harp").assertIsNotSelected()
        save()
        app.untilShown("No harp chosen")
        assertEquals("the harpist's own fee is all that's left", listOf(null, null, 45_000L, null), newest().agreed())
    }

    @Test fun lessonsAreNotAskedAboutThePa() {
        open()
        compose.onNodeWithText("Include PA").assertExists()
        tap("Lesson")
        compose.onNodeWithText("Include PA").assertDoesNotExist()
        compose.onNodeWithText("Harp and PA").assertDoesNotExist()
        choose("45 minute lesson, $70.00")
        chip("Lever harp").performScrollTo().performClick()
        field("Fee").assertTextContains("70.00")
        val before = newest().id
        save()
        app.until { data -> data.bookings.any { it.id > before } }
        assertEquals(listOf(HarpType.LEVER, 3L, 7_000L, null), newest().agreed())
    }

    @Test fun pricesCanBeSetUpOnTheWay() {
        open(packages = emptyList())
        chip("Lever harp").performScrollTo().performClick()
        tap("Include PA")
        compose.onNodeWithText("Leave it empty if it's part of the fee.").assertExists()
        chip("Lever harp").performScrollTo()
        compose.screenshot("harp-booking-no-prices")
        tap("Add a package")
        compose.onNodeWithText("Ceremony").performClick()
        popup("harp-package-new")
        answer("Save")
        compose.onNodeWithText("Enter a price").assertIsDisplayed()
        field("Pedal harp").performTextInput("650")
        field("Lever harp").performTextInput("500")
        answer("Save")
        app.until { it.packages.size == 1 }
        field("Fee").assertTextContains("500.00")
        compose.onNodeWithText("Ceremony, lever harp, $500.00").assertExists()

        field("PA").performScrollTo().performTextReplacement("120")
        tap("Add the PA to your price list")
        field("Price").assertTextContains("120.00")
        popup("harp-pa-new")
        field("Price").performTextReplacement("150")
        answer("Save")
        app.until { it.packages.size == 2 }
        field("PA").assertTextContains("150.00")
        compose.onNodeWithText("Add the PA to your price list").assertDoesNotExist()
        save()
        app.untilShown("Lever harp and PA")
        val saved = app.load()
        assertEquals(listOf(HarpType.LEVER, 1L, 50_000L, 15_000L), saved.bookings.maxBy { it.id }.agreed())
        assertEquals(listOf(ServicePackage(1, "Ceremony").byHarp(65_000, 50_000), ServicePackage(2, "PA system", "", 15_000, isPa = true)), saved.packages.sortedBy { it.id })
    }

    @Test fun anotherHarpChangesAQuoteThatIsOut() {
        open(Routes.editBooking(30)) {
            val booked = copy(bookings = bookings + Booking(30, type = BookingType.WEDDING, clientId = 1, date = today + 40, harp = HarpType.PEDAL, packageId = 1, feeCents = 65_000))
            booked.copy(
                invoices = booked.invoices.map { if (it.id == 5L) it.copy(clientId = 1, bookingId = 30) else it },
                invoiceLines = booked.invoiceLines.map { if (it.invoiceId == 5L) it.copy(description = "Ceremony, pedal harp\n${ceremony.description}", unitCents = 65_000) else it },
            )
        }
        chip("Lever harp").performScrollTo().performClick()
        tap("Include PA")
        save("Save")
        compose.onNodeWithText("Change this too?").assertIsDisplayed()
        popup("harp-change-quote")
        compose.onNodeWithText("Change it").performClick()
        val saved = app.until { it.booking(30)!!.harp == HarpType.LEVER }
        assertEquals(listOf("Ceremony, lever harp\n${ceremony.description}" to 50_000L, "PA system\n${pa.description}" to 15_000L), saved.linesOf(5).map { it.description to it.unitCents })
    }

    @Test fun thePriceListHasAPriceForEachHarp() {
        open(Routes.PACKAGES, listOf(ServicePackage(1, "Ceremony", "Prelude, ceremony and signing, up to 1 hour", 65_000), drinks, lesson))
        compose.screenshot("harp-price-list")
        compose.onNodeWithText("Pedal harp $1,100.00\nLever harp $850.00").assertIsDisplayed()
        tap("Ceremony")
        compose.onNodeWithText("Different price for each harp").assertIsOff().performClick()
        field("Pedal harp").assertTextContains("650.00")
        field("Lever harp").assertTextContains("650.00")
        field("Lever harp").performTextReplacement("500")
        popup("harp-package-edit")
        answer("Save")
        assertEquals(ceremony, app.until { it.packages.first { p -> p.id == 1L }.leverCents == 50_000L }.packages.first { it.id == 1L })

        compose.onNodeWithText("Ceremony").performClick()
        compose.onNodeWithText("Different price for each harp").assertIsOn().performClick()
        field("Price").assertTextContains("650.00")
        answer("Save")
        assertNull(app.until { it.packages.first { p -> p.id == 1L }.pedalCents == null }.packages.first { it.id == 1L }.leverCents)

        tap("Add a price for your PA")
        field("Name").assertTextContains("PA system")
        compose.onNodeWithText("Different price for each harp").assertDoesNotExist()
        field("Price").performTextInput("150")
        answer("Save")
        assertEquals(ServicePackage(4, "PA system", "", 15_000, isPa = true), app.until { it.packages.size == 4 }.packages.single { it.isPa })
        compose.onNodeWithText("Add a price for your PA").assertDoesNotExist()
    }

    @Test fun anEmptyPriceList() {
        open(Routes.PACKAGES, emptyList())
        compose.onNodeWithText("Your price list is empty").assertIsDisplayed()
        compose.onNodeWithText("Add a price for your PA").assertExists()
        compose.screenshot("harp-price-list-empty")
    }

    @Test fun inTheDark() {
        open(dark = true)
        choose("Ceremony and drinks, pedal harp, $1,100.00")
        tap("Include PA")
        chip("Pedal harp").performScrollTo()
        compose.screenshot("harp-booking-dark")
    }

    @Test fun withLargeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        open()
        choose("Ceremony and drinks, pedal harp, $1,100.00")
        tap("Include PA")
        chip("Pedal harp").performScrollTo()
        compose.screenshot("harp-booking-large")
        field("PA").performScrollTo()
        compose.screenshot("harp-booking-large-fee")
        tap("Package")
        popup("harp-packages-large")
    }

    @Test fun thePriceListWithLargeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        open(Routes.PACKAGES)
        compose.screenshot("harp-price-list-large")
        tap("Ceremony")
        popup("harp-package-edit-large")
    }
}
