package app.harpy.feature.harps

import app.harpy.data.CareEntry
import app.harpy.data.CareJob
import app.harpy.data.CareKind
import app.harpy.data.Equipment
import app.harpy.data.EquipmentKind
import app.harpy.data.HarpProfile
import app.harpy.data.HarpType
import app.harpy.data.HarpyData
import app.harpy.domain.asShortDate
import app.harpy.domain.toDate
import java.time.temporal.ChronoUnit

/*
 * When harp work is due and what the log says about each string. No Android code. The log is the
 * only record of what was done, so nothing here is stored twice.
 */

/** Long enough ahead to book a technician, who may only visit a few times a year. */
const val CARE_NOTICE_DAYS = 28

enum class CareState { FINE, SOON, OVERDUE, BOOKED, VISIT_PASSED }

data class JobStatus(val job: CareJob, val lastDone: Long?, val due: Long, val state: CareState) {
    val needsAttention: Boolean get() = state == CareState.SOON || state == CareState.OVERDUE || state == CareState.VISIT_PASSED
}

fun HarpyData.harp(id: Long): Equipment? = equipment(id)?.takeIf { it.kind == EquipmentKind.HARP }
fun HarpyData.harpProfile(id: Long): HarpProfile? = harpProfiles.firstOrNull { it.equipmentId == id }
fun HarpyData.careLog(harpId: Long): List<CareEntry> = careEntries.filter { it.equipmentId == harpId }

fun HarpyData.status(job: CareJob, today: Long): JobStatus {
    val last = careEntries.filter { it.jobId == job.id }.maxOfOrNull { it.date }
    val due = (last ?: job.countFrom).toDate().plusMonths(job.everyMonths.toLong()).toEpochDay()
    val booked = job.bookedFor
    val state = when {
        booked != null && booked >= today -> CareState.BOOKED
        booked != null -> CareState.VISIT_PASSED
        due < today -> CareState.OVERDUE
        due <= today + CARE_NOTICE_DAYS -> CareState.SOON
        else -> CareState.FINE
    }
    return JobStatus(job, last, due, state)
}

/** The harp's repeating work, soonest due first. */
fun HarpyData.careJobs(harpId: Long, today: Long): List<JobStatus> =
    careJobs.filter { it.equipmentId == harpId }.map { status(it, today) }.sortedBy { it.job.bookedFor ?: it.due }

/** "Was due Sat 3 Jan", "Booked for tomorrow". */
fun JobStatus.text(today: Long): String = when (state) {
    CareState.BOOKED -> "Booked for ${job.bookedFor!!.inSentence(today)}"
    CareState.VISIT_PASSED -> "Was booked for ${job.bookedFor!!.inSentence(today)}"
    CareState.OVERDUE -> "Was due ${due.inSentence(today)}"
    else -> "Due ${due.inSentence(today)}"
}

private fun Long.inSentence(today: Long): String = when (this - today) { 0L -> "today"; 1L -> "tomorrow"; -1L -> "yesterday"; else -> asShortDate(today) }

/** "Every 2 years", "Every 18 months". */
fun everyText(months: Int): String = when {
    months == 1 -> "Every month"
    months == 12 -> "Every year"
    months % 12 == 0 -> "Every ${months / 12} years"
    else -> "Every $months months"
}

/** How long ago, roughly: "today", "3 weeks ago", "2 years ago". */
fun Long.ago(today: Long): String {
    val days = today - this
    val months = ChronoUnit.MONTHS.between(toDate(), today.toDate())
    fun of(n: Long, unit: String) = if (n == 1L) "1 $unit ago" else "$n ${unit}s ago"
    return when {
        days <= 0 -> "today"
        days < 14 -> of(days, "day")
        months < 2 -> of(days / 7, "week")
        months < 24 -> of(months, "month")
        else -> of(months / 12, "year")
    }
}

/** When each string was last replaced. A string that isn't here has never been logged. */
fun List<CareEntry>.stringDates(): Map<HarpString, Long> = buildMap {
    this@stringDates.filter { it.kind == CareKind.STRINGS }.forEach { entry ->
        parseStrings(entry.strings).forEach { put(it, maxOf(entry.date, get(it) ?: entry.date)) }
    }
}

/** Strings replaced three times in the last year outside planned work, which can mean something on the harp is cutting them. */
fun List<CareEntry>.oftenBroken(today: Long): List<HarpString> {
    val since = today.toDate().minusYears(1).toEpochDay()
    return filter { it.kind == CareKind.STRINGS && it.jobId == null && it.date > since }
        .flatMap { parseStrings(it.strings) }.groupingBy { it }.eachCount().filterValues { it >= 3 }.keys.sorted()
}

/** What the log row is called. */
fun CareEntry.heading(): String = title.ifBlank { if (kind == CareKind.STRINGS) "Strings replaced" else kind.label }

/** "3C, 4F", and who did it. */
fun CareEntry.summary(): String =
    listOf(parseStrings(strings).describe(), if (doneBy.isBlank()) "" else "Done by $doneBy", notes).filter { it.isNotBlank() }.joinToString("\n")

/** The people who have worked on any harp, latest first, to fill in the form. */
fun HarpyData.careHelpers(): List<String> = careEntries.map { it.doneBy.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(3)

/**
 * Work most harps need, offered when care is first set up; the harpist can change or drop any of it.
 * Yearly regulation for pedal harps and "after several years" for lever harps are The Harp
 * Connection's advice. Harp Column suggests new bass wires every year for professionals and every
 * two to three years for everyone else, so this starts in between. Checked December 2026.
 */
fun HarpProfile.usualJobs(today: Long): List<CareJob> = when (type) {
    HarpType.PEDAL -> listOf(
        CareJob(equipmentId = equipmentId, title = "Regulation", everyMonths = 12, countFrom = today),
        CareJob(equipmentId = equipmentId, title = "New bass wires", kind = CareKind.STRINGS, everyMonths = 24, countFrom = today, strings = bassWires.asCodes()),
    )
    HarpType.LEVER -> listOf(CareJob(equipmentId = equipmentId, title = "Lever regulation", everyMonths = 36, countFrom = today))
    HarpType.OTHER -> listOf(CareJob(equipmentId = equipmentId, title = "Check-up", kind = CareKind.OTHER, everyMonths = 12, countFrom = today))
}

/** The most pressing thing about any harp still owned, for a link to the care log. */
fun HarpyData.harpsSummary(today: Long): String {
    val harps = harps()
    val next = harps.flatMap { harp -> careJobs(harp.id, today).map { harp to it } }.minByOrNull { (_, status) -> status.job.bookedFor ?: status.due }
    return when {
        harps.isEmpty() -> "Strings, regulation and repairs"
        next == null -> if (harps.size == 1) harps.single().name else "${harps.size} harps"
        else -> "${next.second.job.title} ${next.second.text(today).replaceFirstChar { it.lowercase() }}" + if (harps.size == 1) "" else ", ${next.first.name}"
    }
}
