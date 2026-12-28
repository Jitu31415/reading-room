package app.readingroom.ingest

import app.readingroom.data.db.YoutubeVideo
import app.readingroom.net.Http
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * Fills the category tabs from each whitelisted channel's native video feed
 * (youtube.com/feeds/videos.xml): free, no API key, no quota. Search and playlists use
 * NewPipeExtractor instead (see youtube/NewPipeClient.kt).
 */
object YoutubeFeedIngest {
    class Result(val videos: List<YoutubeVideo>, val shortIds: List<String>, val channelName: String?)

    /**
     * Only entries whose id is not in [known] (everything in youtube_items or youtube_skip), so the
     * Shorts probe (one HEAD request each) runs once per video ever, not once per entry per cycle.
     * Throws on HTTP errors so a dead or mistyped channel id shows up in the sync log.
     */
    fun fetch(channelId: String, category: String, known: Set<String>, now: Long = System.currentTimeMillis()): Result {
        val fetched = Http.getBytes("https://www.youtube.com/feeds/videos.xml?channel_id=$channelId")
        val doc = Jsoup.parse(ByteArrayInputStream(fetched.body), null, fetched.finalUrl, Parser.xmlParser())
        val feed = doc.children().firstOrNull()?.takeIf { it.normalName() == "feed" }
            ?: throw IOException("not a YouTube channel feed")
        val title = FeedParser.kid(feed, "title")?.text()?.trim().orEmpty().ifEmpty { null }
        val channelName = title ?: "Unknown channel"

        val videos = ArrayList<YoutubeVideo>()
        val shorts = ArrayList<String>()
        for (entry in feed.children().filter { it.normalName() == "entry" }) {
            val id = FeedParser.kid(entry, "yt:videoid")?.text()?.trim().orEmpty()
                .ifEmpty { FeedParser.kid(entry, "id")?.text()?.substringAfterLast(':')?.trim().orEmpty() }
            if (id.isEmpty() || id in known) continue
            val link = entry.children().firstOrNull { it.normalName() == "link" }?.attr("href").orEmpty()
            if ("/shorts/" in link || isShort(id)) { shorts += id; continue }
            val thumb = entry.getElementsByTag("media:thumbnail").firstOrNull()?.attr("url").orEmpty()
            videos += YoutubeVideo(
                videoId = id,
                title = FeedParser.kid(entry, "title")?.text()?.trim().orEmpty().ifEmpty { "Untitled" },
                channelName = channelName,
                category = category,
                publishedAt = app.readingroom.util.DateUtil.parseOrNow(FeedParser.kid(entry, "published", "updated")?.text(), now),
                thumbnailUrl = thumb.ifEmpty { null },
            )
        }
        return Result(videos, shorts, title)
    }

    /**
     * HEAD /shorts/<id>: YouTube answers 200 for a Short and redirects (303) for a regular video,
     * hence no-redirect client. Fails open: on a network error treat it as a normal video.
     */
    internal fun isShort(videoId: String): Boolean = try {
        val req = Request.Builder().url("https://www.youtube.com/shorts/$videoId").head()
            .header("User-Agent", Http.USER_AGENT).build()
        Http.noRedirect.newCall(req).execute().use { it.code == 200 }
    } catch (e: IOException) {
        false
    }
}
