package app.harpy.feature.backup

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Build
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import app.harpy.HarpyApp
import app.harpy.data.HarpyDb
import app.harpy.data.Settings
import app.harpy.feature.reminders.LeaveAlerts
import app.harpy.feature.reminders.Reminders
import app.harpy.feature.widget.NextUpWidget
import java.io.BufferedInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Where the restore screen is up to. Kept here rather than in the screen, so it survives rotation and being left for a moment. */
sealed interface RestoreStep {
    data object Choose : RestoreStep
    data class Working(val text: String, val canLeave: Boolean = true) : RestoreStep
    data class AskPassword(val wrong: Boolean = false) : RestoreStep
    data class Failed(val text: String) : RestoreStep
    data class Compare(val info: BackupInfo, val lines: List<ComparisonLine>, val filesHere: Int, val filesThere: Int, val filesOnlyHere: Int) : RestoreStep {
        val phoneIsEmpty get() = lines.all { it.here == 0 } && filesHere == 0
        val onlyHere get() = lines.filter { it.onlyHere > 0 }
        val losesNothing get() = phoneIsEmpty || onlyHere.isEmpty() && filesOnlyHere == 0
    }
    /** [canContinueThere] offers to keep backing up to the file that was just restored. */
    data class Done(val info: BackupInfo, val canContinueThere: Boolean, val canUndo: Boolean) : RestoreStep
}

/**
 * Makes backups and restores them. One backup is one file holding the database and every attached
 * file; see Archive.kt and Vault.kt for what is in it.
 */
