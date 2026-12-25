package app.readingroom.reader

import app.readingroom.data.prefs.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Result of opening a link in the reader view. */
sealed interface ReaderResult {
    data class Ok(val article: Article, val finalUrl: String, val full: Boolean) : ReaderResult
    data class Failed(val message: String) : ReaderResult
}

class ReaderService(private val allowlist: ReaderAllowlist, private val prefs: AppPrefs) {

    suspend fun read(url: String, full: Boolean): ReaderResult = withContext(Dispatchers.IO) {
        val u = url.trim()
        if (u.isEmpty() || u.length > ReaderFetch.MAX_URL_LEN) return@withContext ReaderResult.Failed("That address is not valid.")
        try {
            val allowed = allowlist.allowed()
            val (finalUrl, data) = ReaderFetch.fetch(u, allowed)
            val article = ReaderExtract.extract(data, finalUrl, allowed, full, Trim.of(prefs.readerTrim.value))
            ReaderResult.Ok(article, finalUrl, full)
        } catch (e: ReaderError) {
            ReaderResult.Failed(e.message)
        } catch (e: Exception) {
            ReaderResult.Failed("This page could not be read.")
        }
    }

    /** True if the app may open [url] in the reader (used to decide whether to show the button). */
    fun canOpen(url: String?, baseUrl: String = "https://invalid.invalid/"): String? =
        ReaderHosts.readerTarget(url, baseUrl, allowlist.allowed())

    companion object {
        fun readerPageHtml(r: ReaderResult.Ok, t: app.readingroom.ui.theme.Tokens, fontSize: Int): String {
            val a = r.article
            val host = r.finalUrl.toHttpUrlOrNull()?.host.orEmpty()
            val minutes = if (a.words >= 150) "${maxOf(1, Math.round(a.words / 220.0).toInt())} min read" else ""
            val meta = listOf(a.author, a.published, minutes).filter { it.isNotEmpty() }.joinToString(" · ")
            val note = if (!r.full && a.textLen < 400) "Very little text was found. Try “Full page” from the menu." else ""
            return ArticleHtml.page(t, fontSize, a.site, a.title, meta, a.bodyHtml, note = note, footer = "Source: $host", lang = a.lang)
        }
    }
}
