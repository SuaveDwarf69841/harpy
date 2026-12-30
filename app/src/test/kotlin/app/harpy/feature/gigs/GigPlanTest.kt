package app.harpy.feature.gigs

import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.feature.reminders.dailyNotices
import app.harpy.feature.reminders.needsAttention
import app.harpy.ui.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2 January 2026 */
private const val FRIDAY = 20_455L

class GigPlanTest {
    private val none = HarpyData()
    private val sample = SampleData.create(FRIDAY).withGigs(FRIDAY)

    private fun plan(vararg jobs: GigTask, ready: Int = 18 * 60) = dayPlan(jobs.toList(), ready).map { Triple(it.task.title, it.start, it.end) }
    private fun job(title: String, minutes: Int, at: Int? = null, alongside: Boolean = false) = GigTask(title = title, minutes = minutes, atMinute = at, alongside = alongside)

    // The to-do list

    @Test fun everythingOnTheHarpistsOwnListIsThere() {
        val titles = usualTasks(GigKind.FOLK_IN_THE_YARD).map { it.title }
        val asked = listOf(
            "venue", "date", "musicians", "set list", "Make the demos", "Send out the demos", "Design the graphics", "Facebook", "Instagram", "Humanitix", "posters", "flyers", "promo", "door person",
            "food shopping", "plates, cups and cutlery", "tea and coffee", "tech specs", "sound guy", "kitchen helpers", "rugs and pillows", "carpets", "food table", "Cook the food", "Time of prayer",
        )
        asked.forEach { wanted -> assertTrue(wanted, titles.any { it.contains(wanted, ignoreCase = true) }) }
        assertEquals(asked.size, titles.size)
    }

    @Test fun otherGigsHaveNoKitchenOrRugs() {
        val titles = usualTasks(GigKind.OTHER).map { it.title }
        assertTrue(titles.containsAll(listOf("Book the venue", "Book the sound guy", "Do the tech specs")))
        assertTrue(titles.none { "food" in it.lowercase() || "rugs" in it.lowercase() || "kitchen" in it.lowercase() })
        assertTrue(usualTasks(GigKind.OTHER).none { it.daysBefore == 0 })
    }

    @Test fun theListIsInTheOrderItIsDone() {
        val tasks = usualTasks(GigKind.FOLK_IN_THE_YARD)
        assertEquals(tasks.sortedByDescending { it.daysBefore }, tasks)
        assertEquals(tasks.indices.toList(), tasks.map { it.position })
        val titles = tasks.map { it.title }
        fun days(title: String) = tasks.first { it.title == title }.daysBefore
        assertTrue(days("Make the demos") > days("Send out the demos"))
        assertEquals("8 weeks before", leadText(days("Send out the promo")))
        val formats = tasks.filter { it.title.startsWith("Format graphics") }
        assertEquals(5, formats.size)
        assertTrue(formats.all { it.daysBefore in days("Send out the promo") + 1..<days("Design the graphics") })
        assertTrue("the graphics can say who is playing", titles.indexOf("Book the musicians") < titles.indexOf("Design the graphics"))
        assertTrue(days("Book the musicians") > days("Do the tech specs"))
    }

    @Test fun lessTimeThanUsualClosesTheListUp() {
        val usual = usualTasks(GigKind.FOLK_IN_THE_YARD)
        assertEquals(usual, fitted(usual, 84))
        assertEquals(usual, fitted(usual, 200))
        for (left in 1..83) {
            val closed = fitted(usual, left)
            assertEquals("starts today with $left days left", left, closed.maxOf { it.daysBefore })
            assertEquals("order with $left days left", closed.sortedByDescending { it.daysBefore }, closed)
            closed.zip(usual).forEach { (new, old) ->
                assertEquals("${old.title} with $left days left", old.daysBefore == 0, new.daysBefore == 0)
                assertTrue(new.daysBefore <= old.daysBefore)
            }
        }
        val month = fitted(usual, 28).associate { it.title to it.daysBefore }
        assertEquals("food isn't bought early", listOf(7, 3, 1), listOf("Buy plates, cups and cutlery", "Buy tea and coffee", "Do the food shopping").map { month[it] })
        assertTrue(fitted(usual, 0).all { it.daysBefore == 0 })
        assertEquals("a gig that is over", 0, fitted(usual, -30).maxOf { it.daysBefore })
        assertEquals(emptyList<GigTask>(), fitted(emptyList(), 10))
    }

