package app.harpy.feature.backup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.harpy.data.HarpyData
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asTime
import app.harpy.feature.reminders.Attention
import app.harpy.ui.Routes
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** Where backups are kept: one file, which each backup replaces. */
@Serializable
data class BackupPlace(
    val uri: String,
    val fileName: String,
    /** Reads on from "kept", such as "in Google Drive". */
    val where: String,
    val onThisPhone: Boolean,
)

enum class SaveProblem(val text: String) {
    CANT_OPEN("Harpy couldn't open your backup file. Check that you're online. If the file was moved or deleted, choose a new place for it."),
    CANT_WRITE("The backup didn't finish. Check that you're online and that there's space left where it's kept, then try again."),
    NO_ROOM("There isn't enough free space on this phone to prepare a backup. Free up some space, then try again."),
    FAR_FEWER("Harpy now has less than half the records your last backup has, so it left that backup alone. If records are missing, restore the backup. If you meant to delete them, replace it."),
}

/**
 * How backups are set up on this phone and how they are going. Kept outside the database, so that
 * restoring a backup never changes where this phone's own backups go.
 */
@Serializable
data class BackupState(
    val place: BackupPlace? = null,
    /** Null when backups have no password. */
    val key: BackupKey? = null,
    val nightly: Boolean = true,
    /** When the backup was last written, in milliseconds. 0 for never. */
    val savedAt: Long = 0,
    /** When the backup was last known to match this phone: written, or checked and found unchanged. */
    val matchedAt: Long = 0,
    val bytes: Long = 0,
    /** How many there were at the last backup, counting everything. */
    val records: Int = 0,
    /** The same without [EASILY_REPLACED]. 0 until the first backup by a version of Harpy that counts them. */
    val ownRecords: Int = 0,
    val fingerprint: String = "",
    val problem: SaveProblem? = null,
    /** When a restore last replaced records that can still be put back. 0 for never. */
    val replacedAt: Long = 0,
)

/**
 * Tables that can shrink a lot without anything being lost, so they don't count when a backup is
 * compared with the last one. The bank can always give its lines again.
 */
internal val EASILY_REPLACED = setOf("settings", "bank_lines", "deleted_records", "untold_changes")

private const val DAY = 86_400_000L
private const val ENOUGH_TO_MISS = 5

/** The line for Home's "Needs attention", or null when backups are fine. */
fun BackupState.attention(records: Int, now: Long): Attention? {
    if (place == null) {
        return Attention("Back up your records", "If this phone is lost or broken, everything in Harpy goes with it.", Routes.BACKUP).takeIf { records >= ENOUGH_TO_MISS }
    }
    if (problem == SaveProblem.FAR_FEWER) return Attention("Check your backup", "Harpy has far fewer records than your last backup.", Routes.BACKUP, urgent = true)
    val days = (now - matchedAt) / DAY
    return when {
        matchedAt == 0L && problem != null -> Attention("Your backup didn't work", "Nothing has been backed up yet.", Routes.BACKUP, urgent = true)
        matchedAt == 0L -> null
        nightly && days >= 7 || days >= 14 -> Attention("Back up your records", "The last backup was $days days ago.", Routes.BACKUP, urgent = problem != null)
        else -> null
    }
}

/** Records someone typed in, for deciding whether there is anything to lose. */
fun HarpyData.recordCount(): Int = clients.size + bookings.size + invoices.size + expenses.size + trips.size + songs.size + equipment.size + otherIncome.size + homeHours.size + musicians.size + demos.size

/** "today at 2:15 pm" or "Sat 3 Jan at 2:15 pm". */
fun Long.asMoment(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
    val time = Instant.ofEpochMilli(this).atZone(zone)
    val day = time.toLocalDate().toEpochDay().asRelativeDate(Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay())
    return "${if (day == "Today" || day == "Yesterday") day.lowercase() else day} at ${(time.hour * 60 + time.minute).asTime()}"
}

/** Tables whose own name would puzzle people. */
private val LABELS = mapOf(
    "invoices" to "Quotes and invoices", "packages" to "Price list", "sheets" to "Sheet music",
    "care_jobs" to "Harp care jobs", "care_entries" to "Harp care history", "other_income" to "Tips, royalties and other income", "home_hours" to "Hours worked at home",
    "bank_lines" to "Bank statement lines", "gigs" to "Originals Gigs",
)

/** Rows that are part of something else, or not worth a line of their own. */
private val DETAILS = setOf("packing_items", "set_list_items", "invoice_lines", "km_rates", "settings", "branding", "contract_wordings", "harp_profiles", "tax_years", "deleted_records", "follow_ups", "invoice_bookings", "untold_changes",
    "gig_tasks", "gig_musicians", "gig_gear", "gig_counts", "musician_gear", "own_booking_types", "own_genres")

/** One line of the comparison shown before a restore. */
data class ComparisonLine(val label: String, val here: Int, val there: Int, val onlyHere: Int)

/** New tables show under their own name, such as "Harp strings" for harp_strings. */
internal fun List<TableComparison>.lines(): List<ComparisonLine> {
    val (details, main) = partition { it.table in DETAILS }
    fun line(label: String, tables: List<TableComparison>) = ComparisonLine(label, tables.sumOf { it.here }, tables.sumOf { it.there }, tables.sumOf { it.onlyHere })
    return main.map { line(LABELS[it.table] ?: it.table.replace('_', ' ').replaceFirstChar(Char::uppercase), listOf(it)) }.sortedBy { it.label } +
        // Only what differs matters here. Settings always has a row, even on a new phone.
        line("Lists, invoice lines and settings", details).copy(here = 0, there = 0)
}

private const val PHONE_STORAGE = "com.android.externalstorage.documents"

/** Works out what to call the place behind a file the person chose. */
internal fun placeFor(context: Context, uri: Uri): BackupPlace {
    val authority = uri.authority.orEmpty()
    val memoryCard = authority == PHONE_STORAGE && Regex("[0-9A-F]{4}-[0-9A-F]{4}:.*").matches(uri.lastPathSegment.orEmpty())
    val local = authority == PHONE_STORAGE || authority.startsWith("com.android.providers.")
    val where = when {
        memoryCard -> "on this phone's memory card"
        local -> "on this phone"
        authority.startsWith("com.google.android.apps.docs") -> "in Google Drive"
        authority.startsWith("com.microsoft.skydrive") -> "in OneDrive"
        authority.startsWith("com.dropbox") -> "in Dropbox"
        "nextcloud" in authority -> "in Nextcloud"
        else -> context.packageManager.resolveContentProvider(authority, 0)?.loadLabel(context.packageManager)?.let { "in $it" } ?: "in another app"
    }
    return BackupPlace(uri.toString(), about(context, uri).first ?: "Harpy backup", where, local)
}

/** The file's name and size. Either is null if the app holding it won't say. */
internal fun about(context: Context, uri: Uri): Pair<String?, Long?> = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
        if (!row.moveToFirst()) return@use null
        val name = row.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        val size = row.getColumnIndex(OpenableColumns.SIZE)
        (if (name < 0) null else row.getString(name)) to (if (size < 0 || row.isNull(size)) null else row.getLong(size))
    }
} catch (_: RuntimeException) {
    // Whatever goes wrong inside the other app arrives here, and a name is only nice to have.
    null
} ?: (null to null)
