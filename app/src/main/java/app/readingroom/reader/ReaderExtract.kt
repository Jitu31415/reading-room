package app.readingroom.reader

import app.readingroom.youtube.YoutubeLinks
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

data class Article(
    val title: String,
    val bodyHtml: String,
    val textLen: Int,
    val words: Int,
    val site: String,
    val author: String,
    val published: String,
    val lang: String,
)

enum class Trim { LIGHT, STRICT;
    companion object { fun of(name: String?) = if (name.equals("strict", true)) STRICT else LIGHT }
}

/**
 * Stripped-down article extraction (port of reader.py `extract`).
 *
 * The result contains only a small set of text/image tags. Every link is either rewritten to an
 * in-app `rrread://` link (when its host is an allowed source) or made inert, so the WebView
 * never needs to leave this app.
 *
 *  LIGHT  removes only high-confidence junk (ad containers, consent/modal overlays, tracking
 *         images, stand-alone "Share" labels, "The post X appeared first on Y" lines).
 *  STRICT also removes related/share/comment/newsletter blocks by class name, link-dense blocks,
 *         hidden elements, call-to-action lines, and any nav/aside/footer.
 *  full   (the "Full page" view) is the whole page minus ads and hidden elements.
 */
object ReaderExtract {
    private const val MIN_TEXT = 400

    private val DROP_ALWAYS = listOf(
        "script", "style", "noscript", "svg", "iframe", "frame", "frameset", "object", "embed", "video",
        "audio", "canvas", "form", "button", "input", "select", "textarea", "dialog", "template", "source",
        "link", "meta", "base", "ins", "fencedframe",
    )
    private val ALLOWED_TAGS = setOf(
        "p", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "dl", "dt", "dd", "blockquote", "pre", "code",
        "em", "strong", "b", "i", "u", "sub", "sup", "br", "hr", "small", "mark", "abbr", "cite", "time",
        "figure", "figcaption", "table", "thead", "tbody", "tfoot", "tr", "th", "td", "a", "img", "div",
    )
    private val TEXT_BLOCKS = "p, div, li, h2, h3, h4, h5, h6, figcaption, dt, dd, small, cite"
    private val PRUNABLE = "p, div, li, ul, ol, figure, blockquote, h2, h3, h4, h5, h6, figcaption, pre, dl"
    private val IMG_SOURCES = listOf("src", "data-src", "data-lazy-src", "data-original")

    // Class/id TOKENS (split on non-alphanumerics and camelCase), not substrings:
    // "ad" must hit "article-ad-slot" and "adSlot" but not "header", "read" or "shadow".
    private val AD_TOKENS = setOf(
        "ad", "ads", "adv", "advert", "advertisement", "advertising", "adslot", "adsbygoogle", "adunit",
        "sponsor", "sponsors", "sponsored", "promoted", "dfp", "taboola", "outbrain", "googlead",
    )
    private val NOISE_TOKENS = AD_TOKENS + setOf(
        "promo", "promotion", "newsletter", "signup", "subscribe", "subscription", "paywall", "share", "sharing",
        "social", "related", "recommended", "recommendation", "trending", "comments", "comment", "cookie",
        "cookies", "consent", "gdpr", "popup", "modal", "sidebar", "breadcrumb", "breadcrumbs", "widget",
        "widgets", "donate", "donation", "toolbar", "skip", "print",
    )
    private val OVERLAY_TOKENS = setOf("cookie", "cookies", "consent", "gdpr", "popup", "modal")
    private val LIGHT_TOKENS = AD_TOKENS + OVERLAY_TOKENS
    private val LIGHT_ROLES = setOf("dialog", "alertdialog")
    private val NOISE_ROLES = setOf("complementary", "banner", "navigation", "contentinfo", "dialog", "alertdialog", "search", "toolbar")

    private val I = RegexOption.IGNORE_CASE
    private val AD_SRC_LIGHT = Regex("doubleclick|googlesyndication|adservice|adsystem|scorecardresearch|facebook\\.com/tr|outbrain|taboola", I)
    private val AD_ALT_LIGHT = setOf("advertisement", "advert", "ad", "sponsored")
    private val AD_SRC = Regex("doubleclick|googlesyndication|adservice|adsystem|/ads?/|pixel|scorecardresearch|facebook\\.com/tr|outbrain|taboola|analytics|beacon|tracker", I)
    private val SR_ONLY = Regex("sr-only|screen-reader-text|visually-?hidden|assistive-text", I)
    private val HIDDEN_STYLE = Regex("display\\s*:\\s*none|visibility\\s*:\\s*hidden", I)
    private val CAMEL = Regex("(?<=[a-z0-9])(?=[A-Z])")
    private val ALNUM = Regex("[a-z0-9]+")

