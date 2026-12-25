package app.readingroom.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import app.readingroom.ReadingRoomApp

/** Android reports here how an install started by [AppUpdater] went. Not exported. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as ReadingRoomApp).container.updater
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit // Android restarts the app with the new version
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val prompt = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (prompt != null && !intent.getBooleanExtra(EXTRA_SILENT, false)) {
                    context.startActivity(prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                updater.installNotFinished(null) // still offered if the prompt is dismissed
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> updater.installNotFinished(null)
            else -> updater.installNotFinished(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android refused it")
        }
    }

    companion object {
        const val EXTRA_SILENT = "silent"
    }
}
