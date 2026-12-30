package app.harpy.feature.gigs

import app.harpy.data.GigGear
import app.harpy.data.HarpyData
import app.harpy.data.MusicianGear

/*
 * The sound gear for a gig: what each musician brings, what they need the harpist to have there, and
 * whether the harpist's own list for the gig covers it.
 */

/** Offered in the menu, along with anything the harpist has typed before. */
val SOUND_GEAR = listOf(
    "Vocal microphone", "Instrument microphone", "Clip-on microphone", "Microphone stand", "DI box", "Guitar amp", "Bass amp", "Keyboard amp",
    "PA speaker", "Speaker stand", "Foldback speaker", "Subwoofer", "Mixing desk", "Microphone lead", "Guitar lead", "Speaker lead", "Extension lead", "Power board",
    "Drum kit", "Keyboard stand", "Music stand", "Stool",
)

internal fun String.sameGear(other: String) = trim().equals(other.trim(), ignoreCase = true)

/** Gear the harpist has typed that isn't in [SOUND_GEAR], to be offered again. */
fun HarpyData.ownGear(): List<String> =
    (musicianGear.map { it.item } + gigGear.map { it.item }).map { it.trim() }.filter { typed -> typed.isNotEmpty() && SOUND_GEAR.none { it.sameGear(typed) } }.distinctBy { it.lowercase() }.sorted()

/** "2 × Vocal microphone". */
fun gearText(item: String, quantity: Int): String = if (quantity == 1) item else "$quantity × $item"

fun List<MusicianGear>.asGearText(): String = joinToString("\n") { gearText(it.item, it.quantity) }

/** Something the musicians at a gig need, how many of it, and who for. */
data class GearNeed(val item: String, val quantity: Int, val whose: List<String>)

/** What the musicians at a gig need from the harpist, whether they have said yes yet or not. */
fun HarpyData.gearNeeded(gigId: Long): List<GearNeed> = playersAt(gigId)
    .flatMap { player -> gearOf(player.musicianId).filter { !it.brings }.map { it to musician(player.musicianId)!!.name } }
    .groupBy { it.first.item.trim().lowercase() }.values
    .map { same -> GearNeed(same.first().first.item, same.sumOf { it.first.quantity }, same.map { it.second }.distinct()) }

/** What the harpist's list for the gig is still short of. */
fun HarpyData.gearMissing(gigId: Long): List<GearNeed> {
    val list = gearFor(gigId)
    return gearNeeded(gigId).mapNotNull { need ->
        val short = need.quantity - list.filter { it.item.sameGear(need.item) }.sumOf { it.quantity }
        if (short > 0) need.copy(quantity = short) else null
    }
}

/** The list with [missing] on it: more of something it has, or something new. */
fun List<GigGear>.withNeeds(gigId: Long, missing: List<GearNeed>): List<GigGear> = missing.map { need ->
    // One that is ready stays ready. The extra ones still have to be found.
    firstOrNull { it.item.sameGear(need.item) && !it.ready }?.let { it.copy(quantity = it.quantity + need.quantity) } ?: GigGear(gigId = gigId, item = need.item, quantity = need.quantity)
}

/** One line for the gig's own screen. */
fun HarpyData.soundSummary(gigId: Long): String {
    val list = gearFor(gigId)
    val missing = gearMissing(gigId).sumOf { it.quantity }
    return listOfNotNull(
        if (list.isEmpty()) "Nothing on the list yet" else "${list.count { it.ready }} of ${list.size} ready",
        if (missing > 0) "$missing more needed by the musicians" else null,
    ).joinToString(", ")
}