    @Test fun whatIsLateCanBeFittedIn() {
        val gig = sample.gig(1)!!
        val moved = sample.copy(bookings = sample.bookings.map { if (it.id == 40L) it.copy(date = FRIDAY + 10) else it })
        val fitting = moved.fittingIn(gig, FRIDAY)
        assertTrue(fitting.isNotEmpty())
        assertTrue("only what is still to do", fitting.keys.all { id -> moved.gigTasks.first { it.id == id }.state == GigTaskState.TO_DO })
        val after = moved.copy(gigTasks = moved.gigTasks.map { task -> fitting[task.id]?.let { task.copy(daysBefore = it) } ?: task })
        assertTrue(after.tasksDue(gig, FRIDAY - 1).isEmpty())
        assertEquals("once is enough", emptyMap<Long, Int>(), after.fittingIn(gig, FRIDAY))
        assertEquals("nothing is late", emptyMap<Long, Int>(), sample.copy(gigTasks = sample.gigTasks.filter { it.daysBefore <= 28 }).fittingIn(gig, FRIDAY))
        assertEquals("the day has come", emptyMap<Long, Int>(), sample.fittingIn(gig, FRIDAY + 29))
    }

    @Test fun theNextOneFollowsTheLast() {
        assertEquals(usualTasks(GigKind.FOLK_IN_THE_YARD), none.startingTasks(GigKind.FOLK_IN_THE_YARD, ""))
        val changed = sample.copy(gigTasks = sample.gigTasks.map { if (it.gigId == 1L && it.title == "Cook the food") it.copy(minutes = 240, who = "Mum") else it } + GigTask(900, 1, "Borrow the marquee", 14, GigTaskState.DONE))
        val next = changed.startingTasks(GigKind.FOLK_IN_THE_YARD, "")
        assertEquals(1L, changed.gigToFollow(GigKind.FOLK_IN_THE_YARD, "")!!.id)
        assertEquals(240, next.first { it.title == "Cook the food" }.minutes)
        assertTrue(next.any { it.title == "Borrow the marquee" })
        assertEquals("not needed last time", GigTaskState.NOT_NEEDED, next.first { it.title == "Format graphics for posters" }.state)
        assertTrue(next.all { it.id == 0L && it.gigId == 0L && it.who == "" && it.state != GigTaskState.DONE })
        assertEquals(next.indices.toList(), next.map { it.position })
        assertNull("another kind has a list of its own", changed.gigToFollow(GigKind.OTHER, "House concert"))
        assertEquals(3L, changed.gigToFollow(GigKind.OTHER, "album launch ")!!.id)
    }

    @Test fun aHurriedGigDoesntHurryTheNextOne() {
        val hurried = fitted(usualTasks(GigKind.OTHER), 20).mapIndexed { i, task -> task.copy(id = i + 1L, gigId = 7) } + GigTask(99, 7, "Hire a stage", 5)
        val data = HarpyData(bookings = listOf(Booking(1, date = FRIDAY)), gigs = listOf(Gig(7, 1, GigKind.OTHER, "House concert")), gigTasks = hurried)
        val next = data.startingTasks(GigKind.OTHER, "House concert")
        assertEquals(usualTasks(GigKind.OTHER).associate { it.title to it.daysBefore } + ("Hire a stage" to 5), next.associate { it.title to it.daysBefore })
    }

    @Test fun theTimelineMovesWithTheGig() {
        val gig = sample.gig(1)!!
        assertEquals(FRIDAY + 29 - 84, sample.timeline(gig).first().day)
        val later = sample.copy(bookings = sample.bookings.map { if (it.id == 40L) it.copy(date = it.date + 7) else it })
        assertEquals(sample.timeline(gig).map { it.day + 7 }, later.timeline(gig).map { it.day })
        assertTrue("the day has a plan of its own", sample.timeline(gig).none { it.daysBefore == 0 })
    }

