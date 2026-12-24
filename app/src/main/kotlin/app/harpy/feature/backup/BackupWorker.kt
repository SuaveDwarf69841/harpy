package app.harpy.feature.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.harpy.HarpyApp
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

internal object BackupSchedule {
    const val NAME = "nightly-backup"
    private const val HOUR = 2

    /** Makes sure the nightly backup is scheduled, without moving one that already is. */
    fun sync(context: Context, state: BackupState) = schedule(context, state, ExistingPeriodicWorkPolicy.KEEP)

    /** For when the place or the switch has changed. */
    fun restart(context: Context, state: BackupState) = schedule(context, state, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)

    private fun schedule(context: Context, state: BackupState, policy: ExistingPeriodicWorkPolicy) {
        // Always ready on a phone. Unit tests of other screens start the app without it.
        if (!WorkManager.isInitialized()) return
        val work = WorkManager.getInstance(context)
        if (state.place == null || !state.nightly) {
            work.cancelUniqueWork(NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            // A backup with sheet music in it can be large, so leave mobile data alone.
            .setRequiredNetworkType(if (state.place.onThisPhone) NetworkType.NOT_REQUIRED else NetworkType.UNMETERED)
            .build()
        work.enqueueUniquePeriodicWork(
            NAME, policy,
            PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).setConstraints(constraints).setInitialDelay(untilNight(ZonedDateTime.now())).build(),
        )
    }

    fun untilNight(now: ZonedDateTime): Duration {
        val tonight = now.toLocalDate().atTime(HOUR, 0).atZone(now.zone)
        return Duration.between(now, if (tonight.isAfter(now)) tonight else tonight.plusDays(1))
    }
}

/** Android runs this about once a day, as soon after 2 am as the phone allows. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val problem = (applicationContext as HarpyApp).backups.save(onlyIfChanged = true)
        val worthRetrying = problem == SaveProblem.CANT_OPEN || problem == SaveProblem.CANT_WRITE
        return if (worthRetrying && runAttemptCount < 3) Result.retry() else Result.success()
    }
}
