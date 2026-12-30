package app.harpy.feature.gigs

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.harpy.HarpyApp
import app.harpy.data.CountSource
import app.harpy.data.Gig
import app.harpy.data.GigCount
import app.harpy.data.HarpyDb
import app.harpy.domain.isActive
import app.harpy.feature.email.LockedFile
import app.harpy.feature.email.MailLock
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** The harpist's keys to Humanitix and Instagram. [renewed] is when Instagram's was last made to last longer. */
@Serializable
data class GigKeys(val humanitix: String = "", val instagram: String = "", val instagramName: String = "", val renewed: Long = 0) {
    // Never let a key reach a log or an error report.
    override fun toString() = "GigKeys"
}

/** What the screens need to know. [checked] is when the numbers were last read, in milliseconds. */
data class GigLinksState(
    val ready: Boolean = false,
    val humanitix: Boolean = false,
    /** The Instagram account that is connected. */
    val instagram: String? = null,
    val checking: Boolean = false,
    val checked: Long = 0,
    val trouble: Map<CountSource, OnlineTrouble> = emptyMap(),
) {
    fun has(source: CountSource): Boolean = when (source) {
        CountSource.HUMANITIX -> humanitix
        CountSource.INSTAGRAM -> instagram != null
        CountSource.FACEBOOK -> false
    }
}

/**
 * Keeps the ticket sales and Instagram numbers of coming gigs up to date, once the harpist has given
 * Harpy a key. The keys are encrypted by the Android Keystore, and are never in a backup or synced.
 */