    @Test fun progressLeavesOutWhatIsntNeeded() {
        val all = usualTasks(GigKind.FOLK_IN_THE_YARD).size
        assertEquals(GigProgress(11, all - 1), sample.gigProgress(1))
        assertEquals("Everything is done", sample.gigProgress(2).text)
        assertEquals("Nothing to do yet", none.gigProgress(1).text)
    }

    @Test fun leadsReadNaturally() = assertEquals(
        listOf("On the day", "The day before", "3 days before", "1 week before", "10 days before", "12 weeks before"), listOf(0, 1, 3, 7, 10, 84).map(::leadText),
    )

    // The day itself

    @Test fun jobsAreWorkedBackFromTheDoors() = assertEquals(
        listOf(Triple("Carpets", 1020, 1050), Triple("Rugs", 1050, 1080)), plan(job("Carpets", 30), job("Rugs", 30)),
    )

    @Test fun prayerKeepsItsTimeAndTheRestGoAroundIt() = assertEquals(
        // Prayer at 5:20 pm leaves room for the table after it, and the rugs go before.
        listOf(Triple("Carpets", 980, 1010), Triple("Rugs", 1010, 1040), Triple("Prayer", 1040, 1055), Triple("Table", 1055, 1080)),
        plan(job("Carpets", 30), job("Rugs", 30), job("Table", 25), job("Prayer", 15, at = 1040)),
    )

    @Test fun aJobThatDoesntFitAfterPrayerGoesBeforeIt() = assertEquals(
        listOf(Triple("Table", 1000, 1040), Triple("Prayer", 1040, 1055)), plan(job("Table", 40), job("Prayer", 15, at = 1040)),
    )

    @Test fun cookingGoesOnAlongsideAndTakesNobodyElsesTime() = assertEquals(
        listOf(Triple("Cook", 870, 1050), Triple("Carpets", 1020, 1050), Triple("Rugs", 1050, 1080)), plan(job("Cook", 180, alongside = true), job("Carpets", 30), job("Rugs", 30)),
    )

    @Test fun moreThanADaysWorkStartsTheDayBefore() = assertEquals(-60, plan(job("Cook", 600), job("Set up", 180), ready = 720).first().second)

    @Test fun theUsualDayFitsTogether() {
        val plan = sample.dayPlan(sample.gig(1)!!)
        assertEquals(5, plan.size)
        assertTrue("ready before the doors open", plan.all { it.end <= 18 * 60 })
        val mine = plan.filter { !it.task.alongside }.sortedBy { it.start }
        mine.zipWithNext { a, b -> assertTrue("${a.task.title} runs into ${b.task.title}", a.end <= b.start) }
        assertTrue(plan.tooLate(18 * 60).isEmpty())
        assertEquals(listOf("Late prayer"), dayPlan(listOf(job("Late prayer", 15, at = 1070)), 1080).tooLate(1080).map { it.task.title })
    }

    @Test fun jobsChangePlaces() {
        val jobs = listOf(job("Carpets", 30), job("Rugs", 30), job("Cook", 180, alongside = true), job("Skip", 5).copy(state = GigTaskState.NOT_NEEDED), job("Table", 30), job("Prayer", 15, at = 1000)).mapIndexed { i, job -> job.copy(id = i + 1L) }
        fun moved(id: Long, step: Int) = jobs.moved(jobs.first { it.id == id }, step)?.map { it.id }
        assertEquals("past the cooking, which takes none of the harpist's time", listOf(1L, 5L, 3L, 4L, 2L, 6L), moved(5, -1))
        assertEquals("the cooking is ready sooner", listOf(1L, 3L, 2L, 4L, 5L, 6L), moved(3, -1))
        assertNull("already first", moved(1, -1))
        assertNull("already last", moved(5, 1))
        assertNull("prayer has a time of its own", moved(6, -1))
    }

    @Test fun withoutDoorsEverythingIsReadyForTheMusic() = assertEquals(19 * 60, sample.readyMinute(sample.gig(3)!!))

    // Sound gear

