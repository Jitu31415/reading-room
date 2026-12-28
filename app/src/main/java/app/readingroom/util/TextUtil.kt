package app.readingroom.util

import org.jsoup.Jsoup

object TextUtil {
    /** Plain-text card excerpt from the start of an HTML body. Empty when there is no text. */
    fun excerpt(html: String?, maxChars: Int = 220): String {
        if (html.isNullOrBlank()) return ""
        val text = Jsoup.parseBodyFragment(html).text().replace(Regex("\\s+"), " ").trim()
        if (text.length <= maxChars) return text
        val cut = text.substring(0, maxChars)
        val space = cut.lastIndexOf(' ')
        return (if (space > maxChars / 2) cut.substring(0, space) else cut).trimEnd(',', ';', ':', '.', ' ') + "…"
    }

    /** What the share sheet sends: the title on its own line, then the link. Just the link when there is no title. */
    fun shareText(title: String, url: String): String =
        listOf(title.replace(Regex("\\s+"), " ").trim(), url.trim()).filter { it.isNotEmpty() }.distinct().joinToString("\n")

    /** Escapes LIKE wildcards; pair with `ESCAPE '\'` in the SQL. */
    fun likeEscape(s: String): String = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /** Search terms: whitespace-separated, lower-cased, capped so a pasted paragraph cannot build a huge query. */
    fun terms(query: String, maxTerms: Int = 6): List<String> =
        query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(maxTerms).map { it.take(60) }

    fun formatDuration(seconds: Long?): String {
        if (seconds == null || seconds < 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}