class GigLinks(
    private val app: Context,
    lock: MailLock,
    private val records: () -> HarpyDb,
    private val humanitix: Humanitix = Humanitix(),
    private val instagram: Instagram = Instagram(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val file = LockedFile(File(app.noBackupFilesDir, "gigs/keys").apply { parentFile!!.mkdirs() }, GigKeys.serializer(), lock)
    private val working = Mutex()
    private var keys = GigKeys()
    private val current = MutableStateFlow(GigLinksState())
    val state: StateFlow<GigLinksState> = current.asStateFlow()

    suspend fun start() = working.withLock {
        keys = withContext(Dispatchers.IO) { file.read() } ?: GigKeys()
        show()
    }

    private fun show() {
        current.update { it.copy(ready = true, humanitix = keys.humanitix.isNotEmpty(), instagram = keys.instagramName.ifEmpty { null }) }
        schedule(keys.humanitix.isNotEmpty() || keys.instagram.isNotEmpty())
    }

    /** Null when it worked. The key is tried first, and only kept if it does. */
    suspend fun connect(source: CountSource, key: String): OnlineTrouble? = working.withLock {
        // One copied from a web page can bring spaces or a line break with it.
        val given = key.filterNot { it.isWhitespace() }
        attempt {
            keep(
                when (source) {
                    CountSource.HUMANITIX -> { humanitix.events(given); keys.copy(humanitix = given) }
                    CountSource.INSTAGRAM -> keys.copy(instagram = given, instagramName = instagram.account(given), renewed = now())
                    CountSource.FACEBOOK -> keys
                },
            )
        }.exceptionOrNull().also { if (it == null) current.update { state -> state.copy(trouble = state.trouble - source) } } as OnlineTrouble?
    }

    /** Forgets the key. The numbers that were read with it stay. */
    suspend fun disconnect(source: CountSource) = working.withLock {
        val left = when (source) {
            CountSource.HUMANITIX -> keys.copy(humanitix = "")
            CountSource.INSTAGRAM -> keys.copy(instagram = "", instagramName = "", renewed = 0)
            CountSource.FACEBOOK -> keys
        }
        // Deleted first, so that a key the harpist took back is gone even if writing the other one fails.
        withContext(Dispatchers.IO) { file.delete() }
        keys = left
        if (left != GigKeys()) attempt { keep(left) }
        current.update { it.copy(trouble = it.trouble - source) }
        show()
    }

    /** Writes the keys down before they are used, or throws [OnlineTrouble]. */
    private fun keep(changed: GigKeys) {
        try { file.write(changed) } catch (e: IOException) { throw OnlineTrouble(OnlineProblem.NOT_KEPT, cause = e) }
        keys = changed
        show()
    }

    /** The harpist's events on Humanitix, to choose the gig from. */
    suspend fun events(): Result<List<TicketedEvent>> = attempt { humanitix.events(keys.humanitix) }

    /** The harpist's posts on Instagram, to choose the one about the gig from. */
    suspend fun posts(): Result<List<InstagramPost>> = attempt { instagram.posts(keys.instagram) }

    private suspend fun <T> attempt(work: () -> T): Result<T> = withContext(Dispatchers.IO) { try { Result.success(work()) } catch (e: OnlineTrouble) { Result.failure(e) } }

    /** Reads today's numbers for the gigs coming up, and for the gig [open] on the screen whenever it was. */
    suspend fun check(open: Long? = null) {
        if (!current.value.ready || keys == GigKeys()) return
        working.withLock {
            current.update { it.copy(checking = true) }
            try {
                val today = Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
                val data = records().load()
                val gigs = data.gigs.filter { gig -> gig.id == open || data.booking(gig.bookingId)?.let { it.isActive && it.date >= today - DAYS_AFTER } == true }
                val trouble = listOfNotNull(
                    if (keys.humanitix.isEmpty()) null else checkHumanitix(gigs, today)?.let { CountSource.HUMANITIX to it },
                    if (keys.instagram.isEmpty()) null else checkInstagram(gigs, today)?.let { CountSource.INSTAGRAM to it },
                ).toMap()
                current.update { it.copy(checked = now(), trouble = trouble) }
            } finally {
                current.update { it.copy(checking = false) }
            }
        }
    }

    private suspend fun checkHumanitix(gigs: List<Gig>, today: Long): OnlineTrouble? {
        var trouble: OnlineTrouble? = null
        gigs.filter { it.humanitixEvent.isNotEmpty() }.forEach { gig ->
            val sales = attempt { humanitix.sales(keys.humanitix, gig.humanitixEvent) }.getOrElse {
                trouble = it as OnlineTrouble
                // One event that was taken down says nothing about the others. Anything else would go wrong for them too.
                if (it.problem == OnlineProblem.GONE) return@forEach else return it
            }
            save(gig, CountSource.HUMANITIX, today) { it.copy(sold = sales.sold, takenCents = sales.takenCents, checkedIn = sales.checkedIn) }
        }
        return trouble
    }

    private suspend fun checkInstagram(gigs: List<Gig>, today: Long): OnlineTrouble? {
        if (now() - keys.renewed > RENEW_AFTER) attempt { keep(keys.copy(instagram = instagram.renew(keys.instagram), renewed = now())) }
        val wanted = gigs.mapNotNull { gig -> postName(gig.instagramLink)?.let { gig to it } }
        if (wanted.isEmpty()) return null
        val posts = posts().getOrElse { return it as OnlineTrouble }
        var trouble: OnlineTrouble? = null
        wanted.forEach { (gig, name) ->
            val post = posts.firstOrNull { postName(it.link) == name }
            if (post == null) { trouble = OnlineTrouble(OnlineProblem.GONE); return@forEach }
            // The likes are worth having even when Instagram won't say who has seen it.
            val seen = attempt { instagram.seen(keys.instagram, post.id) }.getOrElse { trouble = it as OnlineTrouble; Seen(null, null) }
            save(gig, CountSource.INSTAGRAM, today) {
                it.copy(likes = post.likes ?: it.likes, comments = post.comments ?: it.comments, reach = seen.reach ?: it.reach, shares = seen.shares ?: it.shares)
            }
        }
        return trouble
    }

    /** Changes one day's numbers, and leaves the records alone if they are the same as before or the gig has gone. */
    private suspend fun save(gig: Gig, source: CountSource, today: Long, change: (GigCount) -> GigCount) = records().run {
        withTransaction {
            if (gigs().all().none { it.id == gig.id }) return@withTransaction
            val before = gigs().counts().firstOrNull { it.gigId == gig.id && it.source == source && it.day == today }
            val after = change(before ?: GigCount(gig.id, source, today))
            if (after != before && !after.isEmpty) gigs().save(after)
        }
    }

    /** Twice a day while Harpy is closed, so that there is a number for each day to see the gig growing by. */
    private fun schedule(on: Boolean) {
        // Always ready on a phone. Unit tests of other screens start the app without it.
        if (!WorkManager.isInitialized()) return
        val work = WorkManager.getInstance(app)
        val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        if (on) work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<GigCountsWorker>(12, TimeUnit.HOURS).setConstraints(online).build())
        else work.cancelUniqueWork(WORK)
    }

    companion object {
        const val WORK = "gig-counts"
        /** People check in on the night, and refunds come after it. */
        private const val DAYS_AFTER = 7
        /** Instagram's keys last 60 days. */
        private val RENEW_AFTER = TimeUnit.DAYS.toMillis(7)
        /** Opening the screen again within this many milliseconds doesn't ask again. */
        val FRESH = TimeUnit.MINUTES.toMillis(15)
    }
}

class GigCountsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val links = (applicationContext as HarpyApp).gigLinks
        // Harpy may have been started just for this.
        if (!links.state.value.ready) links.start()
        links.check()
        return if (links.state.value.trouble.values.any { it.problem == OnlineProblem.OFFLINE || it.problem == OnlineProblem.BUSY } && runAttemptCount < 3) Result.retry() else Result.success()
    }
}
