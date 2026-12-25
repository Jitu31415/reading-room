package app.readingroom.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// Port of the Turso schema (database.py). Differences, all deliberate:
//  * Dates are epoch milliseconds (Long), not ISO strings: they sort and compare correctly
//    with no normalisation step.
//  * No device_id columns: the database lives on one device, so "per device" is implicit.
//  * system_state is gone; its jobs moved to AppPrefs (cookie, sync info, reader hosts).

@Entity(
    tableName = "rss_items",
    indices = [Index(value = ["module_type", "published_at"]), Index("source_name")],
)
data class RssItem(
    @PrimaryKey @ColumnInfo(name = "item_id") val itemId: String,
    @ColumnInfo(name = "module_type") val moduleType: String, // News | Paper | Blog
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "published_at") val publishedAt: Long,
    val url: String,
    val title: String,
    @ColumnInfo(name = "is_saved") val isSaved: Boolean = false,
    /** Sanitised feed text. null = stored before it existed, "" = the feed has none. */
    val summary: String? = null,
)

@Entity(
    tableName = "youtube_items",
    indices = [Index(value = ["category", "published_at"])],
)
data class YoutubeVideo(
    @PrimaryKey @ColumnInfo(name = "video_id") val videoId: String,
    val title: String,
    @ColumnInfo(name = "channel_name") val channelName: String,
    val category: String,
    @ColumnInfo(name = "published_at") val publishedAt: Long,
    @ColumnInfo(name = "thumbnail_url") val thumbnailUrl: String?,
    @ColumnInfo(name = "is_saved") val isSaved: Boolean = false,
)

@Entity(tableName = "substack_items", indices = [Index("published_at")])
data class SubstackArticle(
    @PrimaryKey @ColumnInfo(name = "article_id") val articleId: String,
    val title: String,
    val author: String,
    @ColumnInfo(name = "published_at") val publishedAt: Long,
    val url: String,
    @ColumnInfo(name = "content_html") val contentHtml: String,
    @ColumnInfo(name = "is_saved") val isSaved: Boolean = false,
)

@Entity(tableName = "user_history", indices = [Index(value = ["accessed_at"])])
data class HistoryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "video_id") val videoId: String,
    val title: String,
    @ColumnInfo(name = "accessed_at") val accessedAt: Long,
)

@Entity(tableName = "worker_log")
data class WorkerLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "run_at") val runAt: Long,
    val status: String,
    val detail: String,
)

@Entity(tableName = "search_cache")
data class SearchCacheEntry(
    @PrimaryKey @ColumnInfo(name = "cache_key") val cacheKey: String,
    val query: String,
    @ColumnInfo(name = "course_mode") val courseMode: Boolean,
    @ColumnInfo(name = "results_json") val resultsJson: String,
    @ColumnInfo(name = "cached_at") val cachedAt: Long,
)

/** Ids identified as Shorts and deliberately not stored, so they are not re-probed every cycle. */
@Entity(tableName = "youtube_skip")
data class YoutubeSkip(
    @PrimaryKey @ColumnInfo(name = "video_id") val videoId: String,
    @ColumnInfo(name = "seen_at") val seenAt: Long,
)

@Entity(tableName = "courses")
data class Course(
    @PrimaryKey @ColumnInfo(name = "playlist_id") val playlistId: String,
    val title: String,
    val channel: String,
    @ColumnInfo(name = "thumb_video") val thumbVideo: String,
    val total: Int,
    @ColumnInfo(name = "added_at") val addedAt: Long,
)

@Entity(
    tableName = "course_videos",
    primaryKeys = ["playlist_id", "position"],
    indices = [Index(value = ["playlist_id", "video_id"])],
)
data class CourseVideo(
    @ColumnInfo(name = "playlist_id") val playlistId: String,
    val position: Int,
    @ColumnInfo(name = "video_id") val videoId: String,
    val title: String,
)

@Entity(tableName = "course_progress", primaryKeys = ["playlist_id", "video_id"])
data class CourseProgress(
    @ColumnInfo(name = "playlist_id") val playlistId: String,
    @ColumnInfo(name = "video_id") val videoId: String,
    @ColumnInfo(name = "completed_at") val completedAt: Long,
)

/** opened = true when the reader opened the item, false when bulk-marked ("continue reading" ignores those). */
@Entity(
    tableName = "read_items",
    primaryKeys = ["kind", "item_id"],
    indices = [Index(value = ["opened", "read_at"])],
)
data class ReadItem(
    val kind: String, // rss | substack
    @ColumnInfo(name = "item_id") val itemId: String,
    @ColumnInfo(name = "read_at") val readAt: Long,
    val opened: Boolean = true,
)
