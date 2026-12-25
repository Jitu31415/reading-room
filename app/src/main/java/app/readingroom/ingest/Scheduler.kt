package app.readingroom.ingest

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.readingroom.ReadingRoomApp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

/** Runs one sync cycle. Partial failures are recorded in the sync log, not retried in a loop. */
class IngestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as ReadingRoomApp).container
        container.ingest.runCycle()
        runCatching { container.extractorUpdates.checkIfDue() } // at most once a day; never fails the sync
        return Result.success()
    }
}

/** The cron job of the web app, as WorkManager jobs. */
object Scheduler {
    private const val PERIODIC = "ingest-periodic"
    private const val NOW = "ingest-now"

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Safe to call on every launch: UPDATE keeps the existing schedule when nothing changed. */
    fun schedulePeriodic(context: Context, hours: Int) {
        val request = PeriodicWorkRequestBuilder<IngestWorker>(hours.coerceAtLeast(1).toLong(), TimeUnit.HOURS)
            .setConstraints(network)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** "Sync now". KEEP: a second tap while one is queued or running does nothing. */
    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<IngestWorker>().setConstraints(network).build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }

    /** True while a manual sync is queued or running. */
    fun syncing(context: Context): Flow<Boolean> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(NOW).map { infos ->
            infos.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        }
}
