package app.harpy.feature.paper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.IdlingPolicies
import app.harpy.SampleData
import app.harpy.ShadowPdf
import app.harpy.data.*
import app.harpy.feature.contracts.paperFor
import app.harpy.feature.contracts.withContracts
import app.harpy.feature.invoices.paperFor
import app.harpy.feature.music.LiveApp
import app.harpy.ui.HarpyTheme
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.problems
import app.harpy.ui.screenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class PaperLooksTest {
    @get:Rule val compose = createComposeRule()
    @Before fun impatient() = IdlingPolicies.setMasterPolicyTimeout(10, TimeUnit.SECONDS)

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.of(2026, 12, 1).toEpochDay()
    private val sample = SampleData.create(today)
    private fun look(style: PaperStyle, colour: Long = 0xFF17493F, tagline: String = "") =
        sample.copy(branding = Branding(style = style, colour = colour.toInt(), tagline = tagline), settings = sample.settings.copy(gstRegistered = true))

    /** A made-up logo with a clear background: strings inside a ring. */
    private fun logo(width: Int = 600, height: Int = 600) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { picture ->
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 26f; color = Color.rgb(170, 60, 110) }
        val canvas = Canvas(picture)
        canvas.drawOval(20f, 20f, width - 20f, height - 20f, pen)
        pen.strokeWidth = 12f
        pen.color = Color.rgb(200, 150, 60)
        for (i in 1..6) (width * (0.15f + i * 0.1f)).let { x -> canvas.drawLine(x, height * 0.25f, x, height * (0.5f + i * 0.04f), pen) }
    }

    /** A logo file in the app's folder, as if the person had chosen it. */
    private fun savedLogo(): String = runBlocking {
        val source = File.createTempFile("logo", ".png").apply { outputStream().use { logo().compress(Bitmap.CompressFormat.PNG, 100, it) } }
        Logo.import(context, Uri.fromFile(source))!!
    }

    private fun draw(paper: Paper, logo: Bitmap?, name: String): Int {
        context.writePdf(paper, logo, File.createTempFile("paper", ".pdf"))
        return ShadowPdf.savePages(name)
    }

    @Test fun everyLayoutFitsAnOrdinaryInvoiceOnOnePage() = PaperStyle.entries.forEach { style ->
        val data = look(style, tagline = "Harp for weddings and events")
        val paper = data.paperFor(data.invoice(1)!!.copy(includesGst = true, notes = "Please keep a dry, level spot free beside the arbour."))
        assertEquals(1, draw(paper, logo(), "look-${style.name.lowercase()}"))
    }

    @Test fun everyLayoutWorksWithoutALogoAndWithAWideOne() = PaperStyle.entries.forEach { style ->
        val data = look(style, 0xFF8E2F45)
        val paper = data.paperFor(data.invoice(4)!!)
        assertEquals(1, draw(paper, null, "look-plain-${style.name.lowercase()}"))
        assertEquals(1, draw(paper, logo(1200, 260), "look-wide-${style.name.lowercase()}"))
    }

    @Test fun longDocumentsRunOverInEveryLayout() = PaperStyle.entries.forEach { style ->
        val data = look(style).let { it.copy(invoiceLines = (1L..30).map { n -> InvoiceLine(n, 4, "Performance $n\nTwo sets of forty minutes in the atrium, with requests taken", 2, 45_000) }) }
        val paper = data.paperFor(data.invoice(4)!!.copy(notes = "A long note about parking, stairs and shade. ".repeat(60)))
        assertTrue(draw(paper, logo(), "look-long-${style.name.lowercase()}") >= 3)
    }

    @Test fun longNamesAndEmptyDetailsStillPrint() = PaperStyle.entries.forEach { style ->
        val long = look(style).let { it.copy(settings = it.settings.copy(businessName = "The Fremantle and Swan Valley Harp Company of Western Australia")) }
        draw(long.paperFor(long.invoice(4)!!), logo(), "look-name-${style.name.lowercase()}")
        val empty = sample.copy(settings = Settings(), branding = Branding(style = style))
        assertEquals(1, draw(empty.paperFor(empty.invoice(1)!!), null, "look-empty-${style.name.lowercase()}"))
    }

    /** The easy to read version of every layout, with the plainest and the fullest details. */
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun everyLayoutCanBeReadOnAPhone() {
        val full = look(PaperStyle.CLASSIC, tagline = "Harp for weddings and events").let { it.copy(invoices = it.invoices.map { i -> i.copy(includesGst = true) }) }
        val bare = sample.copy(settings = Settings())
        val signed = sample.withContracts(today)
        var paper by mutableStateOf(full.paperFor(full.invoice(1)!!))
        var logo by mutableStateOf<Bitmap?>(null)
        var dark by mutableStateOf(false)
        compose.setContent { HarpyTheme(dark) { Surface { Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) { PaperSheet(paper, logo) } } } }
        PaperStyle.entries.forEach { style ->
            fun show(from: Paper, colour: Long, picture: Bitmap?, inDark: Boolean, name: String) {
                paper = from.copy(brand = from.brand.copy(style = style, colour = colour.toInt()))
                logo = picture
                dark = inDark
                compose.waitForIdle()
                assertEquals(emptyList<String>(), compose.problems())
                compose.screenshot("sheet-$name-${style.name.lowercase()}")
            }
            show(full.paperFor(full.invoice(1)!!), 0xFF17493F, logo(), false, "full")
            show(full.paperFor(full.invoice(4)!!), 0xFF8E2F45, logo(1200, 260), true, "wide")
            show(bare.paperFor(bare.invoice(3)!!), 0xFF17493F, null, false, "bare")
            show(signed.paperFor(signed.contracts[0]), 0xFF17493F, logo(), false, "contract")
        }
    }

    @Test fun logosAreCopiedAndShrunk() = runBlocking {
        val name = savedLogo()
        assertEquals(600, Logo.load(context, name)!!.width)
        val big = File.createTempFile("big", ".png").apply { outputStream().use { logo(2400, 1200).compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val second = Logo.import(context, Uri.fromFile(big))
        assertNotNull(second)
        assertEquals(900 to 450, Logo.load(context, second)!!.let { it.width to it.height })
        Logo.keepOnly(context, second)
        assertNull(Logo.load(context, name))
        assertNotNull(Logo.load(context, second))
        assertNull(Logo.import(context, Uri.fromFile(File.createTempFile("words", ".txt").apply { writeText("not a picture") })))
    }

    @Test fun coloursFromALogoCanCarryWhiteText() {
        val colours = coloursOf(logo())
        assertEquals(2, colours.size)
        colours.forEach { assertTrue(contrastWithWhite(it) >= 4.5) }
        assertTrue("the ring is pink", Color.red(colours[0]) > Color.green(colours[0]) + 60)
        assertTrue(contrastWithWhite(readable(Color.YELLOW)) >= 4.5)
        assertEquals(emptyList<Int>(), coloursOf(Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)))
    }

    @Test fun choosingALook() {
        val live = LiveApp(compose, Routes.SETTINGS, sample.copy(branding = Branding(signature = "1,1 400,300")))
        compose.onNodeWithText("Look of your paperwork").performScrollTo().performClick()
        compose.screenshot("branding")
        compose.onNodeWithText("Colour band").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Burgundy").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Tagline").performScrollTo().performTextInput(" Harp for weddings ")
        compose.screenshot("branding-lower")
        compose.onNodeWithText("Save").performClick()
        val saved = live.until { it.branding.tagline.isNotEmpty() }.branding
        assertEquals(Branding(style = PaperStyle.BAND, colour = 0xFF8E2F45.toInt(), tagline = "Harp for weddings", signature = "1,1 400,300"), saved)
    }

    @Test fun lookWithALogoDark() {
        compose.openHarpy(Routes.BRANDING, look(PaperStyle.STRINGS).let { it.copy(branding = it.branding.copy(logoFile = savedLogo())) }, dark = true)
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("From your logo")).fetchSemanticsNodes().isNotEmpty() }
        compose.screenshot("branding-dark")
    }

    @Test fun previewAnInvoice() {
        compose.openHarpy(Routes.invoice(4), look(PaperStyle.BAND))
        compose.onNodeWithText("Preview").performClick()
        compose.onNodeWithContentDescription("Page 1 of 1, Invoice INV-0004").assertIsDisplayed()
        compose.screenshot("preview")
        compose.onNodeWithContentDescription("Zoom in").performClick()
        compose.screenshot("preview-large")
        compose.onNodeWithContentDescription("Change the look").performClick()
        compose.onNodeWithText("Look of your paperwork").assertIsDisplayed()
    }

    @Test fun previewDark() {
        compose.openHarpy(Routes.invoicePaper(5), look(PaperStyle.CENTRED), dark = true)
        compose.onNodeWithContentDescription("Page 1 of 1, Quote Q-0001").assertIsDisplayed()
        compose.screenshot("preview-dark")
    }
}
