package app.harpy.feature.gigs

import app.harpy.data.Gig
import app.harpy.data.GigKind
import app.harpy.data.GigPart
import app.harpy.data.GigTask
import app.harpy.data.GigTaskState
import app.harpy.data.HarpyData
import app.harpy.data.kindName
import app.harpy.domain.asShortDate

/*
 * What has to be done for a gig that the harpist puts on, and when. Every task is a number of days
 * before the gig, so the whole list moves when the gig does. No Android code, so all of it can be tested.
 */

private fun task(weeks: Int, title: String, part: GigPart = GigPart.NONE) = GigTask(title = title, daysBefore = weeks * 7, part = part)
private fun lastDays(days: Int, title: String) = GigTask(title = title, daysBefore = days)
private fun onTheDay(title: String, minutes: Int, alongside: Boolean = false) = GigTask(title = title, minutes = minutes, alongside = alongside)

/** What any gig needs: somewhere to play, someone to play, and an audience. */
private val ANY_GIG = listOf(
    task(12, "Book the date", GigPart.BOOKING),
    task(12, "Book the venue", GigPart.BOOKING),
    task(10, "Book the musicians", GigPart.MUSICIANS),
    // The harpist wants the promo out 8 weeks before, and it needs the graphics.
    task(10, "Design the graphics", GigPart.PROMOTION),
    task(9, "Format graphics for Facebook", GigPart.PROMOTION),
    task(9, "Format graphics for Instagram", GigPart.PROMOTION),
    task(9, "Format graphics for Humanitix", GigPart.PROMOTION),
    task(9, "Format graphics for posters", GigPart.PROMOTION),
    task(9, "Format graphics for flyers", GigPart.PROMOTION),
    task(8, "Send out the promo", GigPart.PROMOTION),
    task(8, "Book the sound guy", GigPart.SOUND),
    task(7, "Write the set list", GigPart.SET_LIST),
    task(6, "Make the demos", GigPart.DEMOS),
    task(5, "Send out the demos", GigPart.DEMOS),
    task(4, "Book the door person"),
    task(3, "Do the tech specs", GigPart.SOUND),
)

/** Folk in the Yard is also a meal on rugs, so there is a kitchen to run and a yard to set out. */
private val FOLK_IN_THE_YARD = ANY_GIG + listOf(
    task(4, "Book the kitchen helpers"),
    task(1, "Buy plates, cups and cutlery"),
    lastDays(3, "Buy tea and coffee"),
    lastDays(1, "Do the food shopping"),
    onTheDay("Set out the carpets", 30),
    onTheDay("Set out the rugs and pillows", 30),
    // It is ready as the table is.
    onTheDay("Cook the food", 180, alongside = true),
    onTheDay("Set up the food table", 30),
    onTheDay("Time of prayer", 15),
)

/** The list to start a gig of this kind with, in the order it is done. */
fun usualTasks(kind: GigKind): List<GigTask> =
    (if (kind == GigKind.FOLK_IN_THE_YARD) FOLK_IN_THE_YARD else ANY_GIG).sortedByDescending { it.daysBefore }.numbered()

private fun List<GigTask>.numbered() = mapIndexed { i, task -> task.copy(position = i) }

/** The last gig of the same kind. The harpist has already put its list and its times right, so the next one starts from there. */
fun HarpyData.gigToFollow(kind: GigKind, otherKind: String): Gig? {
    val name = Gig(bookingId = 0, kind = kind, otherKind = otherKind).kindName
    return gigs.filter { it.kind == kind && it.kindName.equals(name, ignoreCase = true) && tasksFor(it.id).isNotEmpty() }.maxByOrNull { booking(it.bookingId)?.date ?: 0 }
}

/**
 * The list to start with: what was done for the last one, all of it still to do, or else the usual one.
 * If the last one was planned at short notice, its dates were closed up to fit, so they are opened out again.
 */
