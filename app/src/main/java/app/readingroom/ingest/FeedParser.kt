package app.readingroom.ingest

import app.readingroom.util.DateUtil
import app.readingroom.util.TitleText
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.IOException

data class FeedEntry(
    val id: String,
    val title: String,
    val link: String,
    /** Epoch millis; null when the entry carries no parseable date. */
    val publishedMs: Long?,
    /** The longer of the entry's full content and its summary/description (raw, unsanitised). */
    val html: String,
)

/**
 * RSS 2.0, RSS 1.0 (RDF) and Atom, via jsoup's XML parser. Stands in for Python's feedparser.
 * Feed HTML is returned raw: callers sanitise it with [Sanitizer].
 */
object FeedParser {

    fun parse(bytes: ByteArray, baseUri: String = ""): List<FeedEntry> {
        val doc = Jsoup.parse(ByteArrayInputStream(bytes), null, baseUri, Parser.xmlParser())
        val root = doc.children().firstOrNull()
        val rootName = root?.normalName().orEmpty()
        if (rootName != "rss" && rootName != "feed" && rootName != "rdf:rdf") {
            throw IOException("not an RSS/Atom feed (is the URL a web page?)")
        }
        return doc.select("item, entry").map(::toEntry)
    }

    private fun toEntry(e: Element): FeedEntry {
        val link = linkOf(e)
        val id = kid(e, "guid", "id")?.text()?.trim().orEmpty().ifEmpty { link }
        val dateText = kid(e, "pubdate", "published", "dc:date", "date", "updated")?.let(::text).orEmpty()
        val content = kid(e, "content:encoded", "content")?.let(::text).orEmpty()
        val summary = kid(e, "description", "summary")?.let(::text).orEmpty()
        return FeedEntry(
            id = id,
            title = kid(e, "title")?.let { TitleText.clean(text(it)) }.orEmpty(),
            link = link,
            publishedMs = DateUtil.parse(dateText),
            html = if (content.length >= summary.length) content else summary,
        )
    }

    /** First direct child whose (case-insensitive) tag name is one of [names], in the order given. */
    fun kid(e: Element, vararg names: String): Element? {
        for (n in names) e.children().firstOrNull { it.normalName() == n }?.let { return it }
        return null
    }

    /** Element text for either escaped-HTML bodies (text node) or inline XHTML (child elements). */
    private fun text(el: Element): String = if (el.children().isNotEmpty()) el.html() else el.wholeText()

    /** RSS: <link>text</link>. Atom: <link rel="alternate" href="..."/> (rel defaults to alternate). */
    private fun linkOf(e: Element): String {
        var fallback = ""
        for (l in e.children().filter { it.normalName() == "link" }) {
            val href = l.attr("href").trim()
            if (href.isNotEmpty()) {
                val rel = l.attr("rel").trim().lowercase()
                if (rel.isEmpty() || rel == "alternate") return href
                if (fallback.isEmpty()) fallback = href
            } else {
                val t = l.text().trim()
                if (t.isNotEmpty()) return t
            }
        }
        return fallback
    }
}
