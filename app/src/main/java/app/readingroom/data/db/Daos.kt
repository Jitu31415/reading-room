package app.readingroom.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

// SQL shared with the repository's dynamic search queries (see ReadingRepository.search).
internal const val RSS_COLS =
    "r.item_id AS itemId, r.module_type AS moduleType, r.source_name AS sourceName, " +
        "r.published_at AS publishedAt, r.url AS url, r.title AS title, r.is_saved AS isSaved, " +
        "EXISTS(SELECT 1 FROM read_items ri WHERE ri.kind = 'rss' AND ri.item_id = r.item_id) AS isRead"

internal const val SUB_COLS =
    "s.article_id AS articleId, s.author AS author, s.title AS title, s.published_at AS publishedAt, " +
        "s.url AS url, s.is_saved AS isSaved, substr(s.content_html, 1, 2500) AS head, " +
        "EXISTS(SELECT 1 FROM read_items ri WHERE ri.kind = 'substack' AND ri.item_id = s.article_id) AS isRead"

internal const val VIDEO_COLS =
    "v.video_id AS videoId, v.title AS title, v.channel_name AS channelName, " +
        "v.thumbnail_url AS thumbnailUrl, v.published_at AS publishedAt, v.is_saved AS isSaved"

private const val RSS_UNREAD =
    "(:unreadOnly = 0 OR NOT EXISTS(SELECT 1 FROM read_items u WHERE u.kind = 'rss' AND u.item_id = r.item_id))"

private const val SUB_UNREAD =
    "(:unreadOnly = 0 OR NOT EXISTS(SELECT 1 FROM read_items u WHERE u.kind = 'substack' AND u.item_id = s.article_id))"

@Dao
interface RssDao {
    @Query("SELECT $RSS_COLS FROM rss_items r WHERE r.module_type = :type AND $RSS_UNREAD ORDER BY r.published_at DESC LIMIT :limit")
    fun byType(type: String, unreadOnly: Boolean, limit: Int): Flow<List<RssRow>>

    @Query("SELECT $RSS_COLS FROM rss_items r WHERE r.source_name IN (:sources) AND $RSS_UNREAD ORDER BY r.published_at DESC LIMIT :limit")
    fun bySources(sources: List<String>, unreadOnly: Boolean, limit: Int): Flow<List<RssRow>>

    @Query("SELECT $RSS_COLS FROM rss_items r ORDER BY r.published_at DESC LIMIT :limit")
    fun latest(limit: Int): Flow<List<RssRow>>

    @Query("SELECT $RSS_COLS FROM rss_items r WHERE r.is_saved = 1 ORDER BY r.published_at DESC LIMIT :limit")
    fun saved(limit: Int): Flow<List<RssRow>>

    @RawQuery(observedEntities = [RssItem::class, ReadItem::class])
    suspend fun searchRaw(query: SupportSQLiteQuery): List<RssRow>

    @Query("SELECT * FROM rss_items WHERE item_id = :id")
    fun observe(id: String): Flow<RssItem?>

    @Query(
        "SELECT r.module_type AS label, COUNT(*) AS n FROM rss_items r WHERE NOT EXISTS(" +
            "SELECT 1 FROM read_items u WHERE u.kind = 'rss' AND u.item_id = r.item_id) GROUP BY r.module_type",
    )
    fun unreadCounts(): Flow<List<CountRow>>

    @Query("SELECT COUNT(*) FROM rss_items WHERE is_saved = 1")
    fun savedCount(): Flow<Int>

    /** Only rows that already hold a summary: legacy NULL rows must be fetched again so they are backfilled. */
    @Query("SELECT item_id FROM rss_items WHERE summary IS NOT NULL")
    suspend fun knownIds(): List<String>

    @Query("SELECT item_id AS id, (summary IS NULL) AS missing FROM rss_items WHERE source_name = :source AND published_at >= :cutoff")
    suspend fun existing(source: String, cutoff: Long): List<ExistingRow>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<RssItem>)

    @Query("UPDATE rss_items SET summary = :summary WHERE item_id = :id AND summary IS NULL")
    suspend fun fillSummary(id: String, summary: String)

    /** Titles that may still hold HTML from versions before 1.6. */
    @Query("SELECT item_id AS id, title FROM rss_items WHERE title LIKE '%<%>%' OR title LIKE '%&%;%'")
    suspend fun titlesWithMarkup(): List<TitleRow>

    @Query("UPDATE rss_items SET title = :title WHERE item_id = :id")
    suspend fun setTitle(id: String, title: String)

    @Query("UPDATE rss_items SET is_saved = 1 - is_saved WHERE item_id = :id")
    suspend fun toggleSave(id: String)

    @Query("SELECT * FROM rss_items WHERE item_id = :id")
    suspend fun get(id: String): RssItem?

    @Query("SELECT item_id FROM rss_items WHERE is_saved = 1")
    suspend fun savedIds(): List<String>

    @Query("UPDATE rss_items SET is_saved = 1 WHERE item_id = :id")
    suspend fun markSaved(id: String)

    @Query("DELETE FROM rss_items WHERE module_type = :type AND published_at < :cutoff AND is_saved = 0")
    suspend fun prune(type: String, cutoff: Long): Int
}

