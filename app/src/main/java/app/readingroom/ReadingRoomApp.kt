package app.readingroom

import android.app.Application
import app.readingroom.ingest.Scheduler
import app.readingroom.net.Http
import app.readingroom.net.NewPipeDownloader
import app.readingroom.update.AppUpdateWorker
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

class ReadingRoomApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NewPipe.init(NewPipeDownloader(Http.client), Localization("en", "US"), ContentCountry("US"))

        val prefs = container.prefs
        // Idempotent: keeps the existing schedule unless the interval changed.
        Scheduler.schedulePeriodic(this, prefs.syncHours.value)
        AppUpdateWorker.schedule(this)
        if (!prefs.firstSyncRequested) { // an empty app is useless, so fill it right away on first run
            prefs.firstSyncRequested = true
            Scheduler.runNow(this)
        }
    }
}