    private val LIGHT_LABEL = Regex(
        """^(sponsored by .{1,40}|share( this( article| story| post| page)?)?|tweet|email|print|save|back to top|skip( to (main )?content)?)$""",
    )
    private val SAFE_BOILER = Regex(
        """^(the post .{1,200} appeared first on\b|all rights reserved|©|copyright (©|\(c\)|\d{4}))""",
    )
    private val AD_LABEL = Regex(
        """^(advertisement|advertising|advertorial|sponsored( content| post)?|promoted( content)?|paid (content|post)|scroll to continue( reading)?|story continues( below)?( advertisement)?|advertisement\s*[-–—]\s*scroll to continue( reading)?|continue reading below)$""",
    )
    private val LABEL_ONLY = Regex(
        """^(sponsored by .{1,40}|ads?|related( (stories|articles|reading|posts|content|coverage|topics))?|more (stories|from .{1,40}|on this topic|like this)|recommended( for you)?|trending( now| stories)?|share( this( article| story| post| page)?)?|tweet|email|print|save|(\d+ )?comments?|read more|read also|also read|continue reading|newsletter|subscribe|sign up|follow us|listen|listen to this article|skip( to (main )?content)?|back to top|top|see also|you may also like)$""",
    )
    private val CTA_PREFIX = Regex(
        """^(sign ?up (for|to|now|today)\b|subscribe (to|now|today|for)\b|follow us\b|get (our|the) (latest|newsletter|best|daily|weekly|free)\b|join (our|the) (newsletter|mailing list|community)\b|download (our|the) (free )?app\b|click here (to|for)\b|scroll to continue\b|story continues\b|continue reading\b|read more:|read also:|also read:|related:|related (stories|articles|reading)\b|the post .{1,200} appeared first on\b|this (article|story) (was )?(originally )?(published|appeared) (in|on|at)\b|all rights reserved|©|copyright (©|\(c\)|\d{4})|we use cookies|this (site|website) uses cookies|(accept|manage) (all )?cookies|support (our|independent) (journalism|work|reporting)\b|become a (member|subscriber|supporter)\b)""",
    )
    private val SEP = Regex("""\s[|–—·•]\s|\s-\s""")
    private val CTRL = Regex("[\\u0000-\\u0020\\u007f]")

    fun extract(data: ByteArray, pageUrl: String, allowed: Set<String>, full: Boolean = false, trim: Trim = Trim.LIGHT): Article {
        val doc: Document = Jsoup.parse(ByteArrayInputStream(data), null, pageUrl)
        doc.outputSettings().prettyPrint(false)
        val host = pageUrl.toHttpUrlOrNull()?.host.orEmpty()
        val meta = pageMeta(doc, host)

        for (frame in doc.select("iframe[src]")) { // YouTube embeds become links the app opens in its own player
            val id = YoutubeLinks.videoId(frame.absUrl("src").ifEmpty { frame.attr("src") }) ?: continue
            frame.replaceWith(YoutubeLinks.linkParagraph(id))
        }
        doc.select(DROP_ALWAYS.joinToString(",")).remove()
        doc.allElements.filter { it.tagName().startsWith("amp-") }.forEach { it.remove() }

        val mode = if (full) "full" else trim.name.lowercase()
        val container: Element = when {
            full -> doc.body()
            trim == Trim.STRICT -> {
                doc.select("nav, aside, footer").remove()
                pickContainer(doc)
            }
            else -> pickContainer(doc).also { c ->
                // Site chrome only needs dropping when we fell back to a wide container. Inside an
                // <article>, asides/footers/navs are pull quotes, author notes and pagination.
                if (c.tagName() != "article") c.select("nav, aside, footer").remove()
            }
        }

        removeNoise(container, mode)
        if (mode == "strict") removeLinkDense(container)
        val title = chooseTitle(meta.title, container, host)

        for (tag in container.allElements.toList()) {
            if (tag === container || tag.parent() == null) continue
            if (tag.tagName() == "h1") tag.tagName("h2") // the page header carries the only h1
            val name = tag.tagName()
            when {
                name !in ALLOWED_TAGS -> tag.unwrap()
                name == "a" -> cleanAnchor(tag, pageUrl, allowed)
                name == "img" -> cleanImg(tag, pageUrl, mode)
                name == "td" || name == "th" -> {
                    val keep = tag.attributes().asList().filter { it.key == "colspan" || it.key == "rowspan" }.associate { it.key to it.value }
                    tag.wipe(); keep.forEach { (k, v) -> tag.attr(k, v) }
                }
                else -> {
                    val keepId = tag.id()
                    tag.wipe()
                    if (keepId.isNotEmpty()) tag.attr("id", frag(keepId))
                }
            }
        }

        stripBoilerplate(container, mode)
        dropTitleDuplicates(container, title, mode)
        pruneEmpty(container)
        markLede(container)

        val text = container.text()
        return Article(
            title = title,
            bodyHtml = container.html(),
            textLen = text.length,
            words = text.split(Regex("\\s+")).count { it.isNotEmpty() },
            site = meta.site, author = meta.author, published = meta.published, lang = meta.lang,
        )
    }

