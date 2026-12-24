package app.harpy.feature.harps

import app.harpy.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HarpCareTest {
    private val today = day(2026, 12, 24)
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private fun strings(text: String) = parseStrings(text)

    @Test fun stringsAreNamedTheWayHarpistsNameThem() {
        assertEquals(listOf("0G", "0F", "1E", "1D", "1C", "1B", "1A", "1G", "1F", "2E"), (0..9).map { HarpString(it).code })
        assertEquals("7C", HarpString(HarpString.LOWEST).code)
        assertEquals("4th octave C", HarpString.of("4C")!!.label)
        assertEquals("Top octave G", HarpString(0).label)
        (0..HarpString.LOWEST).forEach { assertEquals(HarpString(it), HarpString.of(HarpString(it).code)) }
        listOf("", "C", "8C", "7B", "0E", "3H", "-1G").forEach { assertNull(it, HarpString.of(it)) }
    }

    @Test fun harpsHaveTheRightNumberOfStrings() {
        val pedal = HarpProfile(1)
        assertEquals(47, pedal.strings.size)
        assertEquals("5G to 7C", pedal.bassWires.describe())
        val lever = pedal.withType(HarpType.LEVER)
        assertEquals(38, lever.strings.size)
        assertEquals("1C to 6A", lever.strings.describe())
        assertTrue(lever.bassWires.isEmpty())
        assertEquals(47, lever.withType(HarpType.PEDAL).strings.size)
        val own = lever.copy(topString = 6)
        assertEquals("choosing the same type keeps the harpist's own range", own, own.withType(HarpType.LEVER))
    }

    @Test fun neighboursAreDescribedAsARange() {
        assertEquals("3D, 3C, 4G, 5E to 5C", strings("4G,3C,3D,5C,5E,5D").describe())
        assertEquals("an octave runs from E down to F", "4G to 5D", strings("5D,5E,4F,4G").describe())
        assertEquals("", emptyList<HarpString>().describe())
        assertEquals("3C,4F", strings(" 4f, 3C,3C, nonsense").asCodes())
    }

    private val job = CareJob(1, 1, "Regulation", everyMonths = 12, countFrom = day(2026, 1, 31))
    private fun state(job: CareJob, vararg entries: CareEntry, on: Long = today) = HarpyData(careJobs = listOf(job), careEntries = entries.toList()).status(job, on)

    @Test fun dueDatesComeFromTheLog() {
        assertEquals(day(2027, 1, 31), state(job).due)
        val done = CareEntry(1, 1, 1, day(2026, 6, 10), CareKind.REGULATION)
        assertEquals(day(2027, 6, 10), state(job, done, done.copy(id = 2, date = day(2025, 6, 1))).due)
        assertEquals("other work doesn't count", day(2027, 1, 31), state(job, done.copy(jobId = null)).due)
        assertEquals("a short month", day(2026, 2, 28), state(job.copy(everyMonths = 1)).due)
    }

    @Test fun statesChangeOnTheRightDay() {
        val due = day(2027, 1, 31)
        assertEquals(CareState.FINE, state(job, on = due - 29).state)
        assertEquals(CareState.SOON, state(job, on = due - 28).state)
        assertEquals(CareState.SOON, state(job, on = due).state)
        assertEquals(CareState.OVERDUE, state(job, on = due + 1).state)
        val booked = job.copy(bookedFor = due + 20)
        assertEquals("a booked visit settles it", CareState.BOOKED, state(booked, on = due + 20).state)
        assertFalse(state(booked, on = due + 1).needsAttention)
        assertEquals(CareState.VISIT_PASSED, state(booked, on = due + 21).state)
        assertEquals("Was booked for yesterday", state(booked, on = due + 21).text(due + 21))
    }

    @Test fun stringDatesKeepTheLatest() {
        val log = listOf(CareEntry(1, 1, date = 100, strings = "3C,4F"), CareEntry(2, 1, date = 50, strings = "3C,3B"), CareEntry(3, 1, date = 200, kind = CareKind.REPAIR, strings = "4F"))
        assertEquals(mapOf("3C" to 100L, "4F" to 100L, "3B" to 50L), log.stringDates().mapKeys { it.key.code })
    }

    @Test fun aStringThatKeepsBreakingIsNoticed() {
        fun broken(vararg ago: Long, jobId: Long? = null) = ago.map { CareEntry(it, 1, jobId, today - it, strings = "3C") }
        assertEquals("3C", broken(1, 100, 300).oftenBroken(today).describe())
        assertTrue(broken(1, 100).oftenBroken(today).isEmpty())
        assertTrue("too long ago", broken(1, 100, 400).oftenBroken(today).isEmpty())
        assertTrue("planned replacements", broken(1, 100, 300, jobId = 1).oftenBroken(today).isEmpty())
    }

    @Test fun wordsForTime() {
        assertEquals(listOf("today", "1 day ago", "13 days ago", "2 weeks ago", "2 months ago", "23 months ago", "2 years ago"), listOf(
            today, today - 1, today - 13, today - 14, day(2026, 10, 24), day(2025, 1, 24), day(2024, 12, 24),
        ).map { it.ago(today) })
        assertEquals(listOf("Every month", "Every 6 months", "Every year", "Every 18 months", "Every 3 years"), listOf(1, 6, 12, 18, 36).map(::everyText))
    }

    @Test fun shoppingListIsWrittenOutInFull() {
        assertEquals("Strings for Celtic harp\n3rd octave C\n4th octave F", shoppingList("Celtic harp", strings("3C,4F")))
    }

    @Test fun summaryForHome() {
        assertEquals("Strings, regulation and repairs", HarpyData().harpsSummary(today))
        val one = HarpyData(equipment = listOf(Equipment(1, name = "Celtic harp")))
        assertEquals("Celtic harp", one.harpsSummary(today))
        val two = one.copy(equipment = one.equipment + Equipment(2, name = "Concert grand"), careJobs = listOf(job, CareJob(2, 2, "New bass wires", everyMonths = 1, countFrom = today)))
        assertEquals("New bass wires due Sun 24 Jan 2027, Concert grand", two.harpsSummary(today))
        assertEquals("Regulation due Sun 31 Jan 2027", one.copy(careJobs = listOf(job)).harpsSummary(today))
    }
}
