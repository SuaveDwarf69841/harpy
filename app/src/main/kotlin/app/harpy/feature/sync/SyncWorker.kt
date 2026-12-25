package app.harpy.feature.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.harpy.HarpyApp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/** Syncing while Harpy is closed, so that a booking added on the website is there in time for its reminder. */
internal object SyncSchedule {
    const val HOURLY = "sync"
    const val SOON = "sync-soon"

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun sync(context: Context, on: Boolean) {
        // Always ready on a phone. Unit tests of other screens start the app without it.
        if (!WorkManager.isInitialized()) return
        val work = WorkManager.getInstance(context)
        if (on) work.enqueueUniquePeriodicWork(HOURLY, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS).setConstraints(online).build())
        else listOf(HOURLY, SOON).forEach(work::cancelUniqueWork)
    }

    /** For changes that were made just before Harpy was closed. */
    fun soon(context: Context) {
        if (!WorkManager.isInitialized()) return
        WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online).build())
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as HarpyApp).sync
        // Harpy may have been started just for this.
        sync.state.first { it.ready }
        sync.now().join()
        val trouble = sync.state.value.trouble
        return if (trouble != null && !trouble.stops && runAttemptCount < 3) Result.retry() else Result.success()
    }
}
