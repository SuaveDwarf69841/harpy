package app.harpy.feature.sync

import android.util.Log
import androidx.room.withTransaction
import app.harpy.HarpyApp
import app.harpy.data.BookingType
import app.harpy.data.DeletedRecord
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.Settings
import app.harpy.data.TypeChoice
import app.harpy.data.categoryName
import app.harpy.data.genreName
import app.harpy.domain.FinancialYear
import app.harpy.feature.backup.EASILY_REPLACED
import app.harpy.feature.backup.tables
import app.harpy.feature.email.LockedFile
import app.harpy.feature.email.MailLock
import app.harpy.feature.email.Web
import app.harpy.feature.reminders.LeaveAlerts
import app.harpy.feature.reminders.Reminders
import app.harpy.feature.tax.watchingLockedYears
import app.harpy.feature.undo.alreadyBack
import app.harpy.feature.undo.deletingAmongChanges
import app.harpy.feature.undo.forgetDeleted
import app.harpy.feature.widget.NextUpWidget
import app.harpy.platform.SheetFiles
import app.harpy.platform.online
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Something that only the harpist can decide. Until then nothing is synced. */
enum class SyncQuestion(val title: String, val text: String) {
    BOTH(
        "Which records are right?",
        "This phone and the website already have some of the same records, but they aren't connected to each other yet. Choose the newer ones. If you've just restored a backup on a new phone, that's usually the website's.",
    ),
    RESTORED("You restored a backup", "The website still has the records from before. Choose which ones to keep on both."),
    WEBSITE_EMPTIED("Most records are gone from the website", "Harpy hasn't deleted them from this phone. Choose which records to keep on both."),
    PHONE_EMPTIED("Most records are gone from this phone", "Harpy hasn't deleted them from the website. Choose which records to keep on both."),
}

/** Whose records to keep on both. */
enum class Keep { PHONE, WEBSITE }

/** Everything the screens need to know about syncing. */
data class SyncState(
    /** False only until the phone has looked whether syncing is on. */
    val ready: Boolean = false,
    /** The website's address, or null while syncing is off. */
    val host: String? = null,
    val busy: Boolean = false,
    val trouble: SyncTrouble? = null,
    val question: SyncQuestion? = null,
    /** When this phone and the website last agreed, in milliseconds. 0 for never. */
    val syncedAt: Long = 0,
    /** Photos and PDFs that haven't been copied yet, either way. */
    val filesLeft: Int = 0,
    /** Something from the website changed the figures of this locked year. */
    val lockedYear: FinancialYear? = null,
) {
    val on: Boolean get() = host != null
}

/** Whoever has the [code] can read everything, so it is kept like a password. */
@Serializable
internal data class SyncLogin(val host: String, val code: String) {
    override fun toString() = "SyncLogin($host)"
}

private class Asks(val question: SyncQuestion) : Exception()

/** What a round leaves to send, once the phone's records and the server's have been put together. */
private class Outcome(val unsent: List<Pair<String, Record?>>, val files: Set<String>)

/**
 * Keeps this phone and the website in step. Off until the harpist connects them.
 *
 * One round reads what changed elsewhere, puts it together with what changed here, and sends the
 * rest. The server only takes changes from a device that has read everything, so if the website got
 * in first the round starts again. The records on this phone change in one go or not at all, and
 * stopping at any moment is safe: the next round finds out how far this one got.
 */
