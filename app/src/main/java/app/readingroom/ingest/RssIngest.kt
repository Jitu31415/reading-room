package app.readingroom.ingest

import app.readingroom.data.db.RssDao
import app.readingroom.data.db.RssItem
import app.readingroom.data.sources.Feed
import app.readingroom.net.Http

/**
 * News / Papers / Blogs ingestion, in two phases so no database work happens during network I/O:
 *
 *     val items = RssIngest.fetch(feed, moduleType, knownIds)   // network + parse
 *     RssIngest.store(dao, items, source, moduleType)           // database only
 *
 * Retention invariant: RETENTION_DAYS is the single source of truth for how long each type is
 * kept. The prune step deletes by it and fetch() refuses entries older than it; if ingest
 * accepted older entries than prune keeps, every cycle would insert and then delete them again.
 */
object RssIngest {
    val RETENTION_DAYS = mapOf("News" to 1, "Paper" to 365, "Blog" to 365)
    private const val DAY_MS = 24L * 60 * 60 * 1000

    fun cutoff(moduleType: String, now: Long = System.currentTimeMillis()): Long =
        now - (RETENTION_DAYS[moduleType] ?: 365) * DAY_MS

    fun fetch(feed: Feed, moduleType: String, known: Set<String>, now: Long = System.currentTimeMillis()): List<RssItem> {
        val fetched = Http.getBytes(feed.url, mapOf("Accept" to "application/rss+xml, application/atom+xml, application/xml;q=0.9, */*;q=0.8"))
        val entries = FeedParser.parse(fetched.body, fetched.finalUrl)
        val cutoff = cutoff(moduleType, now)
        val out = ArrayList<RssItem>()
        for (e in entries) {
            val published = e.publishedMs ?: now
            if (published < cutoff) continue
            val itemId = e.id.ifEmpty { e.link }
            if (itemId.isEmpty() || itemId in known) continue
            out += RssItem(
                itemId = itemId,
                moduleType = moduleType,
                sourceName = feed.name,
                publishedAt = published,
                url = e.link,
                title = e.title.ifEmpty { "Untitled" },
                summary = Sanitizer.summary(e.html),
            )
        }
        return out
    }

    /**
     * New rows are inserted; legacy rows (summary NULL) get their summary filled in once. Items
     * that already hold a summary were filtered out by fetch(), so steady-state cycles parse nothing.
     * Returns the number of NEW rows submitted.
     */
    suspend fun store(dao: RssDao, items: List<RssItem>, sourceName: String, moduleType: String): Int {
        if (items.isEmpty()) return 0
        val existing = dao.existing(sourceName, cutoff(moduleType)).associate { it.id to it.missing }
        val fresh = items.filter { it.itemId !in existing }
        dao.insertAll(fresh)
        for (legacy in items.filter { existing[it.itemId] == true }) dao.fillSummary(legacy.itemId, legacy.summary.orEmpty())
        return fresh.size
    }
}
