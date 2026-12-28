package app.readingroom.youtube

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Element

/** Recognises links to a single YouTube video (watch, youtu.be, embed, shorts, live). Pure, so it is unit-testable. */
object YoutubeLinks {
    private val HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtube-nocookie.com", "www.youtube-nocookie.com")
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** The 11-character video id, or null when [url] is not a link to one video. */
    fun videoId(url: String?): String? {
        val t = url?.trim().orEmpty()
        if (t.isEmpty()) return null
        val u = (if (t.startsWith("//")) "https:$t" else t).toHttpUrlOrNull() ?: return null
        val host = u.host.lowercase()
        val id = when {
            host == "youtu.be" || host == "www.youtu.be" -> u.pathSegments.firstOrNull()
            host in HOSTS -> {
                val seg = u.pathSegments
                when (seg.firstOrNull()) {
                    "watch" -> u.queryParameter("v")
                    "embed", "shorts", "live", "v" -> seg.getOrNull(1)
                    else -> null
                }
            }
            else -> null
        }
        return id?.takeIf { ID.matches(it) }
    }

    fun watchUrl(id: String) = "https://www.youtube.com/watch?v=$id"

    fun playlistUrl(id: String) = "https://www.youtube.com/playlist?list=$id"

    /** What a YouTube embed is replaced with in article HTML: a paragraph holding a plain link. */
    fun linkParagraph(id: String): Element = Element("p").apply { appendElement("a").attr("href", watchUrl(id)).text("▶ Watch video") }
}
