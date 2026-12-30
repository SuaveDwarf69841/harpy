package app.harpy.feature.gigs

import app.harpy.data.Booking
import app.harpy.data.GigTaskState
import app.harpy.data.HarpyData
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.domain.toDate
import app.harpy.feature.reminders.Attention
import app.harpy.feature.reminders.Notice
import app.harpy.ui.Routes
import java.time.DayOfWeek

/** What is still to do for a gig is mentioned this many days before it is due. */
private const val SOON_DAYS = 3

private const val MOST_NAMED = 3

/** What Home says about gigs coming up: one line for each, however much there is to do. */
fun HarpyData.gigAttention(today: Long): List<Attention> = gigsAhead(today).flatMap { (gig, booking) ->
    val due = tasksDue(gig, today + SOON_DAYS)
    val late = due.count { booking.date - it.daysBefore < today }
    val first = due.firstOrNull()
    val jobs = if (booking.date == today) dayPlan(gig).filter { it.task.state == GigTaskState.TO_DO } else emptyList()
    listOfNotNull(
        jobs.firstOrNull()?.let { Attention(if (jobs.size == 1) "1 job left today for ${titleOf(booking)}" else "${jobs.size} jobs left today for ${titleOf(booking)}", "${it.task.title} at ${it.start.asTime()}", Routes.gig(gig.id), urgent = true) },
        first?.let {
            val on = booking.date - it.daysBefore
            val whenDue = if (on < today) "was due ${on.asShortDate(today)}" else if (on == today) "is due today" else if (on == today + 1) "is due tomorrow" else "is due ${on.asShortDate(today)}"
            val more = if (due.size == 1) "" else if (late in 2 until due.size) ". $late are late." else if (late > 1) ". All of them are late." else ""
            Attention(if (due.size == 1) "${it.title} for ${titleOf(booking)}" else "${due.size} things to do for ${titleOf(booking)}", if (due.size == 1) whenDue.replaceFirstChar { c -> c.uppercaseChar() } else "“${it.title}” $whenDue$more", Routes.gig(gig.id), urgent = late > 0)
        },
    )
}

/** Told the day before something is due. What is late comes up every Monday, so that the reminder stays worth reading. */
fun HarpyData.gigNotices(today: Long): List<Notice> = gigsAhead(today).mapNotNull { (gig, booking) ->
    val due = tasksDue(gig, today + 1).filter { task ->
        val on = booking.date - task.daysBefore
        on == today + 1 || on < today && today.toDate().dayOfWeek == DayOfWeek.MONDAY
    }
    if (due.isEmpty()) return@mapNotNull null
    val named = if (due.size <= MOST_NAMED + 1) due else due.take(MOST_NAMED)
    Notice(
        if (due.size == 1) "To do for ${titleOf(booking)}" else "${due.size} things to do for ${titleOf(booking)}",
        named.map { "${it.title}, ${if (booking.date - it.daysBefore < today) "late" else "by tomorrow"}" } + if (named.size < due.size) listOf("And ${due.size - named.size} more") else emptyList(),
        Routes.gig(gig.id),
    )
}

/** When work starts on the day, for the reminder the day before. Null when there is nothing planned, or it isn't a gig of the harpist's own. */
fun HarpyData.firstJobText(booking: Booking): String? = gigOf(booking.id)?.let { dayPlan(it).firstOrNull { job -> job.task.state == GigTaskState.TO_DO } }?.let { job -> "First job at ${job.start.asTime()}: ${job.task.title}." }
