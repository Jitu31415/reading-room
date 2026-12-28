package app.readingroom.ingest

import app.readingroom.data.db.AppDatabase
import app.readingroom.data.db.RssItem
import app.readingroom.data.db.SubstackArticle
import app.readingroom.data.db.WorkerLog
import app.readingroom.data.db.YoutubeSkip
import app.readingroom.data.db.YoutubeVideo
import app.readingroom.data.prefs.AppPrefs
import app.readingroom.data.sources.Feed
import app.readingroom.data.sources.SourcesRepository
import app.readingroom.reader.ReaderAllowlist
import app.readingroom.util.TitleText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** What one sync did. `errors` holds one line per source that failed. */
data class CycleSummary(
    var youtube: Int = 0,
    var substack: Int = 0,
    var news: Int = 0,
    var papers: Int = 0,
    var blogs: Int = 0,
    val errors: MutableList<String> = mutableListOf(),
    var pruned: Map<String, Int> = emptyMap(),
    var skipped: String? = null,
) {
    val newItems get() = youtube + substack + news + papers + blogs
    fun headline(): String = skipped ?: buildString {
        append("$newItems new")
        append(" (news $news, library ${papers + blogs}, substack $substack, videos $youtube)")
        if (errors.isNotEmpty()) append("; ${errors.size} source(s) failed")
    }
}

/**
 * Port of worker.py: fetch every source concurrently with no database work, then write
 * everything, then prune. The cron job and its database lock are replaced by WorkManager
 * (see Scheduler) plus an in-process mutex so a manual "Sync now" cannot overlap a scheduled run.
 */
class IngestRunner(
    private val db: AppDatabase,
    private val sources: SourcesRepository,
    private val prefs: AppPrefs,
    private val allowlist: ReaderAllowlist,
) {
    private val lock = Mutex()

    private sealed interface Job { val label: String }
    private data class YtJob(val channelId: String, val category: String) : Job { override val label get() = "youtube:$channelId" }
    private data class SubJob(val author: String) : Job { override val label get() = "substack:$author" }
    private data class RssJob(val kind: String, val moduleType: String, val feed: Feed) : Job { override val label get() = "$kind:${feed.name}" }

    private sealed interface Payload
    private class YtPayload(val result: YoutubeFeedIngest.Result) : Payload
    private class SubPayload(val result: SubstackIngest.FeedResult) : Payload
    private class RssPayload(val items: List<RssItem>) : Payload

    suspend fun runCycle(): CycleSummary {
        if (!lock.tryLock()) return CycleSummary(skipped = "another sync is already running")
        try {
            return withContext(Dispatchers.IO) { runLocked() }
        } finally {
            lock.unlock()
        }
    }

    private suspend fun runLocked(): CycleSummary {
        val summary = CycleSummary()
        cleanStoredTitles()
        val src = sources.current
        val ytKnown = (db.youtube().knownIds() + db.youtube().skippedIds()).toSet()
        val subKnown = db.substack().knownIds().toSet()
        val rssKnown = db.rss().knownIds().toSet()
        val cookie = prefs.substackCookie

        val jobs = buildList<Job> {
            src.youtube.forEach { (category, ids) -> ids.forEach { add(YtJob(it, category)) } }
            src.substack.forEach { add(SubJob(it)) }
            src.news.forEach { add(RssJob("news", "News", it)) }
            src.papers.forEach { add(RssJob("papers", "Paper", it)) }
            src.blogs.forEach { add(RssJob("blogs", "Blog", it)) }
        }

        // Network + parse for every source, concurrently, with NO database work in flight.
        val gate = Semaphore(FETCH_WORKERS)
        val fetched: List<Triple<Job, Payload?, Throwable?>> = coroutineScope {
            jobs.map { job ->
                async {
                    gate.withPermit {
                        try {
                            val payload: Payload = when (job) {
                                is YtJob -> YtPayload(YoutubeFeedIngest.fetch(job.channelId, job.category, ytKnown))
                                is SubJob -> SubPayload(SubstackIngest.fetchFeed(job.author, cookie, subKnown))
                                is RssJob -> RssPayload(RssIngest.fetch(job.feed, job.moduleType, rssKnown))
                            }
                            Triple(job, payload, null)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Triple<Job, Payload?, Throwable?>(job, null, e)
                        }
                    }
                }
            }.awaitAll()
        }

        for ((job, payload, err) in fetched) {
            if (err != null) summary.errors += "${job.label}: ${err.message ?: err.javaClass.simpleName}"
            else if (payload == null) continue
            else {
                try {
                    store(job, payload, summary)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    summary.errors += "${job.label}: store failed: ${e.message}"
                }
            }
        }

        prefs.addChannelNames(
            fetched.mapNotNull { (job, payload, _) -> (payload as? YtPayload)?.result?.channelName?.let { (job as YtJob).channelId to it } }.toMap(),
        )

        val now = System.currentTimeMillis()
        summary.pruned = prune(now)
        db.workerLog().add(WorkerLog(runAt = now, status = if (summary.errors.isEmpty()) "ok" else "partial", detail = summary.toString()))
        prefs.lastSyncAt = now
        prefs.lastSyncSummary = summary.headline()
        prefs.lastSyncErrors = summary.errors.joinToString("\n")
        return summary
    }

    /** Known items are never fetched again, so titles stored with HTML in them are fixed in place. */
    private suspend fun cleanStoredTitles() {
        for (row in db.rss().titlesWithMarkup()) {
            val clean = TitleText.clean(row.title)
            if (clean.isNotEmpty() && clean != row.title) db.rss().setTitle(row.id, clean)
        }
    }

    private suspend fun store(job: Job, payload: Payload, summary: CycleSummary) {
        when {
            job is YtJob && payload is YtPayload -> {
                db.youtube().insertAll(payload.result.videos)
                val seen = System.currentTimeMillis()
                db.youtube().insertSkips(payload.result.shortIds.map { YoutubeSkip(it, seen) })
                summary.youtube += payload.result.videos.size
            }
            job is SubJob && payload is SubPayload -> {
                db.substack().insertAll(payload.result.articles)
                allowlist.recordSubstackHost(job.author, payload.result.finalHost)
                summary.substack += payload.result.articles.size
            }
            job is RssJob && payload is RssPayload -> {
                val n = RssIngest.store(db.rss(), payload.items, job.feed.name, job.moduleType)
                when (job.kind) {
                    "news" -> summary.news += n
                    "papers" -> summary.papers += n
                    else -> summary.blogs += n
                }
            }
        }
    }

    /** Retention comes from RssIngest.RETENTION_DAYS so ingest and prune can never disagree. Saved items are never pruned. */
    private suspend fun prune(now: Long): Map<String, Int> {
        val counts = linkedMapOf<String, Int>()
        counts["rss"] = RssIngest.RETENTION_DAYS.keys.sumOf { db.rss().prune(it, RssIngest.cutoff(it, now)) }
        val yearAgo = now - 365L * DAY_MS
        counts["youtube"] = db.youtube().prune(yearAgo)
        counts["youtube_skip"] = db.youtube().pruneSkips(yearAgo)
        counts["substack"] = db.substack().prune(yearAgo)
        counts["read_items"] = db.read().prune(yearAgo)
        counts["search_cache"] = db.searchCache().prune(now - 7L * DAY_MS)
        counts["worker_log"] = db.workerLog().prune(now - 90L * DAY_MS)
        return counts
    }

    companion object {
        const val FETCH_WORKERS = 6
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