@Dao
interface SubstackDao {
    @Query("SELECT $SUB_COLS FROM substack_items s WHERE $SUB_UNREAD ORDER BY s.published_at DESC LIMIT :limit")
    fun list(unreadOnly: Boolean, limit: Int): Flow<List<SubRow>>

    @Query("SELECT $SUB_COLS FROM substack_items s WHERE s.is_saved = 1 ORDER BY s.published_at DESC LIMIT :limit")
    fun saved(limit: Int): Flow<List<SubRow>>

    @RawQuery(observedEntities = [SubstackArticle::class, ReadItem::class])
    suspend fun searchRaw(query: SupportSQLiteQuery): List<SubRow>

    @Query("SELECT * FROM substack_items WHERE article_id = :id")
    fun observe(id: String): Flow<SubstackArticle?>

    @Query(
        "SELECT COUNT(*) FROM substack_items s WHERE NOT EXISTS(" +
            "SELECT 1 FROM read_items u WHERE u.kind = 'substack' AND u.item_id = s.article_id)",
    )
    fun unreadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM substack_items WHERE is_saved = 1")
    fun savedCount(): Flow<Int>

    @Query("SELECT article_id FROM substack_items")
    suspend fun knownIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<SubstackArticle>)

    @Query("UPDATE substack_items SET is_saved = 1 - is_saved WHERE article_id = :id")
    suspend fun toggleSave(id: String)

    @Query("SELECT * FROM substack_items WHERE article_id = :id")
    suspend fun get(id: String): SubstackArticle?

    @Query("SELECT article_id FROM substack_items WHERE is_saved = 1")
    suspend fun savedIds(): List<String>

    @Query("UPDATE substack_items SET is_saved = 1 WHERE article_id = :id")
    suspend fun markSaved(id: String)

    @Query("DELETE FROM substack_items WHERE published_at < :cutoff AND is_saved = 0")
    suspend fun prune(cutoff: Long): Int
}

@Dao
interface YoutubeDao {
    @Query("SELECT $VIDEO_COLS FROM youtube_items v WHERE v.category = :category ORDER BY v.published_at DESC LIMIT :limit")
    fun byCategory(category: String, limit: Int): Flow<List<VideoRow>>

    @Query("SELECT $VIDEO_COLS FROM youtube_items v WHERE v.is_saved = 1 ORDER BY v.published_at DESC LIMIT :limit")
    fun saved(limit: Int): Flow<List<VideoRow>>

    @RawQuery(observedEntities = [YoutubeVideo::class])
    suspend fun searchRaw(query: SupportSQLiteQuery): List<VideoRow>

    /**
     * "Up next" suggestions from already-synced videos (no network): same category as [id] first,
     * videos not yet watched before watched ones, newest first. Search-only saves are left out.
     */
    @Query(
        "SELECT $VIDEO_COLS FROM youtube_items v WHERE v.video_id != :id AND v.category != 'search' " +
            "ORDER BY (v.category = (SELECT category FROM youtube_items WHERE video_id = :id)) DESC, " +
            "(v.video_id IN (SELECT video_id FROM user_history)) ASC, v.published_at DESC LIMIT :limit",
    )
    fun suggestions(id: String, limit: Int): Flow<List<VideoRow>>

    @Query("SELECT COUNT(*) FROM youtube_items WHERE is_saved = 1")
    fun savedCount(): Flow<Int>

    @Query("SELECT video_id FROM youtube_items WHERE is_saved = 1")
    fun savedIds(): Flow<List<String>>

    @Query("SELECT video_id FROM youtube_items")
    suspend fun knownIds(): List<String>

    @Query("SELECT video_id FROM youtube_skip")
    suspend fun skippedIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<YoutubeVideo>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSkips(items: List<YoutubeSkip>)

    @Query("UPDATE youtube_items SET is_saved = 1 - is_saved WHERE video_id = :id")
    suspend fun toggleSave(id: String)

    @Query("SELECT * FROM youtube_items WHERE video_id = :id")
    suspend fun get(id: String): YoutubeVideo?

    @Query("UPDATE youtube_items SET is_saved = 1 WHERE video_id = :id")
    suspend fun markSaved(id: String)

    @Query("DELETE FROM youtube_items WHERE published_at < :cutoff AND is_saved = 0")
    suspend fun prune(cutoff: Long): Int

    @Query("DELETE FROM youtube_skip WHERE seen_at < :cutoff")
    suspend fun pruneSkips(cutoff: Long): Int
}

@Dao
interface HistoryDao {
    @Insert
    suspend fun add(entry: HistoryEntry)

