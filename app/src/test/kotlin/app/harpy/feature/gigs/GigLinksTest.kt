package app.harpy.feature.gigs

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.TestHarpyApp
import app.harpy.data.CountSource
import app.harpy.data.GigCount
import app.harpy.data.HarpyData
import app.harpy.feature.backup.attachments
import app.harpy.feature.email.FakeProvider
import app.harpy.feature.email.Web
import app.harpy.feature.music.LiveApp
import app.harpy.insert
import app.harpy.ui.Routes
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val YARD = "65a000000000000000000001"

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h2400dp-xhdpi")
class GigLinksTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<TestHarpyApp>()
    private val sites = app.ticketsAndPosts
    private val today = LocalDate.now().toEpochDay()
    private val sample = SampleData.create().withGigs(today).let { it.copy(gigCounts = emptyList(), gigs = it.gigs.map { gig -> if (gig.id == 1L) gig.copy(humanitixEvent = YARD) else gig }) }
    private var time = System.currentTimeMillis()
    private val links by lazy { links() }
    private fun links() = GigLinks(app, FakeProvider.Backwards, { app.db }, Humanitix(sites), Instagram(sites)) { time }.also { runBlocking { it.start() } }
    private fun load(): HarpyData = runBlocking { app.db.load() }
    private fun problem(work: () -> Unit) = assertThrows(OnlineTrouble::class.java) { work() }.problem

    private fun sell(count: Int) = repeat(count) { sites.tickets += FakeWebsites.Ticket("t${sites.tickets.size}", "23.75", checkedIn = it % 2 == 0) }

    // Humanitix

    @Test fun ticketsAreAddedUp() {
        sell(3)
        sites.tickets += FakeWebsites.Ticket("gone", "25", status = "cancelled")
        sites.tickets += FakeWebsites.Ticket("gift", "10.5", donation = true)
        assertEquals("a donation is money but not a seat", Sales(3, 8_175, 2), Humanitix(sites).sales(sites.ticketKey, YARD))
        assertEquals(Sales(0, 0, 0), Humanitix(FakeWebsites()).sales(sites.ticketKey, YARD))
    }

    @Test fun aBigGigTakesSeveralPages() {
        sell(250)
        assertEquals(Sales(250, 593_750, 125), Humanitix(sites).sales(sites.ticketKey, YARD))
        assertEquals(3, sites.asked.size)
    }

    @Test fun eventsHaveTheirOwnDay() {
        val events = Humanitix(sites).events(sites.ticketKey)
        assertEquals(TicketedEvent(YARD, "Folk in the Yard, summer", LocalDate.of(2026, 1, 31).toEpochDay(), "https://events.humanitix.com/folk-in-the-yard", 80), events.first())
        assertNull("no date yet", events[1].day)
    }

    @Test fun whatGoesWrongIsSaid() {
        val humanitix = Humanitix(sites)
        assertEquals(OnlineProblem.WRONG_KEY, problem { humanitix.events("hx_live_old") })
        assertEquals(OnlineProblem.GONE, problem { humanitix.sales(sites.ticketKey, "65a0000000000000000000ff") })
        sites.instead["/tickets"] = Web.Reply(403, """{"statusCode":403,"error":"Forbidden","code":"scope_required","message":"This key needs the Tickets read scope."}""")
        assertThrows(OnlineTrouble::class.java) { humanitix.sales(sites.ticketKey, YARD) }.let { assertEquals(OnlineProblem.NOT_ALLOWED to "This key needs the Tickets read scope.", it.problem to it.detail) }
        sites.instead["/events"] = Web.Reply(429, """{"statusCode":429,"code":"rate_limited"}""", 25)
        assertEquals(OnlineProblem.BUSY, problem { humanitix.events(sites.ticketKey) })
        sites.instead["/events"] = Web.Reply(200, "<html>Sign in to this Wi-Fi</html>")
        assertEquals(OnlineProblem.BUSY, problem { humanitix.events(sites.ticketKey) })
        sites.lost = SSLException("not them")
        assertEquals(OnlineProblem.NOT_SAFE, problem { humanitix.events(sites.ticketKey) })
        sites.lost = IOException("no signal")
        assertEquals(OnlineProblem.OFFLINE, problem { Instagram(sites).account(sites.postKey) })
    }

    // Instagram

    @Test fun postsAndWhoSawThem() {
        val instagram = Instagram(sites)
        assertEquals("willow.harp", instagram.account(sites.postKey))
        val post = instagram.posts(sites.postKey)[1]
        assertEquals(listOf("18000000000000001", "https://www.instagram.com/p/example/", 86, 9), listOf(post.id, post.link, post.likes, post.comments))
        assertEquals(LocalDate.of(2025, 12, 20).toEpochDay(), post.day)
        assertEquals(Seen(1205, 14), instagram.seen(sites.postKey, post.id))
        assertEquals(OnlineProblem.WRONG_KEY, problem { instagram.posts("old") })
        // Nobody has seen a new post yet, and Instagram gives an empty list.
        sites.instead["/insights"] = Web.Reply(200, """{"data":[]}""")
        assertEquals(Seen(null, null), instagram.seen(sites.postKey, post.id))
    }

    @Test fun captionsAreDoneWithoutWhenTheKeyCantReadThem() {
        sites.instead["caption"] = Web.Reply(400, """{"error":{"message":"Tried accessing nonexisting field (caption)","type":"OAuthException","code":100}}""")
        assertEquals(2, Instagram(sites).posts(sites.postKey).size)
    }

    @Test fun aLinkNamesItsPostHoweverItWasCopied() {
        val same = listOf(
            "https://www.instagram.com/p/C1_a-b/", "https://instagram.com/p/C1_a-b/?igsh=abc", "https://www.instagram.com/willow.harp/p/C1_a-b/", "https://www.instagram.com/reel/C1_a-b", "https://www.instagram.com/reels/C1_a-b/",
        )
        same.forEach { assertEquals(it, "C1_a-b", postName(it)) }
        listOf("", "https://www.instagram.com/willow.harp/", "https://example.com/p/abc/").forEach { assertNull(it, postName(it)) }
    }

    // Keeping up to date

    @Test fun aGoodKeyIsKeptAndABadOneIsnt() = runBlocking<Unit> {
        assertFalse(links.state.value.humanitix)
        assertEquals(OnlineProblem.WRONG_KEY, links.connect(CountSource.HUMANITIX, "hx_live_wrong")!!.problem)
        assertFalse(links.state.value.humanitix)
        assertNull("a line break that came with it is dropped", links.connect(CountSource.HUMANITIX, " ${sites.ticketKey}\n"))
        assertNull(links.connect(CountSource.INSTAGRAM, sites.postKey))
        links().state.value.let { assertEquals("still there next time", true to "willow.harp", it.humanitix to it.instagram) }

        val kept = File(app.noBackupFilesDir, "gigs/keys")
        assertFalse("it is locked", sites.ticketKey in kept.readText())
        assertTrue("it is in no backup", attachments(app.filesDir).none { "keys" in it })
        assertEquals("GigKeys", GigKeys(sites.ticketKey).toString())

        links.disconnect(CountSource.HUMANITIX)
        links().state.value.let { assertEquals("the other one stays", false to "willow.harp", it.humanitix to it.instagram) }
        links.disconnect(CountSource.INSTAGRAM)
        assertFalse(kept.exists())
    }

    @Test fun checkingFillsInToday() = runBlocking<Unit> {
        app.db.insert(sample)
        links.check()
        assertEquals("nothing is asked without a key", 0, sites.asked.size)
        sell(4)
        links.connect(CountSource.HUMANITIX, sites.ticketKey)
        links.connect(CountSource.INSTAGRAM, sites.postKey)
        links.check()
        val counts = load().countsFor(1)
        assertEquals(
            listOf(GigCount(1, CountSource.HUMANITIX, today, sold = 4, takenCents = 9_500, checkedIn = 2), GigCount(1, CountSource.INSTAGRAM, today, likes = 86, comments = 9, shares = 14, reach = 1_205)),
            counts.sortedBy { it.source },
        )
        assertTrue(links.state.value.trouble.isEmpty())

        sell(1)
        time += TimeUnit.DAYS.toMillis(1)
        links.check()
        assertEquals(listOf(5, 4), load().countsFrom(1, CountSource.HUMANITIX).map { it.sold })
    }

    @Test fun aGigThatIsOverIsLeftAloneUnlessItIsOpen() = runBlocking<Unit> {
        app.db.insert(sample.copy(bookings = sample.bookings.map { if (it.id == 40L) it.copy(date = today - 30) else it }))
        sell(2)
        links.connect(CountSource.HUMANITIX, sites.ticketKey)
        links.check()
        assertTrue(load().countsFor(1).isEmpty())
        links.check(open = 1)
        assertEquals(2, load().countsFor(1).single().sold)
    }

    @Test fun whatWasTypedStaysWhenAWebsiteIsQuietAboutIt() = runBlocking<Unit> {
        app.db.insert(sample.copy(gigCounts = listOf(GigCount(1, CountSource.INSTAGRAM, today, reach = 900, shares = 3))))
        links.connect(CountSource.INSTAGRAM, sites.postKey)
        sites.instead["/insights"] = Web.Reply(400, """{"error":{"message":"(#10) Not enough viewers","type":"OAuthException","code":10}}""")
        links.check()
        assertEquals(GigCount(1, CountSource.INSTAGRAM, today, likes = 86, comments = 9, reach = 900, shares = 3), load().countsFor(1).single())
    }

    @Test fun instagramsKeyIsRenewedInGoodTime() = runBlocking<Unit> {
        app.db.insert(sample)
        links.connect(CountSource.INSTAGRAM, sites.postKey)
        links.check()
        assertEquals("IGtoken1", sites.postKey)
        time += TimeUnit.DAYS.toMillis(8)
        links.check()
        assertEquals("IGtoken2", sites.postKey)
        assertTrue("the new one is used straight away", links.state.value.trouble.isEmpty())
        val asked = sites.asked.count { "refresh" in it }
        links.check()
        assertEquals(asked, sites.asked.count { "refresh" in it })
    }

    @Test fun aKeyThatWasTakenBackIsSaid() = runBlocking<Unit> {
        app.db.insert(sample)
        links.connect(CountSource.INSTAGRAM, sites.postKey)
        links.connect(CountSource.HUMANITIX, sites.ticketKey)
        sites.postKey = "another"
        links.check()
        assertEquals(mapOf(CountSource.INSTAGRAM to OnlineProblem.WRONG_KEY), links.state.value.trouble.mapValues { it.value.problem })
        assertEquals("Humanitix still works", 0, load().countsFrom(1, CountSource.HUMANITIX).single().sold)
        assertTrue("nothing that was asked is only for looking", sites.asked.all { it.startsWith("GET ") })
    }

    // On the screen

    @Test fun connectingAndChoosingTheEvent() {
        sell(7)
        val live = LiveApp(compose, Routes.gigCounts(1), sample.copy(gigs = sample.gigs.map { it.copy(humanitixEvent = "", humanitixLink = "", tickets = 0) }))
        live.untilShown("Connect Humanitix")
        compose.onNodeWithText("Connect Humanitix").performClick()
        live.untilShown("Facebook")
        compose.screenshot("gigs-links")
        compose.onNodeWithText("Connect Humanitix").performClick()
        compose.onNode(hasText("API key") and hasSetTextAction()).performTextInput("wrong")
        compose.onNodeWithText("Connect Humanitix").performScrollTo().performClick()
        live.untilShown("Humanitix: ${OnlineProblem.WRONG_KEY.text}")
        compose.screenshot("gigs-links-steps")
        compose.onNode(hasText("API key") and hasSetTextAction()).performTextReplacement(sites.ticketKey)
        compose.onNodeWithText("Connect Humanitix").performScrollTo().performClick()
        live.untilShown("Disconnect Humanitix")
        compose.screenshot("gigs-links-on")
        compose.onNodeWithContentDescription("Back").performClick()
        live.untilShown("Choose the event")
        compose.onNodeWithText("Choose the event").performClick()
        live.untilShown("Folk in the Yard, summer")
        compose.onNode(isDialog()).captureRoboImage("build/screenshots/gigs-choose.png")
        compose.onNode(hasText("Folk in the Yard, summer") and hasClickAction()).performClick()
        val after = live.until { it.countsFor(1).isNotEmpty() }
        assertEquals(YARD to 80, after.gig(1)!!.let { it.humanitixEvent to it.tickets })
        assertEquals("https://events.humanitix.com/folk-in-the-yard", after.gig(1)!!.humanitixLink)
        assertEquals(7, after.countsFor(1).single().sold)
        live.untilShown("7 of 80")
        compose.onNodeWithText("Check now").assertIsDisplayed()
        compose.screenshot("gigs-counts-on")
    }
}