class Sync(private val app: HarpyApp, lock: MailLock, private val web: Web = Web()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loginFile = LockedFile(File(syncFolder(app), "login"), SyncLogin.serializer(), lock)
    private val store by lazy { SyncStore(app) }
    private val current = MutableStateFlow(SyncState())
    val state: StateFlow<SyncState> = current.asStateFlow()

    /** The code to connect another device with. */
    val code: String? get() = login?.let { showCode(it.code) }

    @Volatile private var login: SyncLogin? = null
    @Volatile private var server: SyncServer? = null
    @Volatile private var keys: SyncKeys? = null

    /** Something here may have changed since the last round. Always so after a start. */
    @Volatile private var changed = true
    private val open = MutableStateFlow(false)
    private val nudge = Channel<Unit>(Channel.CONFLATED)
    private var watching: Job? = null

    /** One round at a time. */
    private val turn = Mutex()

    /** Files that the last round needed, and when some were last looked for in vain. */
    private var files = emptySet<String>()
    private var missedAt = 0L

    /** Files that this phone can't read. They aren't tried again until Harpy is next opened. */
    private val damaged = mutableSetOf<String>()

    /** Called when the app starts. */
    suspend fun start() {
        val saved = withContext(Dispatchers.IO) { loginFile.read() }
        if (saved != null) use(saved)
        current.update { it.copy(ready = true) }
        SyncSchedule.sync(app, saved != null)
        if (saved != null) watch()
    }

    private fun use(login: SyncLogin) {
        val made = SyncKeys(login.code)
        this.login = login
        keys = made
        server = SyncServer(web, login.host, made)
        current.update {
            SyncState(
                ready = it.ready, host = login.host, syncedAt = store[SyncStore.SYNCED_AT]?.toLong() ?: 0,
                question = store[SyncStore.QUESTION]?.let { name -> SyncQuestion.entries.firstOrNull { q -> q.name == name } },
                lockedYear = store[SyncStore.LOCKED_YEAR]?.let { year -> FinancialYear(year.toInt()) },
            )
        }
    }

    /** Notices changes, and while Harpy is open also looks for new ones on the website. */
    private fun watch() {
        watching?.cancel()
        watching = scope.launch {
            launch {
                val tables = app.db.openHelper.writableDatabase.tables() - NOT_SYNCED
                app.db.invalidationTracker.createFlow(*tables.toTypedArray()).conflate().collect { changed = true; nudge.trySend(Unit) }
            }
            // After a failed try the next one can be minutes away, but not once the signal is back.
            launch { app.online().collect { if (it && current.value.trouble == SyncTrouble.OFFLINE) nudge.trySend(Unit) } }
            open.collectLatest { isOpen ->
                var wait = LOOK_EVERY
                while (isOpen) {
                    now().join()
                    wait = if (current.value.trouble == null) LOOK_EVERY else minOf(wait * 2, LOOK_AT_LEAST_EVERY)
                    // Several changes in a row are sent once.
                    withTimeoutOrNull(wait) { nudge.receive() }?.let { delay(SETTLE) }
                }
            }
        }
    }

    /** Harpy came to the front. */
    fun opened() { open.value = true }

    /** Harpy was left. What isn't sent yet goes now, or when there is a connection. */
    fun left() {
        open.value = false
        if (!current.value.on || !changed && current.value.filesLeft == 0) return
        SyncSchedule.soon(app)
        now()
    }

    // Connecting

    /** Connects to the website at [host] with [code]. Returns what went wrong, or null. */
    suspend fun connect(host: String, code: String): SyncTrouble? = withContext(Dispatchers.IO) {
        val login = SyncLogin(host, code)
        val keys = SyncKeys(code)
        val server = SyncServer(web, host, keys)
        try {
            server.checkAddress()
            // Nothing is started from here, so a code with a slip in it can't open a second, empty copy.
            server.pull(Long.MAX_VALUE shr 11)
        } catch (e: SyncFailed) {
            return@withContext if (e.trouble == SyncTrouble.GONE) SyncTrouble.CODE else e.trouble
        }
        turn.withLock {
            // Connecting again to the same records carries on from where it stopped.
            if (store[SyncStore.BUSINESS] != keys.business) store.clear()
            store[SyncStore.BUSINESS] = keys.business
            try { loginFile.write(login) } catch (_: IOException) { return@withContext SyncTrouble.BROKEN }
            changed = true
            use(login)
        }
        SyncSchedule.sync(app, true)
        watch()
        now()
        null
    }

    /** Stops syncing on this phone, which keeps its records. With [everywhere] the online copy goes too. Returns what went wrong, or null. */
    suspend fun disconnect(everywhere: Boolean): SyncTrouble? = withContext(Dispatchers.IO) {
        turn.withLock {
            if (everywhere) try { server?.close() } catch (e: SyncFailed) { if (e.trouble != SyncTrouble.GONE) return@withContext e.trouble }
            if (everywhere) store.clear()
            loginFile.delete()
            watching?.cancel()
            login = null
            keys = null
            server = null
            files = emptySet()
            current.value = SyncState(ready = true)
        }
        SyncSchedule.sync(app, false)
        null
    }

    /**
     * [swap] exchanges all the records for others, and then the harpist has to say which ones the website should have.
     * That is written down first, because a round may be under way and would take the swap for the harpist's own changes.
     */
    suspend fun <T> restoring(swap: suspend () -> T): T = withContext(Dispatchers.IO) {
        val before = store[SyncStore.QUESTION]
        askAboutRestore()
        try { swap() } catch (e: Exception) {
            askLater(SyncQuestion.entries.firstOrNull { it.name == before })
            throw e
        }
    }

    /** Asks again once any round is over, because one that began with the harpist's answer ends by taking the question away. */
    suspend fun afterRestore() = withContext(Dispatchers.IO) { turn.withLock { askAboutRestore() } }

    private fun askAboutRestore() { if (store[SyncStore.JOINED] != null) askLater(SyncQuestion.RESTORED) }

    /** While syncing is off, a question waits until this phone is connected to the same records again. */
    private fun askLater(question: SyncQuestion?) = if (login != null) ask(question) else store[SyncStore.QUESTION] = question?.name

    /** For tests, which don't wait for the database to say that something changed, or for a minute to pass. */
    internal fun markChanged() { changed = true }
    internal fun lookForFilesAgain() { missedAt = 0 }

    private fun ask(question: SyncQuestion?) {
        store[SyncStore.QUESTION] = question?.name
        current.update { it.copy(question = question) }
    }

    fun answer(keep: Keep): Job = scope.launch { turn.withLock { attempt(keep) } }

    fun lockedYearSeen() = scope.launch {
        store[SyncStore.LOCKED_YEAR] = null
        current.update { it.copy(lockedYear = null) }
    }

    // Syncing

    /** Does a round, or several if there is a lot to copy. */
    fun now(): Job = scope.launch { turn.withLock { if (current.value.question == null && current.value.trouble?.stops != true) attempt(null) } }

    /** Tries again after something that wouldn't have got better by itself. */
    fun again(): Job = scope.launch { turn.withLock { if (current.value.question == null) attempt(null) } }

    private suspend fun attempt(keep: Keep?) {
        val server = server ?: return
        current.update { it.copy(busy = true) }
        val trouble = try {
            round(server, keep)
            val now = System.currentTimeMillis()
            if (keep != null) ask(null)
            store[SyncStore.SYNCED_AT] = "$now"
            current.update { it.copy(syncedAt = now) }
            copyFiles(server)
        } catch (e: Asks) {
            ask(e.question)
            null
        } catch (e: SyncFailed) {
            changed = true
            e.trouble
        } catch (e: RuntimeException) {
            // The database refused, or the website sent something that makes no sense. Nothing was changed.
            changed = true
            Log.w("Harpy", "Could not sync", e)
            SyncTrouble.BROKEN
        }
        current.update { if (login == null) it else it.copy(busy = false, trouble = trouble) }
    }

    private suspend fun round(server: SyncServer, keep: Keep?) {
        val keys = checkNotNull(keys)
        finishLast()
        var choice = keep
        repeat(MOST_TRIES) {
            val before = store[SyncStore.SEQ]?.toLong() ?: 0
            // To choose between two sets of records, all of the website's are needed.
            var seq = if (choice == null) before else 0
            val incoming = LinkedHashMap<String, Record?>()
            do {
                val page = server.pull(seq)
                if (page.seq < seq) {
                    store.forgetAgreed()
                    changed = true
                    incoming.clear()
                    seq = 0
                    continue
                }
                for ((id, sealed) in page.records) {
                    try { incoming[id] = sealed?.let { keys.openRecord(id, it) } } catch (e: Unreadable) { Log.w("Harpy", "A record from the website can't be read", e) }
                }
                seq = page.seq
            } while (page.more || seq == 0L && page.seq > 0)

            if (incoming.isEmpty() && !changed && choice == null) {
                if (seq != before) store[SyncStore.SEQ] = "$seq"
                return
            }
            if (incoming.isNotEmpty()) missedAt = 0
            // Before the records are read, so that a change made from here on starts another round.
            changed = false
            val outcome = putTogether(incoming, seq, choice, keys)
            files = outcome.files
            // This phone now has them, and what it had before is kept for undoing. Doing it twice would lose that.
            if (choice == Keep.WEBSITE) { choice = null; ask(null) }
            // A few photos go first, so that the website has them by the time it hears of them. A whole library can follow later.
            if (filesToSend().size <= FEW) sendFiles(server, System.currentTimeMillis() + TURN)
            if (outcome.unsent.isEmpty()) return
            try {
                store.sent(outcome.unsent, server.push(seq, outcome.unsent))
                return
            } catch (_: Behind) {
                changed = true
            }
        }
        // Someone is typing very fast on the website.
        throw SyncFailed(SyncTrouble.SERVER)
    }

    /** If the phone stopped half way through saving, finds out whether the records were saved. */
    private suspend fun finishLast() {
        val token = store.stagedToken ?: return
        val saved = app.db.withTransaction { app.db.openHelper.writableDatabase.query("PRAGMA application_id").use { it.moveToFirst(); it.getInt(0) } }
        if (saved == token) store.finish() else store.forgetStaged()
    }

    /** Merges what came in, saves it here, and works out what to send. */
    private suspend fun putTogether(incoming: Map<String, Record?>, seq: Long, keep: Keep?, keys: SyncKeys): Outcome {
        var saved = false
        var lockedYears = emptyList<FinancialYear>()
        var dropped = emptySet<String>()
        var cameBack = emptyList<DeletedRecord>()
        suspend fun work(): Outcome = app.db.withTransaction {
            if (keep == null && store[SyncStore.QUESTION] == SyncQuestion.RESTORED.name) throw Asks(SyncQuestion.RESTORED)
            val live = app.db.openHelper.writableDatabase
            val shape = live.shape()
            val columns = shape.tables.mapValues { it.value.columns.keys }
            val then = store[SyncStore.COLUMNS]?.let { Json.decodeFromString<Map<String, Set<String>>>(it) }.orEmpty()
            val kept = store.records()
            val runs = store.runs()
            val gone = store.gone()
            val seen = live.read(shape, kept, runs, then, gone, keys::idFor)
            val merge = Merge(shape)
            val first = store[SyncStore.JOINED] == null
            if (keep == null && first && looksTheSame(shape, seen.local.values, incoming.values.filterNotNull())) throw Asks(SyncQuestion.BOTH)

            val agreed = if (keep == null) kept.filterValues { it.base != null }.mapValues { it.value.base!! } else emptyMap()
            val merged = when (keep) {
                null -> if (incoming.isEmpty() && kept.values.none { it.away }) Merged(seen.local.toMutableMap(), emptySet()) else merge.merge(agreed, seen.local, incoming)
                // What is away may still have to wait.
                Keep.PHONE -> merge.merge(emptyMap(), seen.local, emptyMap())
                Keep.WEBSITE -> merge.merge(emptyMap(), emptyMap(), incoming).also { theirs ->
                    // The website may have none yet, and Harpy always needs its settings.
                    for ((uid, record) in seen.local) if (record.t in STARTS && uid !in theirs.target) theirs.target[uid] = record
                }
            }
            val target = merged.target
            val base = agreed.toMutableMap()
            for ((uid, record) in incoming) if (record != null) base[uid] = record else base -= uid

            val changes = changes(shape, seen, target)
            if (keep == null) {
                fun Map<String, Record>.own() = values.count { shape.tables[it.t]?.key == null && it.t !in EASILY_REPLACED }
                if (tooMany(changes.gone.own(), of = seen.rows.own())) throw Asks(SyncQuestion.WEBSITE_EMPTIED)
                if (tooMany(base.filterKeys { it !in target && it !in merged.unplaced }.own(), of = base.own())) throw Asks(SyncQuestion.PHONE_EMPTIED)
            }

            var written = Written(emptyMap(), seen.runs)
            // The numbers of rows that were deleted here. A record that comes back takes its own again.
            val before = if (keep == null) gone.mapValues { it.value.id } + kept.filter { (uid, its) -> its.id != null && uid !in seen.ids }.mapValues { it.value.id!! } else emptyMap()
            if (!changes.none) {
                saved = true
                // What the harpist gave up for the website's records can be brought back, and then needs its files.
                if (keep == null) dropped = seen.rows.values.files() - target.values.files()
                app.db.watchingLockedYears({
                    if (changes.gone.isEmpty() || keep != null) written = live.write(shape, seen, changes, target, before)
                    else deletingAmongChanges(load().nameOf(changes.gone.map { (uid, record) -> record to (seen.ids[uid] ?: 0) }), dropped.toList().also { dropped = emptySet() }) {
                        written = live.write(shape, seen, changes, target, before)
                    }
                }) { lockedYears = it }
                if (changes.new.keys.any { it in before }) cameBack = app.db.alreadyBack()
                check(live.query("PRAGMA foreign_key_check").use { it.count == 0 }) { "Synced records don't match up" }
            }

            val away = merged.unplaced + target.keys.filter { it !in seen.rows && it !in changes.new }
            val now = (target.keys + base.keys).associateWith { uid ->
                Kept((target[uid] ?: base.getValue(uid)).t, written.ids[uid] ?: seen.ids[uid] ?: before[uid], base[uid], uid in away)
            }
            val remember = now.filter { (uid, its) -> kept[uid] != its } + (kept.keys - now.keys).associateWith { null }
            val newRuns = written.runs.filter { (uid, id) -> runs[uid] != id }
            val facts = mapOf(SyncStore.SEQ to "$seq", SyncStore.JOINED to "1", SyncStore.COLUMNS to Json.encodeToString(columns)) +
                if (keep == null) (kept - now.keys).mapNotNull { (uid, its) -> its.id?.let { SyncStore.wasRow(uid, SyncStore.Row(its.t, it)) } } else emptyList()
            if (saved) {
                val token = Random.nextInt(1, Int.MAX_VALUE)
                store.stage(token, remember, newRuns, facts)
                live.execSQL("PRAGMA application_id = $token")
            } else {
                store.keep(remember, newRuns, facts)
            }
            Outcome(
                unsent = target.filter { (uid, record) -> uid !in away && base[uid]?.let { merge.same(it, record) } != true }.toList() + base.keys.filter { it !in target && it !in away }.map { it to null },
                files = target.values.files(),
            )
        }
        val outcome = if (keep == Keep.WEBSITE) app.backups.replacing(::work) else work()
        if (saved) {
            store.finish()
            dropped.forEach { File(app.filesDir, it).delete() }
            if (cameBack.isNotEmpty()) app.db.forgetDeleted(app, cameBack)
            lockedYears.firstOrNull()?.let { year ->
                store[SyncStore.LOCKED_YEAR] = "${year.endYear}"
                current.update { it.copy(lockedYear = year) }
            }
            val settings = app.db.settings().get() ?: Settings()
            Reminders.sync(app, settings)
            LeaveAlerts.schedule(app, app.db.load())
            NextUpWidget.refresh(app)
        }
        return outcome
    }

    /** This much doesn't go by itself. An app that lost its database would otherwise take the other copy with it. */
    private fun tooMany(gone: Int, of: Int) = gone > FEW_RECORDS && gone > of / 2 || gone == of && gone > A_START

    /**
     * Whether the phone and the website started from the same records, such as after a restore on a
     * new phone. Joining them would then give two of everything. Records that were made separately are simply added together.
     */
    private fun looksTheSame(shape: Shape, here: Collection<Record>, there: Collection<Record>): Boolean {
        fun Record.words(): Any? {
            val its = shape.tables[t] ?: return null
            // The same type of booking or genre may well be added in both places.
            if (its.key != null || t in EASILY_REPLACED || t in SHOWN_ONCE) return null
            return t to its.columns.filterKeys { it !in its.links && "$t.$it" != GROUPS }.map { (column, start) -> r[column] ?: start }
        }
        val theirs = there.mapNotNull { it.words() }
        val ours = here.mapNotNullTo(HashSet()) { it.words() }
        return theirs.isNotEmpty() && theirs.count { it in ours } * 5 >= theirs.size
    }

    // Files. Each is sent in parts, and never changes once it has its name.

    private fun file(path: String) = File(app.filesDir, path)
    private fun filesToSend(): List<String> = (files - store.files() - damaged).filter { file(it).exists() && SyncServer.partsOf(file(it).length()) <= SyncServer.MOST_PARTS }
    private fun filesToFetch(): List<String> = files.filter { !file(it).exists() }

    /** Copies files both ways for a while, then lets another round go first. Returns what went wrong, or null. */
    private suspend fun copyFiles(server: SyncServer): SyncTrouble? {
        val until = System.currentTimeMillis() + TURN
        val trouble = try {
            sendFiles(server, until)
            if (System.currentTimeMillis() - missedAt > LOOK_AGAIN) fetchFiles(server, until)
            null
        } catch (e: SyncFailed) {
            e.trouble
        }
        val left = filesToSend().size + if (missedAt == 0L) filesToFetch().size else 0
        current.update { it.copy(filesLeft = left) }
        if (left > 0 && trouble == null) nudge.trySend(Unit)
        return trouble
    }

    private fun sendFiles(server: SyncServer, until: Long) {
        val waiting = filesToSend().ifEmpty { return }
        val there = server.files()
        for (path in waiting) {
            if (System.currentTimeMillis() > until) return
            val id = checkNotNull(keys).idFor("file|$path")
            try {
                if (id !in there) send(server, id, file(path))
            } catch (e: IOException) {
                Log.w("Harpy", "A file can't be read", e)
                damaged += path
                continue
            }
            store.addFile(path)
        }
    }

    private fun send(server: SyncServer, id: String, file: File) = RandomAccessFile(file, "r").use { from ->
        val of = SyncServer.partsOf(from.length())
        for (part in 0 until of) {
            val data = ByteArray(minOf(SyncServer.PART.toLong(), from.length() - from.filePointer).toInt())
            from.readFully(data)
            server.putPart(id, part, of, data)
        }
    }

    private suspend fun fetchFiles(server: SyncServer, until: Long) {
        missedAt = 0
        val wanted = filesToFetch().ifEmpty { return }
        val there = server.files()
        val coming = File(syncFolder(app), "coming")
        for (path in wanted) {
            val id = checkNotNull(keys).idFor("file|$path")
            // Whichever device has it hasn't sent it yet.
            val bytes = there[id]
            if (bytes == null) { missedAt = System.currentTimeMillis(); continue }
            if (System.currentTimeMillis() > until) { missedAt = 0; return }
            try {
                val of = SyncServer.partsOfSealed(bytes)
                coming.outputStream().use { out -> for (part in 0 until of) out.write(server.getPart(id, part, of)) }
                val target = file(path)
                target.parentFile?.mkdirs()
                if (!coming.renameTo(target)) throw IOException("Couldn't move a file")
            } catch (e: Unreadable) {
                Log.w("Harpy", "A file from the website can't be read", e)
                missedAt = System.currentTimeMillis()
                continue
            } catch (e: IOException) {
                Log.w("Harpy", "A file from the website can't be saved", e)
                missedAt = System.currentTimeMillis()
                return
            } finally {
                coming.delete()
            }
            store.addFile(path)
            if (path.startsWith("sheets/")) countPages(target = file(path))
        }
    }

    /** The website doesn't count the pages of a PDF. */
    private suspend fun countPages(target: File) {
        val pages = try { if (SheetFiles.isPdf(target.name)) SheetFiles.openPdf(target).use { it.pageCount } else 1 } catch (_: IOException) { return } catch (_: SecurityException) { return }
        app.db.music().setPages(target.name, pages)
    }

    private companion object {
        /** One of these that is there twice shows once. */
        val SHOWN_ONCE = setOf("own_booking_types", "own_genres")
        const val LOOK_EVERY = 20_000L
        const val LOOK_AT_LEAST_EVERY = 5 * 60_000L
        const val SETTLE = 1_500L
        /** How long files may keep the records waiting. */
        const val TURN = 15_000L
        const val FEW = 5
        /** How soon to look again for a file that nobody had sent. */
        const val LOOK_AGAIN = 5 * 60_000L
        const val MOST_TRIES = 8
        const val FEW_RECORDS = 20
        const val A_START = 3
    }
}

