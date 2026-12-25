package app.readingroom.ingest

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.TextNode
import org.jsoup.safety.Safelist

/**
 * Feed HTML reduced to a closed set of text tags: no scripts, styles, images, forms, or
 * attributes. Safe to hand to a WebView with JavaScript off; it is also run again when an item
 * is opened (defence in depth, as in the web app).
 */
object Sanitizer {
    const val MAX_SUMMARY_CHARS = 50_000

    private val SUMMARY_TAGS = arrayOf("p", "br", "em", "strong", "b", "i", "ul", "ol", "li", "blockquote", "h2", "h3", "h4", "code", "pre", "sub", "sup", "hr")
    private val HEADING_MAP = mapOf("h1" to "h3", "h5" to "h4", "h6" to "h4")

    // Elements whose CONTENT is never article text. Dropping the tag but keeping its content
    // would show script source, CSS rules and button labels in the body.
    private val DROP = listOf(
        "script", "style", "noscript", "iframe", "object", "embed", "svg", "form", "button", "input", "select",
        "textarea", "img", "video", "audio", "canvas", "picture", "source", "link", "meta", "template", "dialog",
        "head", "title",
    )

    // Substack bodies keep a little more than the original p/h1/h2/a so lists, emphasis and quotes survive.
    private val SUBSTACK_TAGS = arrayOf("p", "br", "h1", "h2", "h3", "h4", "a", "em", "strong", "b", "i", "ul", "ol", "li", "blockquote", "code", "pre", "hr")
    private val SUBSTACK_DROP = DROP - "img"

    /** News / paper / blog text from a feed. Links are unwrapped (their text stays); nothing outbound survives. */
    fun summary(raw: String?, maxChars: Int = MAX_SUMMARY_CHARS): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = clean(raw, SUMMARY_TAGS, DROP, keepLinks = false, baseUri = "")
        return truncate(cleaned, maxChars)
    }

    /** Substack article body. Links keep their http(s) href (the UI then makes them reader-only or inert). */
    fun substack(raw: String?, baseUri: String): String {
        if (raw.isNullOrBlank()) return ""
        return clean(raw, SUBSTACK_TAGS, SUBSTACK_DROP + "img", keepLinks = true, baseUri = baseUri)
    }

    private fun clean(raw: String, tags: Array<String>, drop: List<String>, keepLinks: Boolean, baseUri: String): String {
        val doc: Document = Jsoup.parseBodyFragment(raw, baseUri)
        // A YouTube embed becomes a plain link, which the app opens in its own player.
        for (frame in doc.select("iframe[src]")) {
            val id = app.readingroom.youtube.YoutubeLinks.videoId(frame.absUrl("src").ifEmpty { frame.attr("src") }) ?: continue
            frame.replaceWith(app.readingroom.youtube.YoutubeLinks.linkParagraph(id))
        }
        // Feed summaries unwrap ordinary links but keep YouTube ones.
        if (!keepLinks) doc.select("a").forEach { if (app.readingroom.youtube.YoutubeLinks.videoId(it.attr("href")) == null) it.unwrap() }
        doc.select(drop.joinToString(",")).remove()
        for ((from, to) in HEADING_MAP) doc.select(from).forEach { it.tagName(to) }
        val safelist = Safelist.none().addTags(*tags)
        if (keepLinks || doc.select("a[href]").isNotEmpty()) {
            safelist.addAttributes("a", "href").addProtocols("a", "href", "http", "https")
        }
        val out = Document.OutputSettings().prettyPrint(false)
        val html = Jsoup.clean(doc.body().html(), baseUri, safelist, out).trim()
        return if (Jsoup.parseBodyFragment(html).text().isBlank()) "" else html
    }

    /** Cap on stored size, cutting at top-level node boundaries rather than mid-tag. */
    private fun truncate(html: String, maxChars: Int): String {
        if (html.length <= maxChars) return html
        val body = Jsoup.parseBodyFragment(html).body()
        body.ownerDocument()?.outputSettings()?.prettyPrint(false)
        val sb = StringBuilder()
        for (node in body.childNodes()) {
            val piece = node.outerHtml()
            if (piece.length > maxChars) {
                val text = if (node is TextNode) node.text() else (node as? org.jsoup.nodes.Element)?.text().orEmpty()
                sb.append("<p>").append(ArticleEsc.esc(text.take(maxChars))).append("&hellip;</p>")
                break
            }
            if (sb.isNotEmpty() && sb.length + piece.length > maxChars) {
                sb.append("<p><em>(truncated)</em></p>")
                break
            }
            sb.append(piece)
        }
        return sb.toString().trim()
    }

    private object ArticleEsc {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}