    // ---- container + metadata ------------------------------------------------------------

    private fun pickContainer(doc: Document): Element {
        var best: Element? = null
        var bestLen = 0
        for (art in doc.select("article")) {
            val n = art.text().length
            if (n > bestLen) { best = art; bestLen = n }
        }
        if (best != null && bestLen >= MIN_TEXT) return best
        for (sel in listOf("main", "[role=main]", "#content", "#main", ".entry-content", ".post-content", ".article-body")) {
            val el = doc.selectFirst(sel)
            if (el != null && el.text().length >= MIN_TEXT) return el
        }
        return doc.body()
    }

    private class Meta(val title: String, val site: String, val author: String, val published: String, val lang: String)

    private fun metaContent(doc: Document, attr: String, value: String): String =
        doc.selectFirst("meta[$attr=$value]")?.attr("content")?.trim().orEmpty()

    private fun fmtDate(value: String): String {
        val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(value) ?: return ""
        return try {
            val d = LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${d.year}"
        } catch (e: Exception) {
            ""
        }
    }

    private fun pageMeta(doc: Document, host: String): Meta {
        var title = metaContent(doc, "property", "og:title")
        if (title.isEmpty()) title = doc.title().trim()
        val site = metaContent(doc, "property", "og:site_name").ifEmpty { host.removePrefix("www.") }
        var author = metaContent(doc, "name", "author")
        if (author.isEmpty() || author.lowercase().startsWith("http") || author.length > 80) author = ""
        var published = ""
        for ((a, v) in listOf("property" to "article:published_time", "itemprop" to "datePublished", "name" to "date", "name" to "pubdate")) {
            published = fmtDate(metaContent(doc, a, v))
            if (published.isNotEmpty()) break
        }
        if (published.isEmpty()) published = fmtDate(doc.selectFirst("time[datetime]")?.attr("datetime").orEmpty())
        var lang = doc.selectFirst("html")?.attr("lang")?.trim().orEmpty()
        if (!Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$").matches(lang)) lang = "en"
        return Meta(title, site.take(80), author, published, lang)
    }

    private fun chooseTitle(metaTitle: String, container: Element, host: String): String {
        container.selectFirst("h1")?.let { h1 ->
            val t = h1.text().trim()
            if (t.length in 8..220) return t
        }
        return trimSiteSuffix(metaTitle).ifEmpty { host }
    }

    private fun trimSiteSuffix(title: String): String {
        val parts = title.split(SEP).map { it.trim() }.filter { it.isNotEmpty() }
        return parts.maxByOrNull { it.length } ?: title.trim()
    }

    // ---- noise removal -------------------------------------------------------------------

    private fun attrTokens(tag: Element): Pair<Set<String>, String> {
        val raw = CAMEL.replace(tag.className() + " " + tag.id(), " ").lowercase()
        return ALNUM.findAll(raw).map { it.value }.toSet() to raw
    }

    private fun isHidden(tag: Element): Boolean =
        tag.hasAttr("hidden") || tag.attr("aria-hidden").equals("true", true) || HIDDEN_STYLE.containsMatchIn(tag.attr("style"))

    private fun removeNoise(container: Element, mode: String) {
        val tokens: Set<String>
        val roles: Set<String>
        val dropHidden: Boolean
        val srOnly: Boolean
        when (mode) {
            "strict" -> { tokens = NOISE_TOKENS; roles = NOISE_ROLES; dropHidden = true; srOnly = true }
            "full" -> { tokens = AD_TOKENS; roles = emptySet(); dropHidden = true; srOnly = false }
            else -> { tokens = LIGHT_TOKENS; roles = LIGHT_ROLES; dropHidden = false; srOnly = true }
        }
        for (tag in container.allElements.toList()) {
            if (tag === container) continue
            if (dropHidden && isHidden(tag)) { tag.remove(); continue }
            val (toks, raw) = attrTokens(tag)
            when {
                toks.any { it in tokens } -> tag.remove()
                (srOnly && SR_ONLY.containsMatchIn(raw)) || (roles.isNotEmpty() && tag.attr("role").lowercase() in roles) -> tag.remove()
                tag.attributes().any { it.key.startsWith("data-ad") || it.key.startsWith("data-google") || it.key.startsWith("data-dfp") } -> tag.remove()
            }
        }
    }

    /** Blocks that are mostly links ("more stories", tag clouds). A list whose links are all in-page anchors is a table of contents: kept. */
    private fun linkDense(tag: Element): Boolean {
        val anchors = tag.select("a")
        if (anchors.size < 3) return false
        if (anchors.all { it.attr("href").startsWith("#") }) return false
        val total = tag.text().length
        if (total == 0) return true
        val linkText = anchors.sumOf { it.text().length }
        return linkText.toDouble() / total > 0.8 && linkText.toDouble() / anchors.size < 80
    }

    private fun removeLinkDense(container: Element) {
        for (tag in container.select("ul, ol, div, section, p, table").toList()) {
            if (tag !== container && tag.parent() != null && linkDense(tag)) tag.remove()
        }
    }

    // ---- cleaning ------------------------------------------------------------------------

    private fun Element.wipe() {
        attributes().asList().map { it.key }.forEach { removeAttr(it) }
    }

    private fun resolve(pageUrl: String, raw: String): HttpUrl? {
        val cleaned = CTRL.replace(raw, "").replace('\\', '/')
        return pageUrl.toHttpUrlOrNull()?.resolve(cleaned)
    }

    private fun cleanImg(tag: Element, pageUrl: String, mode: String) {
        var src = ""
        for (attr in IMG_SOURCES) {
            val c = tag.attr(attr).trim()
            if (c.isNotEmpty() && !c.lowercase().startsWith("data:")) { src = c; break }
        }
        val alt = tag.attr("alt")
        val tiny = listOf("width", "height").any { k -> tag.attr(k).trim().toIntOrNull()?.let { it <= 3 } == true }
        tag.wipe()
        val url = if (src.isNotEmpty()) resolve(pageUrl, src) else null
        val adLike = if (mode == "strict") AD_SRC.containsMatchIn(src) || "advert" in alt.lowercase()
        else AD_SRC_LIGHT.containsMatchIn(src) || alt.trim().lowercase() in AD_ALT_LIGHT
        if (url == null || tiny || adLike) { tag.remove(); return }
        tag.attr("src", url.newBuilder().scheme("https").build().toString())
        tag.attr("alt", alt); tag.attr("loading", "lazy"); tag.attr("decoding", "async")
    }

    /** Ids from the source page are kept (so tables of contents and footnotes still jump) but prefixed to avoid collisions. */
    private fun frag(value: String): String {
        val decoded = try { URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") } catch (e: IllegalArgumentException) { value }
        return "r-" + Regex("[^\\w.:-]").replace(decoded, "-")
    }

    private fun cleanAnchor(tag: Element, pageUrl: String, allowed: Set<String>) {
        val href = tag.attr("href").trim()
        if (href.startsWith("#") && href.length > 1) {
            tag.wipe(); tag.attr("href", "#" + frag(href.substring(1))); return
        }
        YoutubeLinks.videoId(resolve(pageUrl, href)?.toString())?.let { id ->
            tag.wipe(); tag.attr("href", YoutubeLinks.watchUrl(id)); return
        }
        val target = resolve(pageUrl, href)
        val base = pageUrl.toHttpUrlOrNull()
        if (target != null && base != null && target.fragment != null &&
            target.newBuilder().fragment(null).build() == base.newBuilder().fragment(null).build()
        ) { // an absolute URL pointing back into this same article
            tag.wipe(); tag.attr("href", "#" + frag(target.fragment!!)); return
        }
        val via = ReaderHosts.readerTarget(href, pageUrl, allowed)
        tag.wipe()
        if (via != null) {
            tag.attr("href", ReaderHosts.inAppLink(via))
        } else {
            tag.tagName("span"); tag.addClass("blocked-link"); tag.attr("title", "Not one of your sources")
        }
    }

    private fun norm(text: String): String =
        text.trim().lowercase().replace(Regex("\\s+"), " ").trim { it in " :-–—.…»›→|•" }

    /** Short elements that are only a label, or open with an unmistakable call to action. */
    private fun stripBoilerplate(container: Element, mode: String) {
        for (tag in container.select(TEXT_BLOCKS).toList()) {
            if (tag === container || tag.parent() == null) continue
            val text = tag.text()
            if (text.isEmpty() || text.length > 200) continue
            val n = norm(text)
            val drop = when {
                AD_LABEL.containsMatchIn(n) -> true
                mode == "strict" -> LABEL_ONLY.containsMatchIn(n) || CTA_PREFIX.containsMatchIn(n)
                mode == "light" -> LIGHT_LABEL.containsMatchIn(n) || SAFE_BOILER.containsMatchIn(n)
                else -> false
            }
            if (drop) tag.remove()
        }
    }

    /** The page header already shows the title; drop the body's own copy. Light mode needs a near-identical heading. */
    private fun dropTitleDuplicates(container: Element, title: String, mode: String) {
        val t = norm(title)
        for (h in container.select("h1, h2, h3").take(3)) {
            val hn = norm(h.text())
            if (hn.isEmpty()) continue
            if (hn == t) {
                h.remove()
            } else if (hn.length >= 8 && (hn in t || t in hn)) {
                val ratio = minOf(hn.length, t.length).toDouble() / maxOf(hn.length, t.length)
                if (mode == "strict" || ratio >= 0.85) h.remove()
            }
        }
    }

    private fun pruneEmpty(container: Element) {
        repeat(3) {
            for (tag in container.select(PRUNABLE).toList()) {
                if (tag.parent() != null && tag.text().isBlank() && tag.selectFirst("img") == null) tag.remove()
            }
        }
        // Collapse runs of <br>/<hr>, and trim them from both ends.
        for (tag in container.select("br, hr").toList()) {
            var sib: Node? = tag.previousSibling()
            while (sib is TextNode && sib.isBlank) sib = sib.previousSibling()
            if (sib is Element && sib.tagName() == tag.tagName()) tag.remove()
        }
        for (first in listOf(true, false)) {
            while (true) {
                val kids = container.childNodes().filter { it is Element || (it is TextNode && !it.isBlank) }
                val node = (if (first) kids.firstOrNull() else kids.lastOrNull()) ?: break
                if (node is Element && (node.tagName() == "br" || node.tagName() == "hr")) node.remove() else break
            }
        }
    }

    private fun markLede(container: Element) {
        for (p in container.select("p")) {
            val text = p.text()
            if (text.length >= 120) {
                val c = text[0]
                if (c.code < 128 && c.isLetter()) p.addClass("lede")
                return
            }
        }
    }

    /** Stored `<a>` tags (Substack bodies): same link policy as the reader, for already-sanitised HTML. */
    fun rewriteLinks(html: String, baseUrl: String, allowed: Set<String>): String {
        val doc = Jsoup.parseBodyFragment(html)
        doc.outputSettings().prettyPrint(false)
        for (a in doc.select("a")) {
            val href = a.attr("href")
            if (href.startsWith("#")) continue
            YoutubeLinks.videoId(href)?.let { id -> a.wipe(); a.attr("href", YoutubeLinks.watchUrl(id)); continue }
            val via = ReaderHosts.readerTarget(href, baseUrl, allowed)
            a.wipe()
            if (via != null) a.attr("href", ReaderHosts.inAppLink(via))
            else { a.tagName("span"); a.addClass("blocked-link"); a.attr("title", "Not one of your sources") }
        }
        return doc.body().html()
    }
}
