package app.harpy.feature.gigs

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.feature.music.LiveApp
import app.harpy.platform.DemoFiles
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h2400dp-xhdpi")
class GigScreensTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val sample = SampleData.create().withGigs(today)

    private fun text(text: String) = compose.onNodeWithText(text)
    private fun tap(text: String) = text(text).performScrollTo().performClick()
    private fun press(text: String) = text(text).performClick()
    private fun named(name: String) = compose.onNodeWithContentDescription(name)
    private fun dialogShot(name: String) = compose.onNode(isDialog()).captureRoboImage("build/screenshots/$name.png")
    private fun field(label: String): SemanticsNodeInteraction = compose.onNode(hasText(label) and hasSetTextAction())

    @Test fun homeLeadsToTheGigs() {
        compose.openHarpy(data = sample)
        text("Projects").assertIsDisplayed()
        compose.screenshot("gigs-home")
        tap("Originals Gigs")
        text("Folk in the Yard, summer").assertIsDisplayed()
        text("Album launch").assertIsDisplayed()
        text("Earlier gigs").assertIsDisplayed()
        compose.screenshot("gigs-list")
    }

    @Test fun nothingPlannedYet() {
        compose.openHarpy(Routes.GIGS)
        text("No gigs coming up").assertIsDisplayed()
        compose.screenshot("gigs-empty")
        named("Plan a gig").performClick()
        text("Folk in the Yard").assertIsDisplayed()
        text("Other").performClick()
        field("What kind of gig").performTextInput("House concert")
        compose.screenshot("gigs-new-other")
    }

    @Test fun planningAFolkInTheYard() {
        val app = LiveApp(compose, Routes.editGig())
        app.untilShown("Make the plan")
        compose.screenshot("gigs-new")
        press("Make the plan")
        text("Choose a date. You can change it later, and the to-do list moves with it.").assertIsDisplayed()
        assertTrue(app.load().gigs.isEmpty())
        tap("Date")
        compose.onNodeWithText("OK").performClick()
        field("Venue").performTextInput("The Yard")
        press("Make the plan")
        val after = app.until { it.gigs.size == 1 && it.gigTasks.isNotEmpty() }
        val gig = after.gigs.single()
        val booking = after.booking(gig.bookingId)!!
        assertEquals("Folk in the Yard" to "The Yard", booking.title to booking.venue)
        assertTrue("it is never invoiced, because nobody is paying for it", booking.noCharge)
        assertEquals(BookingStatus.CONFIRMED, booking.status)
        assertEquals(usualTasks(GigKind.FOLK_IN_THE_YARD).map { it.title }, after.tasksFor(gig.id).map { it.title })
        app.untilShown("0 of 25 done")
    }

    @Test fun aBookingBecomesAGig() {
        val start = SampleData.create().let { it.copy(bookings = it.bookings + Booking(8, "Yard concert", BookingType.EVENT, date = today + 100, startMinute = 1080, endMinute = 1200, venue = "The Yard")) }
        val app = LiveApp(compose, Routes.booking(8), start)
        app.untilShown("Are you putting this on yourself?")
        tap("Are you putting this on yourself?")
        text("Already in your calendar").assertIsDisplayed()
        press("Make the plan")
        val after = app.until { it.gigs.size == 1 }
        assertEquals("nothing about the booking changed", start.bookings.toSet(), after.bookings.toSet())
        assertEquals(8L, after.gigs.single().bookingId)
        assertEquals("all of the usual time", 84, after.gigTasks.maxOf { it.daysBefore })
    }

    @Test fun itsBookingLeadsBackToThePlan() {
        val gig = sample.gigs.first { it.kind == GigKind.FOLK_IN_THE_YARD }
        compose.openHarpy(Routes.booking(gig.bookingId), sample)
        text("Your gig plan").performScrollTo().assertIsDisplayed()
        compose.screenshot("gigs-booking")
        tap("Your gig plan")
        text("To do").assertIsDisplayed()
    }

    @Test fun theToDoList() {
        val app = LiveApp(compose, Routes.gig(1), sample)
        app.untilShown("To do")
        compose.screenshot("gigs-to-do")
        named("Done: Book the door person").performScrollTo().performClick()
        assertEquals(GigTaskState.DONE, app.until { data -> data.gigTasks.first { it.gigId == 1L && it.title == "Book the door person" }.state == GigTaskState.DONE }.gigTasks.first { it.gigId == 1L && it.title == "Book the door person" }.state)

        tap("Send out the promo")
        dialogShot("gigs-task")
        field("Who").performTextInput("Asha")
        text("Save").performClick()
        app.until { data -> data.gigTasks.any { it.title == "Send out the promo" && it.who == "Asha" } }

        tap("Fit it into the time left")
        val fitted = app.until { it.fittingIn(it.gig(1)!!, today).isEmpty() }
        assertTrue(fitted.tasksDue(fitted.gig(1)!!, today - 1).isEmpty())

        tap("Add something to do")
        field("What to do").performTextInput("Borrow a marquee")
        text("Save").performClick()
        assertEquals(7, app.until { data -> data.gigTasks.any { it.title == "Borrow a marquee" } }.gigTasks.first { it.title == "Borrow a marquee" }.daysBefore)
    }

    @Test fun thePlanForTheDay() {
        val app = LiveApp(compose, Routes.gig(1), sample)
        app.untilShown("On the day")
        text("On the day").performClick()
        text("Doors open").assertIsDisplayed()
        compose.screenshot("gigs-day")
        tap("Set out the carpets")
        field("How long it takes").performTextReplacement("50")
        dialogShot("gigs-day-job")
        text("Save").performClick()
        val after = app.until { data -> data.gigTasks.any { it.gigId == 1L && it.title == "Set out the carpets" && it.minutes == 50 } }
        assertEquals(50, after.dayPlan(after.gig(1)!!).first { it.task.title == "Set out the carpets" }.let { it.end - it.start })

        named("Move Set up the food table").performScrollTo().performClick()
        text("Do it earlier").performClick()
        app.until { data -> data.tasksFor(1).filter { it.daysBefore == 0 }.map { it.title }.let { it.indexOf("Set up the food table") < it.indexOf("Set out the rugs and pillows") } }
    }

    @Test fun onTheDayTheDaysPlanComesFirst() {
        val now = sample.copy(bookings = sample.bookings.map { if (it.id == 40L) it.copy(date = today) else it })
        compose.openHarpy(Routes.gig(1), now)
        text("Doors open").assertIsDisplayed()
    }

    @Test fun detailsLeadEverywhere() {
        compose.openHarpy(Routes.gig(1), sample)
        text("Details").performClick()
        compose.screenshot("gigs-details")
        listOf("Musicians", "Set list", "Demos", "Sound gear", "Tickets and engagement", "Packing list").forEach { text(it).assertIsDisplayed() }
        tap("Tickets and engagement")
        text("31 of 80").assertIsDisplayed()
        named("Tickets sold went from 4 on", substring = true).assertExists()
        compose.screenshot("gigs-counts")
    }

    private fun named(name: String, substring: Boolean) = compose.onNodeWithContentDescription(name, substring = substring)

    @Test fun ticketNumbersAndLinks() {
        val app = LiveApp(compose, Routes.gigCounts(3), sample)
        app.untilShown("Tickets and engagement")
        compose.onAllNodesWithText("Add its link").onFirst().performClick()
        field("Link").performTextInput("my event")
        text("Save").performClick()
        text("That doesn't look like a web address. Copy the link from the website and paste it here.").assertIsDisplayed()
        field("Link").performTextReplacement("events.humanitix.com/launch")
        text("Save").performClick()
        assertEquals("https://events.humanitix.com/launch", app.until { it.gig(3)!!.humanitixLink.isNotEmpty() }.gig(3)!!.humanitixLink)
        compose.onAllNodesWithText("Add today's numbers").onFirst().performScrollTo().performClick()
        field("Tickets sold").performTextInput("12")
        field("Ticket sales").performTextInput("300")
        dialogShot("gigs-count")
        text("Save").performClick()
        assertEquals(GigCount(3, CountSource.HUMANITIX, today, sold = 12, takenCents = 30_000), app.until { it.countsFor(3).isNotEmpty() }.countsFor(3).single())
        app.untilShown("Change today's numbers")
        assertEquals("ticket money isn't income until it is logged", app.load().otherIncome, emptyList<OtherIncome>())
    }

    @Test fun ticketMoneyCanBecomeIncome() {
        compose.openHarpy(Routes.gigCounts(2), sample)
        tap("Add it to your income")
        text("Edit income").assertDoesNotExist()
        compose.onNode(hasText("1500.00") and hasSetTextAction()).assertIsDisplayed()
    }

    @Test fun musicians() {
        val app = LiveApp(compose, Routes.MUSICIANS, sample)
        app.untilShown("Asha Verma")
        compose.screenshot("gigs-musicians")
        named("Add musician").performClick()
        field("Name").performTextInput("Tilda Reyes")
        field("What they play").performTextInput("Double bass")
        tap("Add something they need")
        text("Choose from the list").performClick()
        text("DI box").performClick()
        text("Add").performClick()
        tap("Add something they bring")
        text("Choose from the list").performClick()
        tap("Something else")
        field("What is it").performTextInput("Bass bug")
        dialogShot("gigs-gear")
        text("Add").performClick()
        compose.screenshot("gigs-musician-form")
        text("Save").performClick()
        val saved = app.until { data -> data.musicians.any { it.name == "Tilda Reyes" } }
        val id = saved.musicians.first { it.name == "Tilda Reyes" }.id
        assertEquals(listOf("DI box" to false, "Bass bug" to true), saved.gearOf(id).map { it.item to it.brings })
        app.untilShown("They need from you")
        text("No phone number or email yet.").assertIsDisplayed()
        tap("Add contact details")
        field("Phone").performTextInput("0400 000 014")
        field("Email").performTextInput("tilda@example.com")
        text("Save").performClick()
        val reached = app.until { data -> data.musician(id)?.email == "tilda@example.com" }
        assertEquals("0400 000 014", reached.musician(id)!!.phone)
        app.untilShown("Call")
        compose.onNodeWithText("Add contact details").assertDoesNotExist()
        compose.screenshot("gigs-musician")
    }

    @Test fun bookingTheMusiciansFromTheToDoList() {
        // Eleven weeks ahead, with one yes, one not sure yet and one still to ask.
        val early = sample.copy(
            bookings = sample.bookings.map { if (it.id == 40L) it.copy(date = today + 77) else it },
            gigTasks = sample.gigTasks.map { if (it.gigId == 1L && it.daysBefore < 84) it.copy(state = GigTaskState.TO_DO) else it },
            gigMusicians = listOf(GigMusician(1, 1, booked = true), GigMusician(1, 3)),
        )
        val app = LiveApp(compose, Routes.gig(1), early)
        app.untilShown("Book the musicians")
        tap("Add another musician")
        text("Add").assertIsNotEnabled()
        text("Ben Okoro").performClick()
        text("Wren Doyle").performClick()
        dialogShot("gigs-choose-musicians")
        text("Add").performClick()
        val asked = app.until { it.playersAt(1).size == 4 }
        assertEquals("they start as requested", setOf(1L), asked.playersAt(1).filter { it.booked }.map { it.musicianId }.toSet())
        // By name: Asha, Ben, Noor, Wren.
        compose.onAllNodesWithText("Confirmed")[1].performScrollTo().performClick()
        val after = app.until { data -> data.playersAt(1).count { it.booked } == 2 }
        assertEquals(setOf(1L, 2L), after.playersAt(1).filter { it.booked }.map { it.musicianId }.toSet())
        assertEquals("2 confirmed, 2 requested", after.playersSummary(1))
        compose.screenshot("gigs-book-musicians")
        tap("Noor Haddad")
        text("Contact details").assertIsDisplayed()
        text("noor@example.com").assertIsDisplayed()
    }

    @Test fun whoIsPlaying() {
        val app = LiveApp(compose, Routes.gigMusicians(1), sample)
        app.untilShown("Noor Haddad")
        compose.screenshot("gigs-players")
        tap("Wren Doyle")
        app.until { it.playersAt(1).size == 4 }
        named("Take Ben Okoro off this gig").performScrollTo().performClick()
        val after = app.until { it.playersAt(1).size == 3 }
        assertEquals(setOf(1L, 3L, 4L), after.playersAt(1).map { it.musicianId }.toSet())
        assertNotNull("still a musician", after.musician(2))
    }

    @Test fun soundGear() {
        val app = LiveApp(compose, Routes.gigSound(1), sample)
        app.untilShown("Add to my list")
        compose.screenshot("gigs-sound")
        text("Add to my list").performClick()
        val after = app.until { it.gearMissing(1).isEmpty() }
        assertEquals(6, after.gearFor(1).size)
        named("Ready: Mixing desk").performScrollTo().performClick()
        app.until { data -> data.gearFor(1).first { it.item == "Mixing desk" }.ready }
        named("Share tech specs").performClick()
        assertNotNull(shadowOf(ApplicationProvider.getApplicationContext<HarpyApp>()).nextStartedActivity)
    }

    @Test fun demos() {
        val context = ApplicationProvider.getApplicationContext<HarpyApp>()
        DemoFiles.file(context, "demo-1.mp3").writeText("a recording")
        val app = LiveApp(compose, Routes.demos(1), sample)
        app.untilShown("Still to make")
        compose.screenshot("gigs-demos")
        text("Add a link").performClick()
        field("Song").performTextInput("A Thousand Years")
        text("In your repertoire").assertIsDisplayed()
        field("Link").performTextInput("soundcloud.com/example/thousand")
        text("Save").performClick()
        val after = app.until { it.demos.size == 3 }
        assertEquals(Demo(3, 4, "A Thousand Years", null, "https://soundcloud.com/example/thousand"), after.demos.first { it.id == 3L })

        text("Send demos").performClick()
        dialogShot("gigs-send-demos")
        text("Choose an app").performClick()
        app.until { data -> data.playersAt(1).all { it.demosSentOn != null } }
        val chooser = shadowOf(context).nextStartedActivity
        @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, send.action)
        assertEquals("only those who hadn't had them", listOf("ben@example.com", "noor@example.com"), send.getStringArrayExtra(Intent.EXTRA_EMAIL)!!.toList())
        @Suppress("DEPRECATION") val files = send.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertTrue("$files", files.single().lastPathSegment!!.contains("She Moved Through the Fair"))
        assertTrue("https://soundcloud.com/example/thousand" in send.getStringExtra(Intent.EXTRA_TEXT)!!)
    }

    @Test fun aRecordingIsCopiedIn() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<HarpyApp>()
        val source = File(context.cacheDir, "Yard_Song.mp3").apply { writeText("a recording") }
        val added = DemoFiles.import(context, Uri.fromFile(source))!!
        assertEquals("Yard Song", added.name)
        assertEquals("a recording", DemoFiles.file(context, added.file).readText())
        assertTrue(added.file.endsWith(".mp3"))
        assertNull("nothing there", DemoFiles.import(context, Uri.fromFile(File(context.cacheDir, "gone.mp3"))))
        assertNull("nothing in it", DemoFiles.import(context, Uri.fromFile(File(context.cacheDir, "empty.mp3").apply { writeText("") })))
        assertEquals("no scraps are left", 1, DemoFiles.dir(context).listFiles()!!.size)
    }

    @Test fun deletingAGigTakesItsBooking() {
        val app = LiveApp(compose, Routes.editGig(1), sample)
        app.untilShown("Edit gig")
        compose.screenshot("gigs-edit")
        tap("Delete gig")
        text("Delete").performClick()
        val after = app.until { it.gig(1) == null }
        assertNull(after.booking(40))
        assertTrue(after.gigTasks.none { it.gigId == 1L } && after.gigGear.isEmpty() && after.countsFor(1).isEmpty())
        assertEquals("musicians and demos stay", sample.musicians to sample.demos, after.musicians to after.demos)
        assertFalse("it can be put back", after.deleted.isEmpty())
    }
}
