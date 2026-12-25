package app.readingroom.data.repo

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import app.readingroom.data.db.AppDatabase
import app.readingroom.data.db.HistoryEntry
import app.readingroom.data.db.ReadItem
import app.readingroom.data.db.RecentRow
import app.readingroom.data.db.RSS_COLS
import app.readingroom.data.db.RssItem
import app.readingroom.data.db.RssRow
import app.readingroom.data.db.SUB_COLS
import app.readingroom.data.db.SubRow
import app.readingroom.data.db.SubstackArticle
import app.readingroom.data.db.VIDEO_COLS
import app.readingroom.data.db.VideoRow
import app.readingroom.data.db.YoutubeVideo
import app.readingroom.util.TextUtil
import app.readingroom.youtube.SearchResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

const val KIND_RSS = "rss"
const val KIND_SUBSTACK = "substack"

/** Search results from the local database. */
data class LocalHits(val rss: List<RssRow>, val substack: List<SubRow>, val videos: List<VideoRow>) {
    val total get() = rss.size + substack.size + videos.size
}

/** Everything the reading screens need from the database, as Flows (lists) or suspend calls (writes). */
class ReadingRepository(private val db: AppDatabase) {
    private val rss get() = db.rss()
    private val sub get() = db.substack()
    private val yt get() = db.youtube()

    // ---- lists -----------------------------------------------------------------------------
    fun news(sourceNames: List<String>, unreadOnly: Boolean, limit: Int): Flow<List<RssRow>> =
        if (sourceNames.isEmpty()) kotlinx.coroutines.flow.flowOf(emptyList()) else rss.bySources(sourceNames, unreadOnly, limit)

    /** [type] is "Paper" or "Blog". */
    fun library(type: String, unreadOnly: Boolean, limit: Int): Flow<List<RssRow>> = rss.byType(type, unreadOnly, limit)

    fun latest(limit: Int): Flow<List<RssRow>> = rss.latest(limit)
    fun substack(unreadOnly: Boolean, limit: Int): Flow<List<SubRow>> = sub.list(unreadOnly, limit)
    fun videos(category: String, limit: Int): Flow<List<VideoRow>> = yt.byCategory(category, limit)
    fun suggestions(currentVideoId: String, limit: Int = 20): Flow<List<VideoRow>> = yt.suggestions(currentVideoId, limit)

    fun savedRss(limit: Int): Flow<List<RssRow>> = rss.saved(limit)
    fun savedSubstack(limit: Int): Flow<List<SubRow>> = sub.saved(limit)
    fun savedVideos(limit: Int): Flow<List<VideoRow>> = yt.saved(limit)
    fun savedVideoIds(): Flow<Set<String>> = yt.savedIds().map { it.toSet() }

    fun rssItem(id: String): Flow<RssItem?> = rss.observe(id)
    fun substackItem(id: String): Flow<SubstackArticle?> = sub.observe(id)

    // ---- counts ----------------------------------------------------------------------------
    /** module_type -> unread count (News / Paper / Blog). Missing key = 0. */
    fun unreadByModule(): Flow<Map<String, Int>> = rss.unreadCounts().map { rows -> rows.associate { it.label to it.n } }
    fun unreadSubstack(): Flow<Int> = sub.unreadCount()
    fun savedCount(): Flow<Int> = combine(rss.savedCount(), sub.savedCount(), yt.savedCount()) { a, b, c -> a + b + c }

    /** "Continue reading": items the reader actually opened, newest first. */
    fun recent(limit: Int): Flow<List<RecentRow>> = db.read().recent(limit)

    // ---- writes ----------------------------------------------------------------------------
    suspend fun markOpened(kind: String, id: String) =
        db.read().markRead(ReadItem(kind, id, System.currentTimeMillis(), opened = true))

    /** Bulk "mark all as read": opened = false so these never appear under "continue reading". */
    suspend fun markAllRead(kind: String, ids: List<String>) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        db.read().markMany(ids.map { ReadItem(kind, it, now, opened = false) })
    }

    suspend fun toggleSaveRss(id: String) = rss.toggleSave(id)
    suspend fun toggleSaveSubstack(id: String) = sub.toggleSave(id)
    suspend fun toggleSaveVideo(id: String) = yt.toggleSave(id)

    /**
     * Saves a video found by search. It is stored under the "search" category (which no tab
     * shows) so it appears only in Saved, and is exempt from pruning while saved.
     */
    suspend fun saveSearchResult(r: SearchResult) = db.withTransaction {
        yt.insertAll(
            listOf(YoutubeVideo(r.id, r.title, r.channel, SEARCH_CATEGORY, System.currentTimeMillis(), r.thumbnail.ifBlank { null })),
        )
        yt.markSaved(r.id)
    }

    // ---- local search ----------------------------------------------------------------------
    /**
     * Every term must match (AND). [deep] also searches stored text bodies (feed summaries and
     * Substack articles), which is slower but finds words that are not in the title.
     */
    suspend fun search(query: String, deep: Boolean, limit: Int = 40): LocalHits {
        val terms = TextUtil.terms(query)
        if (terms.isEmpty()) return LocalHits(emptyList(), emptyList(), emptyList())
        val like = terms.map { "%" + TextUtil.likeEscape(it) + "%" }

        fun where(cols: List<String>): String =
            like.joinToString(" AND ") { "(" + cols.joinToString(" OR ") { c -> "$c LIKE ? ESCAPE '\\'" } + ")" }

        fun args(colCount: Int): List<Any> = like.flatMap { l -> List(colCount) { l } } + limit

        val rssCols = buildList { add("r.title"); add("r.source_name"); if (deep) add("r.summary") }
        val subCols = buildList { add("s.title"); add("s.author"); if (deep) add("s.content_html") }
        val vidCols = listOf("v.title", "v.channel_name")

        val r = rss.searchRaw(SimpleSQLiteQuery("SELECT $RSS_COLS FROM rss_items r WHERE ${where(rssCols)} ORDER BY r.published_at DESC LIMIT ?", args(rssCols.size).toTypedArray()))
        val s = sub.searchRaw(SimpleSQLiteQuery("SELECT $SUB_COLS FROM substack_items s WHERE ${where(subCols)} ORDER BY s.published_at DESC LIMIT ?", args(subCols.size).toTypedArray()))
        val v = yt.searchRaw(SimpleSQLiteQuery("SELECT $VIDEO_COLS FROM youtube_items v WHERE ${where(vidCols)} ORDER BY v.published_at DESC LIMIT ?", args(vidCols.size).toTypedArray()))
        return LocalHits(r, s, v)
    }

    companion object {
        const val SEARCH_CATEGORY = "search"
    }
}

class HistoryRepository(private val db: AppDatabase) {
    private val dao get() = db.history()

    fun list(limit: Int = 200): Flow<List<HistoryEntry>> = dao.list(limit)

    suspend fun add(videoId: String, title: String) =
        dao.add(HistoryEntry(videoId = videoId, title = title.ifBlank { videoId }, accessedAt = System.currentTimeMillis()))

    suspend fun delete(id: Long) = dao.delete(id)
    suspend fun clear() = dao.clear()
}
