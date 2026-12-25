package app.readingroom.reader

import app.readingroom.data.prefs.AppPrefs
import app.readingroom.data.sources.Sources
import app.readingroom.data.sources.SourcesRepository
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder

/**
 * Which hosts the reader may open (port of reader.py's allowlist).
 *
 * Allowed: the host of every feed URL in sources, each Substack author's host, the optional
 * "reader_hosts" list, and Substack custom domains learned from the feed redirect. Hosts are NOT
 * derived from stored item URLs: a feed controls those, so deriving from them would let any feed
 * allowlist an arbitrary site by linking to it.
 */
object ReaderHosts {
    /** Browsers strip ASCII control characters and whitespace inside URLs; so must the check. */
    private val CTRL = Regex("[\\u0000-\\u0020\\u007f]")
    private val HOSTNAME = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")
    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    /** Substack authors with a dot are custom domains, not `<slug>.substack.com`. */
    fun substackHost(author: String): String = if ('.' in author) author.lowercase() else "${author.lowercase()}.substack.com"

    fun substackFeedUrl(author: String): String = "https://${substackHost(author)}/feed"

    fun derive(sources: Sources, extra: Collection<String> = emptyList(), dynamic: Map<String, String> = emptyMap()): Set<String> {
        val hosts = linkedSetOf<String>()
        fun add(h: String?) {
            val v = h?.trim()?.lowercase()?.trimEnd('.').orEmpty()
            if (v.isNotEmpty()) hosts += v
        }
        for (feed in sources.news + sources.papers + sources.blogs) add(feed.url.toHttpUrlOrNull()?.host)
        for (author in sources.substack) add(substackHost(author))
        sources.readerHosts.forEach(::add)
        extra.forEach(::add)
        for ((author, host) in dynamic) if (author in sources.substack) add(host)
        return hosts
    }

    fun cleanHost(host: String?): String {
        val h = host?.trim()?.lowercase()?.trimEnd('.').orEmpty()
        if (h.length > 253 || !HOSTNAME.matches(h) || IPV4.matches(h)) return ""
        return h
    }

    fun hostAllowed(host: String?, allowed: Set<String>): Boolean {
        val h = host?.lowercase()?.trimEnd('.').orEmpty()
        if (h.isEmpty()) return false
        if (h in allowed) return true
        if (h.startsWith("www.") && h.removePrefix("www.") in allowed) return true
        return "www.$h" in allowed
    }

    /**
     * The absolute http(s) URL (fragment dropped) if `href` points at an allowed host, else null.
     * Resolved against [baseUrl] the way a browser would.
     */
    fun readerTarget(href: String?, baseUrl: String, allowed: Set<String>): String? {
        val cleaned = CTRL.replace(href?.trim().orEmpty(), "").replace('\\', '/')
        if (cleaned.isEmpty()) return null
        val resolved: HttpUrl = baseUrl.toHttpUrlOrNull()?.resolve(cleaned) ?: cleaned.toHttpUrlOrNull() ?: return null
        if (resolved.username.isNotEmpty() || resolved.password.isNotEmpty()) return null
        if (!hostAllowed(resolved.host, allowed)) return null
        return resolved.newBuilder().fragment(null).build().toString()
    }

    const val LINK_SCHEME = "rrread"

    /** Link form placed inside reader HTML; the WebView client turns it into in-app navigation. */
    fun inAppLink(absoluteUrl: String): String = "$LINK_SCHEME://open?u=" + URLEncoder.encode(absoluteUrl, "UTF-8")
}

/** The live allowlist: sources + user setting + Substack custom domains learned during sync. */
class ReaderAllowlist(private val prefs: AppPrefs, private val sources: SourcesRepository) {
    private val mapSer = MapSerializer(String.serializer(), String.serializer())
    private val json = Json { ignoreUnknownKeys = true }

    fun allowed(): Set<String> = ReaderHosts.derive(sources.current, dynamic = dynamic())

    private fun dynamic(): Map<String, String> {
        val raw = prefs.dynamicReaderHosts
        if (raw.isBlank()) return emptyMap()
        return try {
            json.decodeFromString(mapSer, raw).mapNotNull { (a, h) -> ReaderHosts.cleanHost(h).takeIf { it.isNotEmpty() }?.let { a to it } }.toMap()
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun next(author: String, host: String?): Map<String, String> {
        val map = dynamic().toMutableMap()
        val h = ReaderHosts.cleanHost(host)
        if (h.isEmpty() || h == ReaderHosts.substackHost(author)) map.remove(author) else map[author] = h
        return map
    }

    /** Memory-only check so the ingest cycle can skip a write when nothing changed. */
    fun substackHostChanged(author: String, host: String?): Boolean = next(author, host) != dynamic()

    fun recordSubstackHost(author: String, host: String?) {
        val updated = next(author, host)
        if (updated != dynamic()) prefs.dynamicReaderHosts = json.encodeToString(mapSer, updated)
    }
}
