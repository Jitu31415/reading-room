package app.readingroom.ingest

import app.readingroom.data.db.SubstackArticle
import app.readingroom.net.Http
import app.readingroom.reader.ReaderHosts
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.IOException

/**
 * Per entry:
 *  1. Pull the RSS feed. Free-tier and preview content arrives in full.
 *  2. If the entry is NEW and looks paywall-truncated, retry with the stored session cookie
 *     against the article's own page and extract the full body.
 *  3. Sanitise before storage.
 *
 * If the cookie has expired the snippet is stored instead (silent degradation, not a crash).
 * Consequence: a snippet stored while the cookie was bad is not upgraded later.
 *
 * Using your own subscriber cookie to fetch full text is generally against Substack's Terms of
 * Service. That is a compliance decision for you; this code does not resolve it.
 */
object SubstackIngest {
    private val TRUNCATION_MARKERS = listOf(
        "subscribe to continue reading",
        "this post is for paid subscribers",
        "continue reading",
    )

    class FeedResult(val articles: List<SubstackArticle>, val finalHost: String)

    fun looksTruncated(html: String?): Boolean {
        val h = html.orEmpty()
        val lower = h.lowercase()
        return TRUNCATION_MARKERS.any { it in lower } || h.length < 500
    }

    fun fetchFeed(author: String, cookie: String, known: Set<String>, now: Long = System.currentTimeMillis()): FeedResult {
        val fetched = Http.getBytes(ReaderHosts.substackFeedUrl(author))
        val entries = FeedParser.parse(fetched.body, fetched.finalUrl)
        val articles = ArrayList<SubstackArticle>()
        for (e in entries) {
            val id = e.id.ifEmpty { e.link }
            if (id.isEmpty() || id in known) continue
            var raw = e.html
            if (looksTruncated(raw)) fetchFullArticle(e.link, cookie)?.let { raw = it }
            articles += SubstackArticle(
                articleId = id,
                title = e.title.ifEmpty { "Untitled" },
                author = author,
                publishedAt = e.publishedMs ?: now,
                url = e.link,
                contentHtml = Sanitizer.substack(raw, e.link),
            )
        }
        return FeedResult(articles, fetched.finalHost)
    }

    internal fun fetchFullArticle(url: String, cookie: String): String? {
        if (url.isEmpty() || cookie.isEmpty()) return null
        return try {
            val req = Request.Builder().url(Http.upgrade(url))
                .header("User-Agent", Http.USER_AGENT)
                .header("Cookie", "substack.sid=$cookie")
                .build()
            Http.client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                val doc = Jsoup.parse(r.body?.string().orEmpty(), url)
                (doc.selectFirst("div.available-content") ?: doc.selectFirst("article"))?.outerHtml()
            }
        } catch (e: IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null // malformed URL in the feed
        }
    }
}
