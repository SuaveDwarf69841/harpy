package app.harpy.feature.bookings

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.HarpType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RunsTest {
    private val monday = 20_000L - Math.floorMod(20_000L + 3, 7L)
    private fun lesson(n: Int) = Booking(n.toLong(), "", BookingType.LESSON, clientId = 1, date = monday + 7L * (n - 1), startMinute = 960, endMinute = 1005, seriesId = 1, studentId = 1)
    private val run = (1..5).map(::lesson)

    @Test fun laterOnesLeaveOutThePastAndTheFinished() {
        val all = run.map { if (it.id == 4L) it.copy(status = BookingStatus.COMPLETED) else it } + lesson(4).copy(id = 9, seriesId = null) + lesson(4).copy(id = 10, seriesId = 7)
        assertEquals(listOf(3L, 5L), all.laterInRun(run[1]).map { it.id })
        assertEquals(emptyList<Booking>(), all.laterInRun(all[5]))
    }

    @Test fun aNewDayAndTimeCarryOver() {
        val after = run[1].copy(date = run[1].date + 2, startMinute = 1020, endMinute = 1080, venue = "School hall")
        val changed = run[2].withSameChange(run[1], after)
        assertEquals(run[2].copy(date = run[2].date + 2, startMinute = 1020, endMinute = 1080, venue = "School hall"), changed)
    }

    @Test fun whatWasChangedOnItsOwnIsKept() {
        val after = run[1].copy(date = run[1].date + 1, startMinute = 1020, endMinute = 1065, notes = "Bring the red book")
        val movedDay = run[2].copy(date = run[2].date + 3)
        assertEquals("a lesson already moved to another day stays there", movedDay.date, movedDay.withSameChange(run[1], after).date)
        assertEquals(1020, movedDay.withSameChange(run[1], after).startMinute)
        val longer = run[2].copy(endMinute = 1020)
        assertEquals("start and finish belong together", 960 to 1020, longer.withSameChange(run[1], after).let { it.startMinute to it.endMinute })
        assertEquals("Recital week", run[2].copy(notes = "Recital week").withSameChange(run[1], after).notes)
        assertEquals(BookingStatus.CANCELLED, run[2].copy(status = BookingStatus.CANCELLED).withSameChange(run[1], after).status)
    }

    @Test fun theHarpAndWhatItCostsCarryOver() {
        val pedal = run.map { it.copy(harp = HarpType.PEDAL, packageId = 1, feeCents = 65_000) }
        val after = pedal[1].copy(harp = HarpType.LEVER, feeCents = 50_000, paCents = 15_000)
        assertEquals(pedal[2].copy(harp = HarpType.LEVER, feeCents = 50_000, paCents = 15_000), pedal[2].withSameChange(pedal[1], after))
        val agreed = pedal[2].copy(feeCents = 60_000)
        assertEquals("a price of its own stays", agreed.copy(harp = HarpType.LEVER, paCents = 15_000), agreed.withSameChange(pedal[1], after))
        val other = pedal[2].copy(packageId = 2)
        assertEquals("another package keeps its price", 2L to 65_000L, other.withSameChange(pedal[1], after).let { it.packageId to it.feeCents })
        assertEquals("one that never had a PA stays without", pedal[2], pedal[2].withSameChange(pedal[1].copy(paCents = 9_000), pedal[1].copy(paCents = 15_000)))
        assertEquals("the same again", listOf(HarpType.LEVER, 1L, 50_000L, 15_000L), listOf(after).again(after, monday).booking.let { listOf(it.harp, it.packageId, it.feeCents, it.paCents) })
    }

    @Test fun finishingOneDoesNotFinishTheRest() {
        assertEquals(RunChange(0, 0), run.runChange(run[1], run[1].copy(status = BookingStatus.COMPLETED)))
        assertEquals(RunChange(3, 0), run.runChange(run[1], run[1].copy(status = BookingStatus.CANCELLED)))
        assertEquals("nothing to ask about when nothing changed", RunChange(0, 0), run.runChange(run[1], run[1]))
    }

    @Test fun newOverlapsAreCounted() {
        val wedding = Booking(20, "", BookingType.WEDDING, date = run[3].date, startMinute = 1080, endMinute = 1200)
        val already = Booking(21, "", BookingType.EVENT, date = run[2].date, startMinute = 900, endMinute = 1200)
        val change = (run + wedding + already).runChange(run[1], run[1].copy(startMinute = 1090, endMinute = 1135))
        assertEquals(RunChange(3, 1), change)
    }

    @Test fun moreOfARunStartsWhereItLeavesOff() {
        val form = run.again(run[1], monday)
        assertEquals(run.last().date + 7, form.booking.date)
        assertEquals(1 to 5, form.everyWeeks to form.times)
        assertEquals(0L to 1L, form.booking.id to form.booking.seriesId)

        val fortnightly = run.filter { it.id % 2 == 1L }
        assertEquals(2, fortnightly.again(fortnightly[0], monday).everyWeeks)
        val lastMoved = run.dropLast(1) + run.last().copy(date = run.last().date + 2)
        assertEquals("still a Monday", 0L, (lastMoved.again(run[0], monday).booking.date - monday) % 7)
    }

    @Test fun oneBookingAgainIsOnItsOwn() {
        val past = Booking(3, "Gala", BookingType.EVENT, BookingStatus.COMPLETED, 1, monday - 100, venue = "Town hall", tripSkipped = true)
        val form = listOf(past).again(past, monday)
        assertEquals(past.copy(id = 0, status = BookingStatus.CONFIRMED, date = monday, tripSkipped = false), form.booking)
        assertEquals(0, form.everyWeeks)
        assertNull(form.booking.seriesId)
    }
}