class Backups(private val app: HarpyApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saved = app.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private val current = MutableStateFlow(readState())
    private val busy = MutableStateFlow(false)
    private val step = MutableStateFlow<RestoreStep>(RestoreStep.Choose)

    val state: StateFlow<BackupState> = current.asStateFlow()

    /** True while a backup is being made. */
    val saving: StateFlow<Boolean> = busy.asStateFlow()
    val restore: StateFlow<RestoreStep> = step.asStateFlow()

    private val turn = Mutex()
    private var tidied = false

    // These are never part of a backup, because they aren't in filesDir.
    private val packing = File(app.cacheDir, "backup")
    private val opened = File(app.noBackupFilesDir, "restore")
    private val replaced = File(app.noBackupFilesDir, "replaced")
    private val undoing = File(app.noBackupFilesDir, "undoing")

    private var source: Uri? = null
    private var sourceKey: BackupKey? = null

    private fun readState(): BackupState = saved.getString("state", null)?.let {
        try { STORED.decodeFromString<BackupState>(it) } catch (_: SerializationException) { null }
    } ?: BackupState()

    private fun change(edit: (BackupState) -> BackupState) {
        current.update(edit)
        saved.edit().putString("state", STORED.encodeToString(current.value)).apply()
    }

    /** Called when the app starts. Someone may choose a place at the same moment, and that has to win, so this looks again. */
    suspend fun start() = alone {
        do {
            val state = current.value
            BackupSchedule.sync(app, state)
        } while (state != current.value)
    }

    /** One backup or restore at a time, after clearing up anything left behind if the phone stopped Harpy half way. */
    private suspend fun <T> alone(work: suspend () -> T): T = turn.withLock {
        if (!tidied) {
            tidied = true
            packing.deleteRecursively()
            opened.deleteRecursively()
            if (undoing.exists()) {
                replaced.deleteRecursively()
                undoing.renameTo(replaced)
            }
            if (current.value.replacedAt in 1 until System.currentTimeMillis() - KEEP_REPLACED) forgetReplaced()
        }
        work()
    }

    // Setting up

    /** Starts keeping backups in the file at [uri], and makes the first one. A null [password] leaves the password as it was. */
    fun keepIn(uri: Uri, password: String? = null) = scope.launch {
        busy.value = true
        val key = password?.let { if (it.isBlank()) null else BackupKey.from(it) } ?: current.value.key.takeIf { password == null }
        keepIn(uri, key)
    }

    private suspend fun keepIn(uri: Uri, key: BackupKey?) {
        val old = current.value.place?.uri
        // Without this Harpy could only write there until the phone restarts. Not every app offers it.
        permission(uri) { app.contentResolver.takePersistableUriPermission(uri, READ_WRITE) }
        if (old != null && old != uri.toString()) permission(uri) { app.contentResolver.releasePersistableUriPermission(Uri.parse(old), READ_WRITE) }
        val place = placeFor(app, uri)
        change { BackupState(place = place, key = key, nightly = it.nightly, replacedAt = it.replacedAt) }
        BackupSchedule.restart(app, current.value)
        save(replaceAnyway = true)
    }

    private fun permission(uri: Uri, work: () -> Unit): Boolean = try { work(); true } catch (_: SecurityException) { false }

    /** Changes the password, or takes it off when blank, and makes a new backup with it. */
    fun setPassword(password: String) = scope.launch {
        busy.value = true
        val key = if (password.isBlank()) null else BackupKey.from(password)
        change { it.copy(key = key, fingerprint = "") }
        save(replaceAnyway = false)
    }

    fun setNightly(on: Boolean) = scope.launch {
        change { it.copy(nightly = on) }
        BackupSchedule.restart(app, current.value)
    }

    // Backing up

    fun saveNow(replaceAnyway: Boolean = false) = scope.launch { save(replaceAnyway) }

    /**
     * Makes a backup and returns what went wrong, or null. [onlyIfChanged] skips the work when
     * nothing has changed since the last one. Unless told to [replaceAnyway], a backup is never
     * replaced by one with less than half its records.
     */
    suspend fun save(replaceAnyway: Boolean = false, onlyIfChanged: Boolean = false): SaveProblem? = alone {
        withContext(Dispatchers.IO) {
            val place = current.value.place ?: return@withContext null.also { busy.value = false }
            busy.value = true
            try {
                make(place, replaceAnyway, onlyIfChanged)
                null
            } catch (e: SaveFailed) {
                change { it.copy(problem = e.problem) }
                e.problem
            } finally {
                packing.deleteRecursively()
                busy.value = false
            }
        }
    }

    private class SaveFailed(val problem: SaveProblem, cause: Exception? = null) : Exception(cause)

    private suspend fun make(place: BackupPlace, replaceAnyway: Boolean, onlyIfChanged: Boolean) {
        val now = System.currentTimeMillis()
        val before = current.value
        val database = File(packing, "harpy.db")
        val finished = File(packing, "finished")
        val print: String
        val total: Int
        val own: Int
        try {
            packing.deleteRecursively()
            packing.mkdirs()
            app.db.copyTo(database)
            forgetKeys(database)
            val paths = attachments(app.filesDir)
            print = fingerprint(database, paths)
            if (onlyIfChanged && print == before.fingerprint) return change { it.copy(matchedAt = now, problem = null) }

            val records = app.db.openHelper.writableDatabase.countRows()
            total = records.filterKeys { it != "settings" }.values.sum()
            own = records.filterKeys { it !in EASILY_REPLACED }.values.sum()
            val (had, has) = if (before.ownRecords > 0) before.ownRecords to own else before.records to total
            if (!replaceAnyway && had >= 20 && has < had / 2) throw SaveFailed(SaveProblem.FAR_FEWER)

            val info = BackupInfo(
                schema = app.db.openHelper.writableDatabase.version, madeAt = now, appVersion = version(), phone = phoneName(),
                records = records, bytes = database.length() + paths.sumOf { File(app.filesDir, it).length() },
            )
            writeArchive(finished.outputStream().buffered().let { if (before.key == null) it else SealedOutput(it, before.key) }, info, database, app.filesDir, paths)
            // Read it all back before the last good backup is replaced.
            finished.inputStream().use { file -> readArchive(unseal(file, before.key), target = null) }
        } catch (e: IOException) {
            throw SaveFailed(SaveProblem.NO_ROOM, e)
        } catch (e: SQLiteException) {
            throw SaveFailed(SaveProblem.NO_ROOM, e)
        }

        try {
            openForWriting(Uri.parse(place.uri)).use { out -> finished.inputStream().use { it.copyTo(out) } }
        } catch (e: FileNotFoundException) {
            throw SaveFailed(SaveProblem.CANT_OPEN, e)
        } catch (e: IOException) {
            throw SaveFailed(SaveProblem.CANT_WRITE, e)
        } catch (e: RuntimeException) {
            // The app that holds the file can fail in ways that arrive here as almost anything.
            throw SaveFailed(SaveProblem.CANT_OPEN, e)
        }
        change { it.copy(savedAt = now, matchedAt = now, bytes = finished.length(), records = total, ownRecords = own, fingerprint = print, problem = null) }
    }

    /**
     * A backup can be passed around, and whoever has the harpist's key to Google Maps can run up a bill with it.
     * Changing a row can leave the old one in the file, so the file is written again without it.
     */
    private fun forgetKeys(file: File) = opening(file) {
        it.execSQL("UPDATE settings SET mapsKey = ''")
        it.execSQL("VACUUM")
    }

    /** So a backup has no keys in it, and a phone that is restored from one goes on with its own. */
    private suspend fun keepKeys(file: File) {
        val key = app.db.settings().get()?.mapsKey.orEmpty()
        if (key.isNotEmpty()) opening(file) { it.execSQL("UPDATE settings SET mapsKey = ? WHERE mapsKey = ''", arrayOf(key)) }
    }

    private inline fun opening(file: File, work: (SupportSQLiteDatabase) -> Unit) {
        val database = HarpyDb.open(app, file.path)
        try { work(database.openHelper.writableDatabase) } finally { database.close() }
    }

    /** Asks for the old content to be cleared first. An app that can't do that gets a plain write, which is safe: whatever is left after the end of a backup is ignored. */
    private fun openForWriting(uri: Uri): OutputStream {
        val out = try {
            app.contentResolver.openOutputStream(uri, "wt")
        } catch (_: IllegalArgumentException) {
            app.contentResolver.openOutputStream(uri, "w")
        } catch (_: UnsupportedOperationException) {
            app.contentResolver.openOutputStream(uri, "w")
        }
        return out ?: throw FileNotFoundException()
    }

    /** Changes whenever a record or an attached file does. */
    private fun fingerprint(database: File, paths: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        database.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        paths.forEach { path -> File(app.filesDir, path).let { digest.update("$path ${it.length()} ${it.lastModified()}\n".toByteArray()) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun version(): String = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    private fun phoneName(): String = Build.MODEL.let { if (it.startsWith(Build.MANUFACTURER, ignoreCase = true)) it else "${Build.MANUFACTURER.replaceFirstChar(Char::uppercase)} $it" }

    // Restoring

    /** Back to the first step, forgetting whatever was opened. */
    fun leaveRestore() {
        step.value = RestoreStep.Choose
        scope.launch { alone { opened.deleteRecursively() } }
    }

    /** Brings the backup at [uri] onto the phone and looks inside. */
    fun openBackup(uri: Uri) = restoring("Opening the backup") {
        source = uri
        sourceKey = null
        opened.deleteRecursively()
        opened.mkdirs()
        try {
            // Copied first, so that a second try at the password doesn't download it again.
            val input = app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException()
            input.use { from -> download().outputStream().use { from.copyTo(it) } }
        } catch (_: RuntimeException) {
            throw UnreadableBackup(ReadProblem.CANT_READ)
        } catch (_: IOException) {
            throw UnreadableBackup(if (opened.usableSpace < LITTLE) ReadProblem.NO_ROOM else ReadProblem.CANT_READ)
        }
        val header = download().inputStream().buffered().use(SealedHeader::read)
        when {
            header == null -> look()
            // The password this phone already uses may well be the right one.
            current.value.key?.let(header::fits) == true -> { sourceKey = current.value.key; look() }
            else -> RestoreStep.AskPassword()
        }
    }

    fun tryPassword(password: String) = restoring("Checking the password") {
        val header = download().inputStream().buffered().use(SealedHeader::read)
        sourceKey = header?.unlock(password)
        if (header != null && sourceKey == null) RestoreStep.AskPassword(wrong = true) else {
            step.value = RestoreStep.Working("Opening the backup")
            look()
        }
    }

    /** Replaces everything on this phone with the opened backup. */
    fun restoreOpened() {
        val info = (step.value as? RestoreStep.Compare ?: return).info
        restoring("Restoring your records", canLeave = false) {
            val hadRecords = hasAnythingToLose()
            swapIn(Unpacked(opened))
            if (!hadRecords) forgetReplaced()
            RestoreStep.Done(info, canContinueThere = current.value.place == null && source != null, canUndo = hadRecords)
        }
    }

    /** Puts back what the last restore replaced. What is there now is kept in its place, so this can be reversed too. */
    fun undoRestore() = restoring("Putting your earlier records back", canLeave = false) {
        if (!Unpacked(replaced).database.exists() || !replaced.renameTo(undoing)) throw UnreadableBackup(ReadProblem.DAMAGED)
        val madeAt = current.value.replacedAt
        try {
            swapIn(Unpacked(undoing))
        } catch (e: Exception) {
            undoing.renameTo(replaced)
            change { it.copy(replacedAt = madeAt) }
            throw e
        }
        undoing.deleteRecursively()
        RestoreStep.Done(BackupInfo(schema = 0, madeAt = madeAt), canContinueThere = false, canUndo = true)
    }

    /** After a restore on a new phone: carries on backing up to the same file, with the same password. */
    fun continueThere() = scope.launch {
        val uri = source ?: return@launch
        busy.value = true
        keepIn(uri, sourceKey)
    }

    /** Whether Harpy may write to the file that was just restored. */
    fun mayWriteToSource(): Boolean = source?.let { uri -> permission(uri) { app.contentResolver.takePersistableUriPermission(uri, READ_WRITE) } } ?: false

    private fun download() = File(opened, "download")

    private fun restoring(text: String, canLeave: Boolean = true, work: suspend () -> RestoreStep) {
        step.value = RestoreStep.Working(text, canLeave)
        scope.launch {
            step.value = alone {
                try {
                    work()
                } catch (e: UnreadableBackup) {
                    RestoreStep.Failed(e.problem.text)
                } catch (_: IOException) {
                    RestoreStep.Failed(ReadProblem.NO_ROOM.text)
                } catch (_: SQLiteException) {
                    RestoreStep.Failed("Something went wrong, so nothing on this phone was changed. Try again.")
                } catch (_: IllegalStateException) {
                    RestoreStep.Failed("Something went wrong, so nothing on this phone was changed. Try again.")
                }
            }
        }
    }

    /** Unpacks the download, brings its database up to this version, and compares it with this phone. */
    private suspend fun look(): RestoreStep {
        val unpacked = Unpacked(opened)
        unpacked.files.deleteRecursively()
        val info = download().inputStream().use { file ->
            readArchive(unseal(file, sourceKey), unpacked) {
                if (it.schema > app.db.openHelper.writableDatabase.version) throw UnreadableBackup(ReadProblem.TOO_NEW)
                if (opened.usableSpace < it.bytes + LITTLE) throw UnreadableBackup(ReadProblem.NO_ROOM)
            }
        }
        download().delete()
        upgrade(unpacked.database)
        keepKeys(unpacked.database)
        val there = attachments(unpacked.files)
        unpacked.list(there)
        val here = attachments(app.filesDir)
        // Pencil marks are numbered, so two phones can have different marks under the same name.
        val onlyHere = here.count { File(app.filesDir, it).length() != File(unpacked.files, it).length() }
        return RestoreStep.Compare(info, app.db.compareWith(unpacked.database).lines(), here.size, there.size, onlyHere)
    }

    /** Opening a database with Room runs its migrations, so a backup from any older version ends up like today's. */
    private fun upgrade(file: File) = try {
        opening(file) { if (!it.isSound()) throw UnreadableBackup(ReadProblem.DAMAGED) }
    } catch (_: SQLiteException) {
        throw UnreadableBackup(ReadProblem.DAMAGED)
    } catch (_: IllegalStateException) {
        throw UnreadableBackup(ReadProblem.DAMAGED)
    }

    /**
     * Exchanges this phone's records and files for the ones in [new]. The old ones end up in
     * [replaced]. The records change in one go or not at all. Files are added first and only taken
     * away once the records are in, so stopping half way never leaves a record without its file.
     */
    private suspend fun swapIn(new: Unpacked) {
        replaced.deleteRecursively()
        replaced.mkdirs()
        val old = Unpacked(replaced)
        val before = attachments(app.filesDir)
        old.list(before)
        val added = mutableListOf<String>()
        fun live(path: String) = File(app.filesDir, path)
        try {
            attachments(new.files).forEach { path ->
                if (live(path).exists()) live(path).moveTo(File(old.files, path))
                added += path
                File(new.files, path).moveTo(live(path))
            }
            keepKeys(new.database)
            app.sync.restoring { app.db.replaceWith(new.database, keep = old.database) }
        } catch (e: Exception) {
            added.forEach { path ->
                if (live(path).exists()) live(path).moveTo(File(new.files, path))
                File(old.files, path).let { if (it.exists()) it.moveTo(live(path)) }
            }
            forgetReplaced()
            throw e
        }
        (before - new.listed().toSet()).forEach { path -> if (live(path).exists()) live(path).moveTo(File(old.files, path)) }
        change { it.copy(replacedAt = System.currentTimeMillis()) }
        afterRestore()
    }

    /** Everything outside the database that has to follow when all the records have just been swapped for others. */
    private suspend fun afterRestore() {
        val data = app.db.load()
        Reminders.sync(app, data.settings)
        LeaveAlerts.schedule(app, data)
        NextUpWidget.refresh(app)
        app.calendarCopy.afterRestore()
        app.mail.afterRestore()
        app.sync.afterRestore()
    }

    /** Runs [replace], which swaps the records for the website's, in one go with keeping a copy. Like after a restore, it can be undone for a while. */
    internal suspend fun <T> replacing(replace: suspend () -> T): T = alone {
        val hadRecords = hasAnythingToLose()
        replaced.deleteRecursively()
        replaced.mkdirs()
        val old = Unpacked(replaced)
        old.list(attachments(app.filesDir))
        val result = try {
            app.db.withTransaction { app.db.copyTo(old.database); replace() }
        } catch (e: Exception) {
            forgetReplaced()
            throw e
        }
        if (hadRecords) change { it.copy(replacedAt = System.currentTimeMillis()) } else forgetReplaced()
        app.calendarCopy.again()
        result
    }

    private suspend fun hasAnythingToLose(): Boolean {
        val settings = app.db.settings().get() ?: Settings()
        // Every phone is given its own calendar key when Harpy first starts, so that alone is nothing to keep.
        return app.db.openHelper.writableDatabase.countRows().any { (table, rows) -> table != "settings" && rows > 0 } ||
            settings != Settings(calendarKey = settings.calendarKey) || attachments(app.filesDir).isNotEmpty()
    }

    private fun forgetReplaced() {
        replaced.deleteRecursively()
        change { it.copy(replacedAt = 0) }
    }

    private companion object {
        const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        const val KEEP_REPLACED = 30 * 86_400_000L
        const val LITTLE = 20_000_000L
        val STORED = Json { ignoreUnknownKeys = true }
    }
}

/** Which files belong with the database, including those that stayed in filesDir because both sides had them. */
private fun Unpacked.list(paths: List<String>) = File(folder, "files.json").writeText(Json.encodeToString(paths))
private fun Unpacked.listed(): List<String> = Json.decodeFromString(File(folder, "files.json").readText())

private fun File.moveTo(target: File) {
    target.parentFile?.mkdirs()
    if (!renameTo(target)) throw IOException("Couldn't move $name")
}

/** The zip inside a backup, whether or not it has a password. */
internal fun unseal(input: InputStream, key: BackupKey?): InputStream {
    val buffered = BufferedInputStream(input)
    val header = SealedHeader.read(buffered) ?: return buffered
    if (key == null || !header.fits(key)) throw UnreadableBackup(ReadProblem.DAMAGED)
    return header.open(buffered, key)
}
