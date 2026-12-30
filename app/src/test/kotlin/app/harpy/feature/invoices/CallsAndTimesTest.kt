package app.harpy.feature.invoices

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.Branding
import app.harpy.data.Invoice
import app.harpy.data.PaperStyle
import app.harpy.data.Payment
import app.harpy.data.pastCalls
import app.harpy.feature.music.LiveApp
import app.harpy.ShadowPdf
import app.harpy.feature.paper.Paper
import app.harpy.feature.paper.writePdf
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.problems
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** How many calls an invoice is for, and the times on the day. */
@RunWith(RobolectricTestRunner::class)
class CallsAndTimesTest {
    @get:Rule val compose = createComposeRule()
    private val sample = SampleData.create()
    private val none = sample.invoice(4)!!
    private val evening = sample.booking(3)!! // 6:30 pm to 9:00 pm, with 40 minutes to set up
    private val full = none.copy(rehearsals = 3, shows = 5, callMinute = 1_050, soundCheckMinute = 1_080).withSets(listOf(SetTime(1_110, 1_155), SetTime(1_185, 1_260)))
    private fun Invoice.facts() = workFacts().map { it.label to it.value }

    @Test fun callsAreCountedByKind() {
        assertEquals(listOf("", "1 rehearsal", "3 rehearsals", "1 show", "2 other calls", "1 other call"), listOf(none, none.copy(rehearsals = 1), none.copy(rehearsals = 3), none.copy(shows = 1), none.copy(otherCalls = 2), none.copy(otherCalls = 1)).map { it.callsText() })
        assertEquals("8 (3 rehearsals and 5 shows)", full.callsText())
        assertEquals("10 (3 rehearsals, 5 shows and 2 recording sessions)", full.copy(otherCalls = 2, otherCallsName = " recording sessions ").callsText())
    }

    @Test fun onlyWhatWasFilledInIsListed() {
        assertEquals(emptyList<Pair<String, String>>(), none.facts())
        assertEquals(listOf("Calls" to "8 (3 rehearsals and 5 shows)", "Call time" to "5:30 pm", "Sound check" to "6:00 pm", "Set times" to "6:30 pm to 7:15 pm\n7:45 pm to 9:00 pm"), full.facts())
        assertEquals("one set, past midnight", listOf("Set time" to "11:00 pm to 12:15 am"), none.withSets(listOf(SetTime(1_380, 15))).facts())
        assertEquals("a set with no end", listOf("Set time" to "6:30 pm"), none.withSets(listOf(SetTime(1_110, 1_110))).facts())
        assertEquals("the price is the same", sample.paperFor(none).totals, sample.paperFor(full).totals)
    }

    @Test fun aReceiptIsAboutTheMoney() {
        val data = sample.copy(invoices = sample.invoices.map { full.copy(id = it.id, kind = it.kind, number = it.number, status = it.status) })
        assertEquals(4, data.paperFor(data.invoice(1)!!).work.size)
        assertEquals(emptyList<Any>(), data.receiptPaper(Payment(90, 1, sample.invoice(1)!!.issueDate, 10_000))!!.work)
    }

    @Test fun setsAreKeptAsTheyWereTyped() {
        assertEquals("1110-1155,1185-1260", full.setTimes)
        assertEquals(full.setTimes, full.withSets(full.sets).setTimes)
        assertEquals(emptyList<SetTime>(), none.sets)
        assertEquals("something else that was put there", emptyList<SetTime>(), none.copy(setTimes = "after dinner").sets)
    }

    @Test fun theTimesStartFromTheBooking() {
        val form = sample.invoiceFormFor(none)
        assertEquals(1_070 to 1_080, sample.likelyCall(form) to sample.likelySoundCheck(form))
        assertEquals(SetTime(1_110, 1_260), sample.nextSet(form))
        assertEquals("after a break, and as long as the last", SetTime(1_170, 1_215), sample.nextSet(form.edit { withSets(listOf(SetTime(1_110, 1_155))) }))
        assertEquals("past midnight", SetTime(15, 75), sample.nextSet(form.edit { withSets(listOf(SetTime(1_380, 0))) }))
        val early = sample.copy(bookings = sample.bookings.map { if (it.id == 3L) it.copy(startMinute = 20, endMinute = 80, setupMinutes = 0) else it })
        assertEquals("the evening before", 1_400 to 1_430, early.likelyCall(form) to early.likelySoundCheck(form))
        val several = sample.newInvoiceForm(quote = false, bookingId = null, clientId = 3, today = none.issueDate).copy(covers = listOf(3, 5))
        assertEquals("the first of them", SetTime(1_080, 1_260), sample.nextSet(several))
        assertEquals("nothing to go by", Booking(date = 0).run { SetTime(startMinute, endMinute) }, sample.nextSet(several.copy(covers = emptyList())))
    }

    @Test fun theTimesFollowTheBooking() {
        fun Invoice.after(change: Booking.() -> Booking) = following(evening, evening.change()).facts().map { it.second }.drop(1)
        assertEquals(listOf("4:30 pm", "5:00 pm", "5:30 pm to 6:15 pm\n6:45 pm to 8:00 pm"), full.after { copy(startMinute = 1_050, endMinute = 1_200) })
        assertEquals("a later finish", listOf("5:30 pm", "6:00 pm", "6:30 pm to 7:15 pm\n7:45 pm to 9:30 pm"), full.after { copy(endMinute = 1_290) })
        assertEquals("the harpist's own", full, full.withSets(listOf(SetTime(1_140, 1_200))).let { own -> assertEquals(own, own.following(evening, evening.copy(startMinute = 900))); full })
        assertEquals("no sets to go by", none.copy(callMinute = 900), none.copy(callMinute = 900).following(evening, evening.copy(startMinute = 900)))
    }

