package app.readingroom.data.db

// Query projections. Property names are the SQL aliases used in Daos.kt.
// List rows deliberately leave out `summary` / `content_html`, which can be tens of KB each.

data class RssRow(
    val itemId: String,
    val moduleType: String,
    val sourceName: String,
    val publishedAt: Long,
    val url: String,
    val title: String,
    val isSaved: Boolean,
    val isRead: Boolean,
)

/** `head` is the first 2500 characters of the body, used only to build the card excerpt. */
data class SubRow(
    val articleId: String,
    val author: String,
    val title: String,
    val publishedAt: Long,
    val url: String,
    val isSaved: Boolean,
    val head: String?,
    val isRead: Boolean,
)

data class VideoRow(
    val videoId: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val publishedAt: Long,
    val isSaved: Boolean,
)

data class CountRow(val label: String, val n: Int)

data class RecentRow(
    val kind: String,
    val itemId: String,
    val readAt: Long,
    val title: String,
    val source: String,
)

data class CourseRow(
    val playlistId: String,
    val title: String,
    val channel: String,
    val thumbVideo: String,
    val total: Int,
    val done: Int,
) {
    val percent: Int get() = if (total > 0) done * 100 / total else 0
}

data class LessonRow(val position: Int, val videoId: String, val title: String)

data class ExistingRow(val id: String, val missing: Boolean)

data class TitleRow(val id: String, val title: String)