fun HarpyData.startingTasks(kind: GigKind, otherKind: String): List<GigTask> {
    val usual = usualTasks(kind)
    val last = tasksFor(gigToFollow(kind, otherKind)?.id ?: return usual)
    val hurried = last.maxOf { it.daysBefore } < usual.maxOf { it.daysBefore }
    return last.map { task ->
        val days = if (hurried && task.daysBefore > 0) usual.firstOrNull { it.title == task.title }?.daysBefore else null
        task.copy(id = 0, gigId = 0, state = if (task.state == GigTaskState.NOT_NEEDED) task.state else GigTaskState.TO_DO, who = "", daysBefore = maxOf(task.daysBefore, days ?: 0))
    }.sortedByDescending { it.daysBefore }.numbered()
}

/** The last week goes at its own pace however late the planning starts: food can't be bought a month ahead. */
private const val LAST_WEEK = 7

/**
 * Closes up [tasks] to fit in the [daysLeft] until the gig, when the first of them should have been
 * done already. They keep their order, and the last week stays as it is unless less than that is left.
 */
fun fitted(tasks: List<GigTask>, daysLeft: Int): List<GigTask> {
    val first = tasks.maxOfOrNull { it.daysBefore } ?: return tasks
    val left = maxOf(daysLeft, 0)
    if (first <= left) return tasks
    return tasks.map { task ->
        val days = when {
            task.daysBefore <= LAST_WEEK || left <= LAST_WEEK -> minOf(task.daysBefore, left)
            else -> LAST_WEEK + (task.daysBefore - LAST_WEEK) * (left - LAST_WEEK) / (first - LAST_WEEK)
        }
        // A job for the day stays on the day, and nothing else lands there while there is a day to spare.
        task.copy(daysBefore = if (task.daysBefore > 0 && left > 0) maxOf(days, 1) else days)
    }
}

/** New dates for what is still to do before the gig, by task, or none if it already fits. */
fun HarpyData.fittingIn(gig: Gig, today: Long): Map<Long, Int> {
    val date = booking(gig.bookingId)?.date ?: return emptyMap()
    val left = tasksFor(gig.id).filter { it.state == GigTaskState.TO_DO && it.daysBefore > 0 }
    if (date <= today) return emptyMap()
    return fitted(left, (date - today).toInt()).filter { new -> left.first { it.id == new.id }.daysBefore != new.daysBefore }.associate { it.id to it.daysBefore }
}

/** How far before the gig, such as "6 weeks before". */
fun leadText(daysBefore: Int): String = when {
    daysBefore == 0 -> "On the day"
    daysBefore == 1 -> "The day before"
    daysBefore == 7 -> "1 week before"
    daysBefore % 7 == 0 -> "${daysBefore / 7} weeks before"
    else -> "$daysBefore days before"
}

/** "due tomorrow" or "was due Thu 10 Dec", for the middle of a sentence. */
internal fun dueText(day: Long, today: Long): String = when (day - today) {
    0L -> "due today"
    1L -> "due tomorrow"
    else -> "${if (day < today) "was due" else "due"} ${day.asShortDate(today)}"
}

/** Everything to be done by the same day. */
data class Due(val daysBefore: Int, val day: Long, val tasks: List<GigTask>)

/** Everything before the day itself, the first to do first. */
fun HarpyData.timeline(gig: Gig): List<Due> {
    val date = booking(gig.bookingId)?.date ?: return emptyList()
    return tasksFor(gig.id).filter { it.daysBefore > 0 }.groupBy { it.daysBefore }.toSortedMap(reverseOrder()).map { (days, tasks) -> Due(days, date - days, tasks) }
}

data class GigProgress(val done: Int, val total: Int) {
    val text: String get() = when {
        total == 0 -> "Nothing to do yet"
        done == total -> "Everything is done"
        else -> "$done of $total done"
    }
}

/** What isn't needed isn't counted. */
fun HarpyData.gigProgress(gigId: Long): GigProgress = tasksFor(gigId).filter { it.state != GigTaskState.NOT_NEEDED }.let { tasks -> GigProgress(tasks.count { it.state == GigTaskState.DONE }, tasks.size) }

/** Still to do by [day], the first due first. Jobs for the day itself have times of their own. */
fun HarpyData.tasksDue(gig: Gig, day: Long): List<GigTask> {
    val date = booking(gig.bookingId)?.date ?: return emptyList()
    return tasksFor(gig.id).filter { it.state == GigTaskState.TO_DO && it.daysBefore > 0 && date - it.daysBefore <= day }.sortedByDescending { it.daysBefore }
}