    @Test fun aCopyKeepsThemAndWordsLeftBehindAreNotSaved() {
        assertEquals(full.facts(), sample.repeatOf(full, full.issueDate + 7).invoice.facts())
        val form = sample.invoiceFormFor(full.copy(otherCalls = 0, otherCallsName = "recording sessions"))
        assertEquals("", form.savedInvoice().otherCallsName)
        val used = sample.copy(invoices = listOf(full.copy(otherCalls = 2, otherCallsName = "recording sessions"), full.copy(id = 9, otherCallsName = "never used")))
        assertEquals(listOf("recording sessions"), used.pastCalls())
    }

    @Test fun everyLayoutListsThem() {
        fun print(paper: Paper, name: String) = ApplicationProvider.getApplicationContext<Context>().writePdf(paper, null, File.createTempFile("paper", ".pdf")).let { assertEquals(1, ShadowPdf.savePages(name)) }
        print(sample.paperFor(full.copy(otherCalls = 2, otherCallsName = "recording sessions")), "calls-page")
        PaperStyle.entries.forEach { style ->
            val data = sample.copy(branding = Branding(style = style), settings = sample.settings.copy(gstRegistered = true))
            print(data.paperFor(full.copy(includesGst = true, otherCalls = 2, otherCallsName = "recording sessions with the string section and choir")), "calls-${style.name.lowercase()}")
        }
    }

    @Test fun fillingThemInOnAnInvoice() {
        val app = LiveApp(compose, Routes.editInvoice(4), dark = true)
        compose.onNodeWithText("Rehearsals").performScrollTo().performTextReplacement("3")
        compose.onNodeWithText("Shows").performTextReplacement("5")
        compose.onNodeWithText("+ Call time").performScrollTo().performClick()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/calls-clock.png")
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("+ Call time").assertDoesNotExist()
        compose.onNodeWithText("+ Sound check").performScrollTo().performClick()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("+ Set time").performScrollTo().performClick()
        compose.onNodeWithText("+ Another set").performScrollTo().performClick()
        compose.onNodeWithText("Set 2 ends").assertExists()
        compose.onNodeWithContentDescription("Remove set 1").performScrollTo().performClick()
        compose.onNodeWithText("Set ends").assertExists()
        compose.onNodeWithText("+ Another set").performScrollTo().performClick()
        compose.onNodeWithText("+ Other calls").performScrollTo().performClick()
        compose.onNodeWithText("Other calls").performScrollTo().performTextReplacement("2")
        compose.onNodeWithText("What were they?").performScrollTo().performTextReplacement("recording sessions")
        compose.onNodeWithText("Rehearsals").performScrollTo()
        compose.screenshot("calls-form-dark")
        compose.onNodeWithText("Preview").performClick()
        compose.onNodeWithText("10 (3 rehearsals, 5 shows and 2 recording sessions)").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("5:50 pm").assertIsDisplayed()
        compose.screenshot("calls-preview-dark")
        compose.onNodeWithText("Save draft").performClick()
        val saved = app.until { it.invoice(4)!!.shows == 5 }.invoice(4)!!
        assertEquals(none.copy(rehearsals = 3, shows = 5, otherCalls = 2, otherCallsName = "recording sessions", callMinute = 1_070, soundCheckMinute = 1_080, setTimes = "1275-1425,0-150"), saved)
    }

    @Test @Config(qualifiers = "w411dp-h1160dp-xhdpi") fun takingThemOff() {
        val app = LiveApp(compose, Routes.editInvoice(4), sample.copy(invoices = sample.invoices.map { if (it.id == 4L) full else it }))
        compose.onNodeWithText("+ Other calls").performScrollTo().performClick()
        compose.onNodeWithText("Other calls").performTextReplacement("2")
        compose.onNodeWithText("What were they?").performScrollTo().performTextReplacement("recording sessions")
        compose.onNodeWithText("Set 2 starts").performScrollTo()
        compose.screenshot("calls-form")
        listOf("Remove call time", "Remove sound check", "Remove set 2", "Remove set").forEach { compose.onNodeWithContentDescription(it).performScrollTo().performClick() }
        listOf("Rehearsals", "Shows", "Other calls").forEach { compose.onNodeWithText(it).performScrollTo().performTextReplacement("") }
        compose.onAllNodesWithText("What were they?").assertCountEquals(0)
        compose.onNodeWithText("Save draft").performClick()
        assertEquals(none, app.until { it.invoice(4)!!.shows == 0 }.invoice(4))
    }

    @Test @Config(qualifiers = "w320dp-h3600dp-xhdpi") fun inTheLargestText() {
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.editInvoice(4), sample.copy(invoices = sample.invoices.map { if (it.id == 4L) full.copy(otherCalls = 2) else it }))
        compose.onNodeWithText("+ Another set").performScrollTo()
        assertEquals(emptyList<String>(), compose.problems())
        compose.screenshot("large-calls-form")
        compose.onNodeWithContentDescription("Preview").performClick()
        compose.onNodeWithText("Set times").performScrollTo()
        assertEquals(emptyList<String>(), compose.problems())
        compose.screenshot("large-calls-preview")
    }
}
