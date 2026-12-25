package app.readingroom.net

import app.readingroom.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One shared OkHttp stack for feeds, the reader and NewPipeExtractor. */
object Http {
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"

    /**
     * Feeds are asked for under the app's own name: some sites refuse a client that claims to be a
     * desktop browser but does not behave like one (Wait But Why answers 403 to [USER_AGENT]).
     */
    const val FEED_USER_AGENT = "ReadingRoom/${BuildConfig.VERSION_NAME} (Android feed reader; +https://github.com/Jitu31415/reading-room)"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** Redirects are followed by hand where each hop must be validated (reader) or observed (Shorts probe). */
    val noRedirect: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * For video and audio: no limit on a whole transfer, because the player reads only as fast as it plays,
     * and more patience than [client], because on a slow connection a late answer still beats giving up.
     */
    val streaming: OkHttpClient = client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    /**
     * Feeds are fetched over HTTPS only (the manifest forbids cleartext). A feed written as
     * http:// is upgraded; if its host has no HTTPS the fetch fails with a clear error.
     */
    fun upgrade(url: String): String = if (url.startsWith("http://", ignoreCase = true)) "https://" + url.substring(7) else url

    /** GET returning the body bytes; non-2xx becomes an IOException so a dead source shows up in the sync log. */
    fun getBytes(url: String, headers: Map<String, String> = emptyMap(), http: OkHttpClient = client): Fetched {
        val request = Request.Builder().url(upgrade(url)).header("User-Agent", FEED_USER_AGENT)
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} from ${request.url.host}")
            return Fetched(r.request.url.toString(), r.request.url.host, r.body?.bytes() ?: ByteArray(0))
        }
    }
}

data class Fetched(val finalUrl: String, val finalHost: String, val body: ByteArray)
