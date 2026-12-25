package app.readingroom.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.readingroom.ReadingRoomApp
import java.util.concurrent.TimeUnit

/** Twice a day: check, download on unmetered networks, and install if the app is not in use (Android 12+). */
class AppUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as ReadingRoomApp).container
        if (container.prefs.autoUpdate.value) {
            container.updater.checkAndDownloadIfDue(minHours = 6)
            container.updater.install(silent = true)
        }
        return Result.success()
    }

    companion object {
        /** Separate from the sync job, because a finished install ends the process. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<AppUpdateWorker>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("app-update", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