/** Names what the website deleted, for the list of things that can be put back. */
private fun HarpyData.nameOf(gone: List<Pair<Record, Long>>): String {
    fun name(record: Record, id: Long): String? = when (record.t) {
        "clients" -> "Client, ${record["name"]}"
        "students" -> "Student, ${record["name"]}"
        "bookings" -> bookings.firstOrNull { it.id == id }?.let { titleOf(it) }
        "invoices" -> invoices.firstOrNull { it.id == id }?.let { "${it.kind.label} ${it.number}, ${client(it.clientId)?.name.orEmpty()}" }
        "contracts" -> contracts.firstOrNull { it.id == id }?.let { "Contract, ${client(it.clientId)?.name.orEmpty()}" }
        "songs" -> "Song, ${record["title"]}"
        "equipment" -> "Equipment, ${record["name"]}"
        "expenses" -> expenses.firstOrNull { it.id == id }?.let { "Expense, ${it.supplier.ifBlank { it.categoryName }}" }
        "trips" -> "Trip, ${record["purpose"]}"
        "payments" -> "Payment"
        "other_income" -> "Other income"
        "home_hours" -> "Hours at home"
        "time_off" -> "Time off"
        "own_booking_types" -> "Gig type, ${TypeChoice(BookingType.OTHER, record["name"].orEmpty()).name}"
        "own_genres" -> "Genre, ${genreName(record["name"].orEmpty())}"
        "packages" -> "Package, ${record["name"]}"
        "lesson_notes" -> "Lesson notes"
        "care_jobs" -> "Harp reminder, ${record["title"]}"
        "care_entries" -> "Harp care"
        "set_list_items" -> "From a set list, ${record["title"]}"
        "sheets" -> "Sheet music"
        "gigs" -> "Gig plan"
        "gig_tasks" -> "To do, ${record["title"]}"
        "musicians" -> "Musician, ${record["name"]}"
        "gig_gear", "musician_gear" -> "Sound gear, ${record["item"]}"
        "demos" -> "Demo, ${record["title"]}"
        "gig_counts" -> "Gig numbers"
        else -> null
    }
    val order = listOf("clients", "students", "bookings", "invoices", "contracts", "songs", "equipment", "expenses", "trips", "gigs", "musicians", "demos")
    val names = gone.sortedBy { (record, _) -> order.indexOf(record.t).let { if (it < 0) order.size else it } }.mapNotNull { (record, id) -> name(record, id) }
    return "${names.firstOrNull() ?: "Changes"}${if (names.size > 1) " and ${names.size - 1} more" else ""}, on the website"
}