    @Test fun whatTheMusiciansNeedIsCheckedAgainstTheList() {
        assertEquals(setOf("Vocal microphone", "Instrument microphone", "DI box"), sample.gearNeeded(1).map { it.item }.toSet())
        val missing = sample.gearMissing(1)
        assertEquals(listOf(GearNeed("Instrument microphone", 2, listOf("Ben Okoro")), GearNeed("DI box", 1, listOf("Noor Haddad"))), missing)
        assertEquals("1 of 4 ready, 3 more needed by the musicians", sample.soundSummary(1))
        val added = sample.copy(gigGear = sample.gigGear + sample.gearFor(1).withNeeds(1, missing).mapIndexed { i, gear -> gear.copy(id = 50L + i) })
        assertEquals(emptyList<GearNeed>(), added.gearMissing(1))
        assertEquals("a different case is the same thing", emptyList<GearNeed>(), sample.copy(gigGear = listOf(GigGear(1, 1, "vocal microphone "), GigGear(2, 1, "di box"), GigGear(3, 1, "Instrument Microphone", 2))).gearMissing(1))
    }

    @Test fun moreOfSomethingReadyIsFoundSeparately() {
        val list = listOf(GigGear(1, 1, "DI box", 1, ready = true), GigGear(2, 1, "Stool", 1))
        val more = list.withNeeds(1, listOf(GearNeed("DI box", 1, listOf("Asha")), GearNeed("Stool", 2, listOf("Ben"))))
        assertEquals(listOf(GigGear(gigId = 1, item = "DI box", quantity = 1), GigGear(2, 1, "Stool", 3)), more)
    }

    @Test fun typedGearIsOfferedAgain() = assertEquals(listOf("Fairy lights", "Oud stand"), sample.ownGear())

    @Test fun techSpecsSayWhoNeedsWhat() {
        val specs = sample.techSpecs(sample.gig(1)!!, sample.booking(40)!!)
        listOf("Tech specs for Folk in the Yard, summer", "The Yard", "2 × PA speaker (Kit, the sound guy)", "3 × Fairy lights", "Ben Okoro, Cajon and shakers", "Needs: 2 × Instrument microphone", "Brings: Stool").forEach { assertTrue("$it in\n$specs", it in specs) }
        assertFalse("contact details aren't for the sound guy", "0400" in specs || "@" in specs)
    }

    // Tickets and engagement

    @Test fun countsSayHowTheyAreChanging() {
        val gig = sample.gig(1)!!
        val tickets = sample.countsFrom(1, CountSource.HUMANITIX)
        assertEquals("Up 5 since day 20453", tickets.change(CountSource.HUMANITIX.measures.first()) { "day $it" })
        assertEquals("", sample.countsFrom(1, CountSource.INSTAGRAM).change(CountSource.INSTAGRAM.measures.first()) { "$it" })
        assertEquals("31 of 80 tickets sold for $775.00", sample.ticketText(gig))
        assertEquals("31 of 80 tickets sold for $775.00\n19 going on Facebook\n86 likes on Instagram", sample.countsSummary(gig))
        assertEquals("Link your Humanitix, Facebook and Instagram pages", sample.countsSummary(sample.gig(3)!!))
        assertEquals("60 tickets", sample.copy(gigCounts = emptyList()).ticketText(sample.gig(2)!!))
        assertEquals("Going: 19\nInterested: 73\nReach: 1,640", sample.countsFrom(1, CountSource.FACEBOOK).first().inWords)
    }

    @Test fun typedNumbers() {
        assertEquals(listOf(null, 0, 1204, null), listOf("", "0", "1,204", "lots").map { it.asCount() })
        assertTrue(GigCount(1, CountSource.FACEBOOK, FRIDAY).isEmpty)
        assertTrue("a number from another website doesn't count", GigCount(1, CountSource.FACEBOOK, FRIDAY, sold = 3).isEmpty)
        assertFalse(GigCount(1, CountSource.HUMANITIX, FRIDAY, takenCents = 100).isEmpty)
        CountSource.entries.forEach { source -> source.measures.forEach { with(it) { assertEquals(7, get(GigCount(1, source, FRIDAY).set(7))) } } }
    }

    @Test fun linksAreTidied() {
        assertEquals("https://events.humanitix.com/yard", webLink(" events.humanitix.com/yard "))
        assertEquals("http://example.com", webLink("http://example.com"))
        assertEquals("", webLink("  "))
        listOf("not a link", "javascript:alert(1)", "https://", "file:///etc/hosts", "https://user@example.com/").forEach { assertNull(it, webLink(it)) }
    }

