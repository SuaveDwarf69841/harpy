package app.harpy.feature.backup

import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * What is inside a backup: a zip with backup.json first, then the database file, every attached file
 * under files/, and end.json last. The last entry says how many files there were, so a backup that
 * was cut short is never mistaken for a whole one.
 */

enum class ReadProblem(val text: String) {
    NOT_A_BACKUP("That file isn't a Harpy backup."),
    DAMAGED("This backup is damaged or incomplete, so Harpy can't use it. If you have another copy, try that one."),
    TOO_NEW("This backup was made by a newer version of Harpy. Update Harpy on this phone, then try again."),
    NO_ROOM("There isn't enough free space on this phone to restore this backup. Free up some space, then try again."),
    CANT_READ("Harpy couldn't read that file. If it's in Google Drive or another online place, check that you're online."),
}

class UnreadableBackup(val problem: ReadProblem) : IOException(problem.text)

/** Written at the start of a backup, so it can be described before it is restored. */
@Serializable
data class BackupInfo(
    /** Raised only when an older Harpy could not read the file at all. New tables don't need it. */
    val format: Int = FORMAT,
    /** The database version, which Room uses to bring an older backup up to date. */
    val schema: Int,
    val madeAt: Long,
    val appVersion: String = "",
    val phone: String = "",
    /** Rows in each table. */
    val records: Map<String, Int> = emptyMap(),
    /** Space needed once unpacked. */
    val bytes: Long = 0,
) {
    companion object { const val FORMAT = 1 }
}

@Serializable private data class BackupEnd(val files: Int)

private const val INFO = "backup.json"
private const val DATABASE = "harpy.db"
private const val FILES = "files/"
private const val END = "end.json"
private val LENIENT = Json { ignoreUnknownKeys = true }

/** Folders in filesDir that belong to Android libraries, not to the harpist. */
private val NOT_OURS = setOf("datastore")

/**
 * Every attached file, as a path such as "receipts/photo.jpg". Any folder a feature makes in
 * [filesDir] is included. Loose files there are not: libraries leave their own.
 */
internal fun attachments(filesDir: File): List<String> =
    filesDir.listFiles().orEmpty().filter { it.isDirectory && it.name !in NOT_OURS }
        .flatMap { folder -> folder.walkTopDown().filter { it.isFile } }
        .map { it.relativeTo(filesDir).invariantSeparatorsPath }.sorted()

/** Room to work in: the database and attached files of a backup, unpacked or about to be packed. */
internal class Unpacked(val folder: File) {
    val database get() = File(folder, DATABASE)
    val files get() = File(folder, FILES)
}

/** Writes a whole backup to [out] and closes it. */
internal fun writeArchive(out: OutputStream, info: BackupInfo, database: File, filesDir: File, paths: List<String>) = ZipOutputStream(out).use { zip ->
    // Photos and PDFs hardly shrink, so don't spend the battery trying.
    zip.setLevel(Deflater.BEST_SPEED)
    fun add(name: String, content: InputStream) {
        zip.putNextEntry(ZipEntry(name))
        content.use { it.copyTo(zip) }
        zip.closeEntry()
    }
    add(INFO, Json.encodeToString(info).byteInputStream())
    add(DATABASE, database.inputStream())
    var count = 0
    paths.forEach { path ->
        // Someone may delete a receipt while this runs.
        val content = try { File(filesDir, path).inputStream() } catch (e: FileNotFoundException) { if (File(filesDir, path).exists()) throw e else return@forEach }
        add(FILES + path, content)
        count++
    }
    add(END, Json.encodeToString(BackupEnd(count)).byteInputStream())
}

/**
 * Reads a whole backup, checking every byte. Unpacks it into [target], or only checks it when that is null.
 * [onInfo] can throw to stop before anything is unpacked. Throws [UnreadableBackup] if it isn't complete.
 */
internal fun readArchive(input: InputStream, target: Unpacked?, onInfo: (BackupInfo) -> Unit = {}): BackupInfo {
    try {
        val zip = ZipInputStream(input)
        val first = zip.nextEntry
        if (first?.name != INFO) throw UnreadableBackup(ReadProblem.NOT_A_BACKUP)
        val info = LENIENT.decodeFromString<BackupInfo>(zip.readBytes().decodeToString())
        if (info.format > BackupInfo.FORMAT) throw UnreadableBackup(ReadProblem.TOO_NEW)
        onInfo(info)
        var database = false
        var files = 0
        while (true) {
            val name = (zip.nextEntry ?: throw UnreadableBackup(ReadProblem.DAMAGED)).name
            when {
                name == DATABASE -> { zip.unpack(target?.database); database = true }
                name.startsWith(FILES) -> { zip.unpack(target?.let { inside(it.files, name.removePrefix(FILES)) }); files++ }
                name == END -> {
                    val end = LENIENT.decodeFromString<BackupEnd>(zip.readBytes().decodeToString())
                    if (!database || end.files != files) throw UnreadableBackup(ReadProblem.DAMAGED)
                    return info
                }
            }
        }
    } catch (_: ZipException) {
        throw UnreadableBackup(ReadProblem.DAMAGED)
    } catch (_: EOFException) {
        throw UnreadableBackup(ReadProblem.DAMAGED)
    } catch (_: SerializationException) {
        throw UnreadableBackup(ReadProblem.DAMAGED)
    }
}

private fun InputStream.unpack(target: File?) {
    if (target == null) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (read(buffer) >= 0) Unit
        return
    }
    target.parentFile?.mkdirs()
    target.outputStream().use { copyTo(it) }
}

/** A made-up backup must not be able to write outside [folder], or loose files into filesDir. */
private fun inside(folder: File, path: String): File {
    val parts = path.split('/')
    if (parts.size < 2 || parts.any { it.isEmpty() || it == "." || it == ".." || '\\' in it }) throw UnreadableBackup(ReadProblem.DAMAGED)
    return File(folder, path)
}