    @Query("SELECT * FROM user_history ORDER BY accessed_at DESC LIMIT :limit")
    fun list(limit: Int): Flow<List<HistoryEntry>>

    @Query("DELETE FROM user_history WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM user_history")
    suspend fun clear()
}

@Dao
interface ReadDao {
    /** REPLACE on purpose: re-opening an item refreshes read_at and promotes a bulk mark to "opened". */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun markRead(item: ReadItem)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun markMany(items: List<ReadItem>)

    @Query(
        "SELECT ri.kind AS kind, ri.item_id AS itemId, ri.read_at AS readAt, " +
            "COALESCE(r.title, s.title) AS title, COALESCE(r.source_name, s.author) AS source " +
            "FROM read_items ri " +
            "LEFT JOIN rss_items r ON ri.kind = 'rss' AND r.item_id = ri.item_id " +
            "LEFT JOIN substack_items s ON ri.kind = 'substack' AND s.article_id = ri.item_id " +
            "WHERE ri.opened = 1 AND COALESCE(r.title, s.title) IS NOT NULL " +
            "ORDER BY ri.read_at DESC LIMIT :limit",
    )
    fun recent(limit: Int): Flow<List<RecentRow>>

    @Query("DELETE FROM read_items WHERE read_at < :cutoff")
    suspend fun prune(cutoff: Long): Int
}

@Dao
interface SearchCacheDao {
    @Query("SELECT * FROM search_cache WHERE cache_key = :key")
    suspend fun get(key: String): SearchCacheEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: SearchCacheEntry)

    @Query("DELETE FROM search_cache WHERE cached_at < :cutoff")
    suspend fun prune(cutoff: Long): Int

    @Query("DELETE FROM search_cache")
    suspend fun clear()
}

@Dao
interface WorkerLogDao {
    @Insert
    suspend fun add(log: WorkerLog)

    @Query("SELECT * FROM worker_log ORDER BY run_at DESC LIMIT 1")
    fun latest(): Flow<WorkerLog?>

    @Query("DELETE FROM worker_log WHERE run_at < :cutoff")
    suspend fun prune(cutoff: Long): Int
}

@Dao
interface CourseDao {
    @Query(
        "SELECT c.playlist_id AS playlistId, c.title AS title, c.channel AS channel, c.thumb_video AS thumbVideo, " +
            "c.total AS total, (SELECT COUNT(DISTINCT p.video_id) FROM course_progress p " +
            "JOIN course_videos v ON v.playlist_id = p.playlist_id AND v.video_id = p.video_id " +
            "WHERE p.playlist_id = c.playlist_id) AS done " +
            "FROM courses c ORDER BY c.added_at, c.playlist_id",
    )
    fun observeAll(): Flow<List<CourseRow>>

    @Query(
        "SELECT c.playlist_id AS playlistId, c.title AS title, c.channel AS channel, c.thumb_video AS thumbVideo, " +
            "c.total AS total, (SELECT COUNT(DISTINCT p.video_id) FROM course_progress p " +
            "JOIN course_videos v ON v.playlist_id = p.playlist_id AND v.video_id = p.video_id " +
            "WHERE p.playlist_id = c.playlist_id) AS done " +
            "FROM courses c WHERE c.playlist_id = :pid",
    )
    fun observe(pid: String): Flow<CourseRow?>

    @Query("SELECT position, video_id AS videoId, title FROM course_videos WHERE playlist_id = :pid ORDER BY position")
    fun observeLessons(pid: String): Flow<List<LessonRow>>

    @Query(
        "SELECT DISTINCT p.video_id FROM course_progress p JOIN course_videos v " +
            "ON v.playlist_id = p.playlist_id AND v.video_id = p.video_id WHERE p.playlist_id = :pid",
    )
    fun observeDone(pid: String): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM courses")
    suspend fun count(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM courses WHERE playlist_id = :pid)")
    suspend fun has(pid: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM course_videos WHERE playlist_id = :pid AND video_id = :videoId)")
    suspend fun hasLesson(pid: String, videoId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCourse(course: Course)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLessons(lessons: List<CourseVideo>)

    @Query("UPDATE courses SET title = :title, channel = :channel, thumb_video = :thumb, total = :total WHERE playlist_id = :pid")
    suspend fun updateMeta(pid: String, title: String, channel: String, thumb: String, total: Int)

    @Query("DELETE FROM course_videos WHERE playlist_id = :pid")
    suspend fun deleteLessons(pid: String)

    @Query("DELETE FROM course_progress WHERE playlist_id = :pid")
    suspend fun deleteProgress(pid: String)

    @Query("DELETE FROM courses WHERE playlist_id = :pid")
    suspend fun deleteCourse(pid: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun setDone(progress: CourseProgress)

    @Query("DELETE FROM course_progress WHERE playlist_id = :pid AND video_id = :videoId")
    suspend fun unsetDone(pid: String, videoId: String)
}
