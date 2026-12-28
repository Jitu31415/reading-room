package app.readingroom

import android.content.Context
import app.readingroom.data.db.AppDatabase
import app.readingroom.data.prefs.AppPrefs
import app.readingroom.data.repo.HistoryRepository
import app.readingroom.data.repo.ReadingRepository
import app.readingroom.data.sources.SourcesRepository
import app.readingroom.ingest.IngestRunner
import app.readingroom.player.PlaybackManager
import app.readingroom.reader.ReaderAllowlist
import app.readingroom.reader.ReaderService
import app.readingroom.youtube.CoursesRepository
import app.readingroom.youtube.NewPipeClient
import app.readingroom.youtube.YoutubeSearchService

/** Hand-wired dependency graph (no DI framework): everything is created once, lazily, per process. */
class AppContainer(val context: Context) {
    val prefs by lazy { AppPrefs(context) }
    val db by lazy { AppDatabase.build(context) }
    val sources by lazy { SourcesRepository(context) }
    val allowlist by lazy { ReaderAllowlist(prefs, sources) }

    val reading by lazy { ReadingRepository(db) }
    val history by lazy { HistoryRepository(db) }

    val newPipe by lazy { NewPipeClient() }
    val ytSearch by lazy { YoutubeSearchService(newPipe, db.searchCache()) }
    val courses by lazy { CoursesRepository(db, newPipe) }

    val reader by lazy { ReaderService(allowlist, prefs) }
    val ingest by lazy { IngestRunner(db, sources, prefs, allowlist) }
    val extractorUpdates by lazy { app.readingroom.update.ExtractorUpdateChecker(prefs) }
    val lanSync by lazy { app.readingroom.lansync.LanSyncRepository(db, sources, prefs) }
    val playback by lazy { PlaybackManager(context, newPipe, prefs) }
    val updater by lazy { app.readingroom.update.AppUpdater(context, prefs, isPlaying = { playback.playing }) }
}
