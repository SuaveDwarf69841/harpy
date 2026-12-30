package app.harpy.feature.gigs

import app.harpy.data.Gig
import app.harpy.data.GigTask
import app.harpy.data.GigTaskState
import app.harpy.data.HarpyData

/*
 * When to start each job on the day of a gig, from how long the harpist says each one takes. The
 * last job ends as the doors open, and the others are worked back from there.
 */

/** A job on the day, in minutes after midnight. [start] is below 0 when it has to begin the evening before. */
data class DayJob(val task: GigTask, val start: Int, val end: Int)

/**
 * [jobs] in the order they are done, ready by [ready]. One with a time of its own keeps it, and the
 * others go around it. One that someone else does alongside takes none of the harpist's time: it ends
 * along with the job after it. In the order they start.
 */
fun dayPlan(jobs: List<GigTask>, ready: Int): List<DayJob> {
    val fixed = jobs.filter { it.atMinute != null }.map { DayJob(it, it.atMinute!!, it.atMinute + it.minutes) }
    var free = ready
    var nextEnds = ready
    val fitted = jobs.filter { it.atMinute == null }.reversed().map { job ->
        if (job.alongside) return@map DayJob(job, nextEnds - job.minutes, nextEnds)
        var end = free
        // Moving in front of one fixed time can run into the one before it.
        while (true) end = fixed.filter { it.start < end && end - job.minutes < it.end }.minOfOrNull { it.start } ?: break
        free = end - job.minutes
        nextEnds = end
        DayJob(job, free, end)
    }
    return (fitted.reversed() + fixed).sortedWith(compareBy({ it.start }, { it.end }))
}

/**
 * The jobs in their new order when [job] is done one [step] earlier (-1) or later (1), or null when it can't be.
 * One that goes on alongside takes up no time, so the harpist's own jobs change places past it.
 */
fun List<GigTask>.moved(job: GigTask, step: Int): List<GigTask>? {
    if (job.atMinute != null) return null
    val others = filter { it.id == job.id || it.atMinute == null && it.state != GigTaskState.NOT_NEEDED && (job.alongside || !it.alongside) }
    val other = others.getOrNull(others.indexOfFirst { it.id == job.id } + step) ?: return null
    return map { if (it.id == job.id) other else if (it.id == other.id) job else it }
}

/** When everything has to be ready: as the doors open, or when the music starts if nobody has said. */
fun HarpyData.readyMinute(gig: Gig): Int = gig.doorsMinute ?: booking(gig.bookingId)?.startMinute ?: 0

fun HarpyData.dayPlan(gig: Gig): List<DayJob> = dayPlan(tasksFor(gig.id).filter { it.daysBefore == 0 && it.state != GigTaskState.NOT_NEEDED }, readyMinute(gig))

/** Jobs with a time of their own that aren't over when the doors open. */
fun List<DayJob>.tooLate(ready: Int): List<DayJob> = filter { it.task.atMinute != null && it.end > ready }
