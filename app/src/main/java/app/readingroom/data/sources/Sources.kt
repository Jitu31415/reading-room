package app.readingroom.data.sources

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

/** Same shape as the web app's sources.json, plus an optional per-feed `tab` (news tabs). */
@Serializable
data class Feed(val name: String, val url: String, val tab: String? = null)

@Serializable
data class Sources(
    val youtube: Map<String, List<String>> = emptyMap(),
    val substack: List<String> = emptyList(),
    val news: List<Feed> = emptyList(),
    val papers: List<Feed> = emptyList(),
    val blogs: List<Feed> = emptyList(),
    @SerialName("reader_hosts") val readerHosts: List<String> = emptyList(),
) {
    /** Tab label -> source names. Feeds without a `tab` land in "country" (the web app's default tab). */
    fun newsTabs(): Map<String, List<String>> = news.groupBy({ it.tab ?: DEFAULT_NEWS_TAB }, { it.name })

    fun youtubeTabs(): List<String> = youtube.keys.toList()

    companion object {
        const val DEFAULT_NEWS_TAB = "country"
    }
}

object SourcesJson {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    internal val CHANNEL_ID = Regex("^UC[A-Za-z0-9_-]{22}$")
    internal val SUBSTACK_SLUG = Regex("^[A-Za-z0-9.-]+$")

    /** "https://x.substack.com/p/..", "x.substack.com" or "x" -> "x"; any other domain stays a domain (custom-domain publication). */
    fun normalizeSubstack(input: String): String {
        val t = input.trim().trimEnd('/')
        val host = if ('/' in t || "://" in t) (if ("://" in t) t else "https://$t").toHttpUrlOrNull()?.host ?: return t else t
        val h = host.lowercase()
        return if (h.endsWith(".substack.com")) h.removeSuffix(".substack.com").substringAfterLast('.') else h.removePrefix("www.").takeIf { '.' in it } ?: h
    }

    fun parse(raw: String): Sources = json.decodeFromString(Sources.serializer(), raw)

    /** Addresses that shipped before 1.6 but were web pages, not feeds, and the paper's real feed. */
    private val MOVED = mapOf(
        "https://www.thedailystar.net/frontpage/" to "https://www.thedailystar.net/news/rss.xml",
        "https://www.tbsnews.net/" to "https://www.tbsnews.net/top-news/rss.xml",
    )

    /** Points untouched copies of those old addresses at the working feed; everything else stays as the user has it. */
    fun repair(s: Sources): Sources =
        if (s.news.none { it.url in MOVED }) s else s.copy(news = s.news.map { f -> MOVED[f.url]?.let { f.copy(url = it) } ?: f })

    /** null when the text is a usable sources file; otherwise a message for the editor. */
    fun validate(raw: String): String? {
        val s = try {
            parse(raw)
        } catch (e: Exception) {
            return "Not valid JSON: ${e.message?.lineSequence()?.firstOrNull() ?: e.javaClass.simpleName}"
        }
        for ((category, ids) in s.youtube) {
            if (category.isBlank()) return "A YouTube category has an empty name."
            ids.firstOrNull { !CHANNEL_ID.matches(it) }?.let { return "\"$it\" in \"$category\" is not a YouTube channel id (UC + 22 characters)." }
        }
        s.substack.firstOrNull { !SUBSTACK_SLUG.matches(it) }?.let { return "\"$it\" is not a valid Substack author." }
        for ((group, feeds) in listOf("news" to s.news, "papers" to s.papers, "blogs" to s.blogs)) {
            feeds.firstOrNull { it.name.isBlank() || !(it.url.startsWith("http://") || it.url.startsWith("https://")) }
                ?.let { return "A feed in \"$group\" needs a name and an http(s) URL: ${it.name.ifBlank { it.url }}" }
            val dup = feeds.groupBy { it.name }.entries.firstOrNull { it.value.size > 1 }
            if (dup != null) return "Two feeds in \"$group\" are both named \"${dup.key}\"."
        }
        return null
    }
}

/**
 * The editable sources file. First launch copies the bundled default (assets/sources.json) into
 * app storage; from then on the in-app editor owns it.
 */
class SourcesRepository(private val context: Context) {
    private val file = File(context.filesDir, "sources.json")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Sources> = _state.asStateFlow()

    val current: Sources get() = _state.value

    fun raw(): String = file.takeIf { it.exists() }?.readText() ?: bundled()

    /** Returns an error message, or null when saved. */
    fun save(raw: String): String? {
        SourcesJson.validate(raw)?.let { return it }
        val tmp = File(file.parentFile, "sources.json.tmp")
        tmp.writeText(raw)
        if (!tmp.renameTo(file)) {
            file.writeText(raw)
            tmp.delete()
        }
        _state.value = SourcesJson.parse(raw)
        return null
    }

    /** Applies [transform] to the current sources and saves. Returns an error message, or null when saved. */
    fun update(transform: (Sources) -> Sources): String? =
        save(SourcesJson.json.encodeToString(Sources.serializer(), transform(current)))

    fun reset() {
        save(bundled())
    }

    private fun bundled(): String =
        context.assets.open("sources.json").bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun load(): Sources {
        val text = if (file.exists()) file.readText() else bundled().also { file.writeText(it) }
        return try {
            val saved = SourcesJson.parse(text)
            SourcesJson.repair(saved).also {
                if (it != saved) file.writeText(SourcesJson.json.encodeToString(Sources.serializer(), it))
            }
        } catch (e: Exception) {
            SourcesJson.parse(bundled())
        }
    }
}
