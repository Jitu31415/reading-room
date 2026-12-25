package app.readingroom.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/** A downloaded page: the address it finally came from, and its bytes. */
typealias Page = Pair<String, ByteArray>

/**
 * Recently downloaded pages, in memory only, so reopening an article or switching to "Full page"
 * needs no second download. Asking for a page that is already on its way waits for that download
 * instead of starting another. Failures are not remembered, so trying again really tries again.
 */
@OptIn(ExperimentalCoroutinesApi::class) // getCompleted, only called on finished downloads
class PageCache(
    private val maxBytes: Int = 8_000_000,
    private val maxAgeMs: Long = 15 * 60_000L,
    private val now: () -> Long = System::currentTimeMillis,
    private val download: (String) -> Page,
) {
    private class Entry(val job: Deferred<Page>, val startedAt: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true) // least recently used first

    suspend fun get(url: String): Page = start(url).await()

    /** Begins downloading [url] unless it is here or on its way. */
    fun start(url: String): Deferred<Page> = synchronized(entries) {
        entries[url]?.takeIf { now() - it.startedAt < maxAgeMs }?.let { return it.job }
        val job = scope.async { download(url) }
        entries[url] = Entry(job, now())
        job.invokeOnCompletion { error -> settle(url, job, failed = error != null) }
        job
    }

    private fun settle(url: String, job: Deferred<Page>, failed: Boolean): Unit = synchronized(entries) {
        if (failed) {
            if (entries[url]?.job === job) entries.remove(url)
            return
        }
        val done = entries.entries.filter { it.value.job.isCompleted && !it.value.job.isCancelled }
        var total = done.sumOf { it.value.job.getCompleted().second.size }
        for (e in done) {
            if (total <= maxBytes) break
            total -= e.value.job.getCompleted().second.size
            entries.remove(e.key)
        }
    }
}