    // Reminders

    @Test fun homeSaysWhatIsDue() {
        val lines = sample.gigAttention(FRIDAY)
        assertEquals("one line for each gig, however much there is to do", listOf(Routes.gig(1) to true, Routes.gig(3) to false), lines.map { it.route to it.urgent })
        assertTrue(lines.first().title, lines.first().title.endsWith("things to do for Folk in the Yard, summer"))
        assertTrue(sample.needsAttention(FRIDAY, 600).containsAll(lines))
        val one = sample.copy(gigTasks = listOf(GigTask(1, 1, "Book the door person", 29)))
        assertEquals("Book the door person for Folk in the Yard, summer" to "Due today", one.gigAttention(FRIDAY).single().let { it.title to it.detail })
        assertFalse(one.gigAttention(FRIDAY).single().urgent)
        assertTrue("not yet", one.gigAttention(FRIDAY - 4).isEmpty())
        assertTrue("called off", one.copy(bookings = one.bookings.map { it.copy(status = BookingStatus.CANCELLED) }).gigAttention(FRIDAY).isEmpty())
    }

    @Test fun remindersComeTheDayBeforeAndOnMondays() {
        val one = sample.copy(gigTasks = listOf(GigTask(1, 1, "Book the door person", 28)))
        assertEquals(listOf("To do for Folk in the Yard, summer" to listOf("Book the door person, by tomorrow")), one.gigNotices(FRIDAY).map { it.title to it.lines })
        assertTrue(one.dailyNotices(FRIDAY, 600).any { it.route == Routes.gig(1) })
        assertTrue("due today", one.gigNotices(FRIDAY + 1).isEmpty())
        assertTrue("Sunday", one.gigNotices(FRIDAY + 2).isEmpty())
        assertEquals("Monday", listOf("Book the door person, late"), one.gigNotices(FRIDAY + 3).single().lines)
        assertTrue("done", one.copy(gigTasks = one.gigTasks.map { it.copy(state = GigTaskState.DONE) }).gigNotices(FRIDAY).isEmpty())
        val many = sample.copy(gigTasks = sample.gigTasks.map { it.copy(state = GigTaskState.TO_DO) }).gigNotices(FRIDAY + 3).first { it.route == Routes.gig(1) }
        assertEquals(4, many.lines.size)
        assertTrue(many.lines.last(), many.lines.last().startsWith("And "))
    }

    @Test fun theDayBeforeSaysWhenWorkStarts() {
        val notice = sample.dailyNotices(FRIDAY + 28, 600).first { it.route == Routes.booking(40) }
        assertTrue("${notice.lines}", notice.lines.any { it.startsWith("First job at ") && "Cook the food" in it })
        assertNull(sample.firstJobText(sample.booking(1)!!))
        val day = sample.gigAttention(FRIDAY + 29).first()
        assertEquals("5 jobs left today for Folk in the Yard, summer", day.title)
    }

    @Test fun whatIsNextIsTheFirstDue() {
        assertEquals("Next: Write the set list, was due Sat 13 Dec 2025", sample.nextTaskText(sample.gig(1)!!, sample.booking(40)!!, FRIDAY))
        assertEquals(listOf("due today", "due tomorrow", "due Thu 8 Jan", "was due Thu 1 Jan"), listOf(0, 1, 6, -1).map { dueText(FRIDAY + it, FRIDAY) })
        assertEquals("", sample.nextTaskText(sample.gig(2)!!, sample.booking(41)!!, FRIDAY))
        assertEquals(listOf(40L, 42L), sample.gigsAhead(FRIDAY).map { it.second.id })
    }

    @Test fun demosKnowWhichSongsStillNeedOne() {
        val gig = sample.gig(1)!!
        assertEquals(listOf("She Moved Through the Fair") to listOf("A Thousand Years"), sample.demosAt(gig).let { demos -> demos.ready.map { it.title } to demos.toMake })
        assertEquals("1 of 2 songs have a demo, sent to 1 of 3", sample.demosSummary(gig))
        val message = sample.demoMessage(sample.demos, gig)
        assertTrue(message, "Yard Song: https://soundcloud.com/example/yard-song" in message && message.endsWith("Willow Harp"))
    }
}
