package app.harpy.feature.gigs

import app.harpy.data.CountSource
import app.harpy.data.Gig
import app.harpy.data.GigCount
import app.harpy.data.HarpyData
import app.harpy.domain.asMoney
import java.util.Locale

/*
 * How a gig is going on Humanitix, Facebook and Instagram, one row a day, so that Harpy can say
 * whether it is growing. The harpist types the numbers in from each website or app.
 */

/** One of the numbers that a website gives, and where it is kept. */
class Measure(val label: String, val get: (GigCount) -> Int?, val set: GigCount.(Int?) -> GigCount)

private val GOING = Measure("Going", { it.going }) { copy(going = it) }
private val INTERESTED = Measure("Interested", { it.interested }) { copy(interested = it) }
private val REACH = Measure("Reach", { it.reach }) { copy(reach = it) }
private val LIKES = Measure("Likes", { it.likes }) { copy(likes = it) }
private val COMMENTS = Measure("Comments", { it.comments }) { copy(comments = it) }
private val SHARES = Measure("Shares", { it.shares }) { copy(shares = it) }
private val SOLD = Measure("Tickets sold", { it.sold }) { copy(sold = it) }
private val CHECKED_IN = Measure("Checked in", { it.checkedIn }) { copy(checkedIn = it) }

/** The numbers each website gives, the one that matters most first. */
val CountSource.measures: List<Measure> get() = when (this) {
    CountSource.HUMANITIX -> listOf(SOLD, CHECKED_IN)
    CountSource.FACEBOOK -> listOf(GOING, INTERESTED, REACH, LIKES, COMMENTS, SHARES)
    CountSource.INSTAGRAM -> listOf(LIKES, COMMENTS, SHARES, REACH)
}

fun Gig.linkTo(source: CountSource): String = when (source) {
    CountSource.HUMANITIX -> humanitixLink
    CountSource.FACEBOOK -> facebookLink
    CountSource.INSTAGRAM -> instagramLink
}

fun Gig.withLink(source: CountSource, link: String): Gig = when (source) {
    CountSource.HUMANITIX -> copy(humanitixLink = link)
    CountSource.FACEBOOK -> copy(facebookLink = link)
    CountSource.INSTAGRAM -> copy(instagramLink = link)
}

val CountSource.whichLink: String get() = when (this) {
    CountSource.HUMANITIX -> "Your event's page on Humanitix"
    CountSource.FACEBOOK -> "Your Facebook event, or a post about the gig"
    CountSource.INSTAGRAM -> "Your main post or reel about the gig"
}

val CountSource.whereToLook: String get() = when (this) {
    CountSource.HUMANITIX -> "They are on your event's dashboard in Humanitix. Leave out any you don't want."
    CountSource.FACEBOOK -> "They are on your event or post, under its insights. Leave out any you don't want."
    CountSource.INSTAGRAM -> "They are under View insights on your post. Leave out any you don't want."
}

/** One website's days, the latest first. */
fun HarpyData.countsFrom(gigId: Long, source: CountSource): List<GigCount> = countsFor(gigId).filter { it.source == source }.sortedByDescending { it.day }

/** "Up 5 since Sat 3 Jan", or empty when there is nothing earlier to compare with. */
fun List<GigCount>.change(measure: Measure, dayText: (Long) -> String): String {
    val known = filter { measure.get(it) != null }
    val now = known.firstOrNull() ?: return ""
    val before = known.getOrNull(1) ?: return ""
    val more = measure.get(now)!! - measure.get(before)!!
    val since = dayText(before.day)
    return if (more > 0) "Up ${more.asNumber()} since $since" else if (more < 0) "Down ${(-more).asNumber()} since $since" else "The same as $since"
}

/** Whether anything was filled in. */
val GigCount.isEmpty: Boolean get() = takenCents == null && source.measures.all { it.get(this) == null }

/** One day's numbers, each on its own line, such as "Tickets sold: 42". */
val GigCount.inWords: String get() = (source.measures.mapNotNull { measure -> measure.get(this)?.let { "${measure.label}: ${it.asNumber()}" } } + listOfNotNull(takenCents?.let { "Ticket sales: ${it.asMoney()}" })).joinToString("\n")

/** With a comma in the thousands, like money. */
internal fun Int.asNumber(): String = "%,d".format(Locale.ENGLISH, this)

/** What was typed for a number, or null when there isn't one. */
fun String.asCount(): Int? = filter { it.isDigit() }.take(9).toIntOrNull()

/** "42 of 80 sold for $1,050.00", or empty when nobody has said. */
fun HarpyData.ticketText(gig: Gig): String {
    val latest = countsFrom(gig.id, CountSource.HUMANITIX)
    val sold = latest.firstNotNullOfOrNull { it.sold } ?: return if (gig.tickets > 0) "${gig.tickets} tickets" else ""
    val taken = latest.firstNotNullOfOrNull { it.takenCents }
    return (if (gig.tickets > 0) "$sold of ${gig.tickets} tickets sold" else if (sold == 1) "1 ticket sold" else "$sold tickets sold") + if (taken != null) " for ${taken.asMoney()}" else ""
}

/** One line for the gig's own screen. */
fun HarpyData.countsSummary(gig: Gig): String {
    val going = countsFrom(gig.id, CountSource.FACEBOOK).firstNotNullOfOrNull { it.going }
    val likes = countsFrom(gig.id, CountSource.INSTAGRAM).firstNotNullOfOrNull { it.likes }
    return listOfNotNull(ticketText(gig).ifEmpty { null }, going?.let { "$it going on Facebook" }, likes?.let { "$it ${if (it == 1) "like" else "likes"} on Instagram" })
        .joinToString("\n").ifEmpty { "Link your Humanitix, Facebook and Instagram pages" }
}

/** What was typed or pasted, as a web address, or null when it isn't one. */
fun webLink(typed: String): String? {
    val text = typed.trim()
    if (text.isEmpty()) return ""
    val link = if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(text)) text else "https://$text"
    return link.takeIf { Regex("^https?://[^\\s/?#@]+\\.[^\\s/?#@]{2,}([/?#]\\S*)?$", RegexOption.IGNORE_CASE).matches(it) }
}
