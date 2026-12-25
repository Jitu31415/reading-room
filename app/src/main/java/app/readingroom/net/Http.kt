package app.readingroom.net

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One shared OkHttp stack for feeds, the reader and NewPipeExtractor. */
object Http {
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"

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
     * Feeds are fetched over HTTPS only (the manifest forbids cleartext). A feed written as
     * http:// is upgraded; if its host has no HTTPS the fetch fails with a clear error.
     */
    fun upgrade(url: String): String = if (url.startsWith("http://", ignoreCase = true)) "https://" + url.substring(7) else url

    /** GET returning the body bytes; non-2xx becomes an IOException so a dead source shows up in the sync log. */
    fun getBytes(url: String, headers: Map<String, String> = emptyMap(), http: OkHttpClient = client): Fetched {
        val request = Request.Builder().url(upgrade(url)).header("User-Agent", USER_AGENT)
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} from ${request.url.host}")
            return Fetched(r.request.url.toString(), r.request.url.host, r.body?.bytes() ?: ByteArray(0))
        }
    }
}

data class Fetched(val finalUrl: String, val finalHost: String, val body: ByteArray)
