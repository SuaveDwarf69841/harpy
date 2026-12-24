package app.harpy.feature.harps

import app.harpy.data.HarpProfile
import app.harpy.data.HarpType

/**
 * One string, named the way harpists and string sellers do: octaves are counted from the top, and
 * each runs from E down to F. [place] counts down from the highest string of a concert harp, so 0 is
 * the G above the first octave and 46 is seventh octave C.
 */
@JvmInline
value class HarpString(val place: Int) : Comparable<HarpString> {
    val letter: Char get() = "GFEDCBA"[place % 7]
    val octave: Int get() = (place + 5) / 7

    /** "3C", which is also how it is stored. */
    val code: String get() = "$octave$letter"

    /** "3rd octave C" */
    val label: String get() = "${octaveLabel(octave)} octave $letter"

    override fun compareTo(other: HarpString): Int = place.compareTo(other.place)

    companion object {
        const val LOWEST = 46

        fun of(code: String): HarpString? {
            val octave = code.trim().dropLast(1).toIntOrNull() ?: return null
            val letter = "EDCBAGF".indexOf(code.trim().last().uppercaseChar())
            val place = octave * 7 - 5 + letter
            return if (letter < 0 || place !in 0..LOWEST) null else HarpString(place)
        }
    }
}

fun octaveLabel(octave: Int): String = when (octave) { 0 -> "Top"; 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${octave}th" }

fun parseStrings(text: String): List<HarpString> = text.split(',').filter { it.isNotBlank() }.mapNotNull { HarpString.of(it) }.distinct().sorted()

fun Collection<HarpString>.asCodes(): String = distinct().sorted().joinToString(",") { it.code }

/** "3C, 4F, 5G to 7C": three or more neighbours are given as a range. */
fun Collection<HarpString>.describe(): String {
    val runs = mutableListOf<MutableList<HarpString>>()
    distinct().sorted().forEach { string ->
        val last = runs.lastOrNull()
        if (last != null && string.place == last.last().place + 1) last += string else runs += mutableListOf(string)
    }
    return runs.joinToString(", ") { run -> if (run.size < 3) run.joinToString(", ") { it.code } else "${run.first().code} to ${run.last().code}" }
}

val HarpProfile.strings: List<HarpString> get() = (topString..bottomString).map { HarpString(it) }

/** On a pedal harp everything from fifth octave G down is normally wire. Lever harps vary too much to guess. */
val HarpProfile.bassWires: List<HarpString> get() = if (type == HarpType.PEDAL) strings.filter { it >= FIRST_WIRE } else emptyList()
private val FIRST_WIRE = HarpString.of("5G")!!

/** A 47-string concert harp, or a 38-string lever harp. The harpist can change either end. */
fun HarpProfile.withType(type: HarpType): HarpProfile = when (type) {
    this.type -> this
    HarpType.LEVER -> copy(type = type, topString = HarpString.of("1C")!!.place, bottomString = HarpString.of("6A")!!.place)
    else -> copy(type = type, topString = 0, bottomString = HarpString.LOWEST)
}
