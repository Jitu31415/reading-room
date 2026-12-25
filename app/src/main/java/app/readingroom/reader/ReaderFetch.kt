package app.readingroom.reader

import app.readingroom.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

class ReaderError(val status: Int, override val message: String) : Exception(message)

/**
 * Hardened page fetch, ported from reader.py:
 *  - http(s) only, default ports, no credentials, no IP literals;
 *  - every hop of every redirect is re-checked against the allowlist;
 *  - the host must resolve to public addresses only;
 *  - HTML only, 3 MB cap, 10 s timeouts, no cookies sent or kept.
 */
object ReaderFetch {
    const val MAX_BYTES = 3_000_000
    const val MAX_REDIRECTS = 5
    const val MAX_URL_LEN = 2048

    private val REDIRECTS = setOf(301, 302, 303, 307, 308)
    private val IPV4_LITERAL = Regex("^\\d+(\\.\\d+){3}$")

    // A fresh client per fetch keeps cookies from persisting across requests (there is no cookie jar anyway).
    private fun client(): OkHttpClient = Http.noRedirect.newBuilder()
        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    fun checkUrl(url: String, allowed: Set<String>, resolvesPublic: (String) -> Boolean = ::resolvesPublic) {
        val u = url.toHttpUrlOrNull() ?: throw ReaderError(400, "That address is not valid.")
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) throw ReaderError(400, "That address is not valid.")
        if (u.port != 80 && u.port != 443) throw ReaderError(400, "That address is not valid.")
        val host = u.host.lowercase()
        if (host.isEmpty()) throw ReaderError(400, "That address is not valid.")
        if (':' in host || IPV4_LITERAL.matches(host)) throw ReaderError(403, "Direct IP addresses are not allowed.")
        if (!ReaderHosts.hostAllowed(host, allowed)) throw ReaderError(403, "$host is not one of your sources.")
        if (!resolvesPublic(host)) throw ReaderError(403, "$host did not resolve to a public address.")
    }

    /** Returns (final url, body). */
    fun fetch(url: String, allowed: Set<String>, http: OkHttpClient = client()): Pair<String, ByteArray> {
        var current = url
        for (hop in 0..MAX_REDIRECTS) {
            checkUrl(current, allowed)
            val request = Request.Builder().url(current)
                .header("User-Agent", Http.USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5")
                .header("Accept-Language", "en")
                .build()
            var next: String? = null
            var result: Pair<String, ByteArray>? = null
            try {
                http.newCall(request).execute().use { r ->
                    when {
                        r.code in REDIRECTS -> {
                            val location = r.header("Location") ?: throw ReaderError(502, "The site sent a broken redirect.")
                            next = r.request.url.resolve(location)?.toString() ?: throw ReaderError(502, "The site sent a broken redirect.")
                        }
                        r.code >= 400 -> throw ReaderError(502, "The site answered with HTTP ${r.code}.")
                        else -> {
                            val type = r.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                            if (type != "text/html" && type != "application/xhtml+xml") {
                                throw ReaderError(415, "This link is not a web page (PDFs and downloads are not supported).")
                            }
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            val stream = r.body?.byteStream() ?: throw ReaderError(502, "The page could not be fetched.")
                            while (true) {
                                val n = stream.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                if (out.size() > MAX_BYTES) throw ReaderError(502, "That page is too large to open.")
                            }
                            result = current to out.toByteArray()
                        }
                    }
                }
            } catch (e: IOException) {
                throw ReaderError(502, "The page could not be fetched.")
            }
            result?.let { return it }
            current = next ?: throw ReaderError(502, "The page could not be fetched.")
        }
        throw ReaderError(502, "Too many redirects.")
    }

    // ---- DNS: defence in depth, as in the web app (does not stop DNS rebinding by an allowlisted domain's owner)

    fun resolvesPublic(host: String): Boolean = try {
        val addrs = InetAddress.getAllByName(host)
        addrs.isNotEmpty() && addrs.all(::isPublic)
    } catch (e: IOException) {
        false
    }

    fun isPublic(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
        val b = a.address
        return when (a) {
            is Inet4Address -> {
                val b0 = b[0].toInt() and 0xFF
                val b1 = b[1].toInt() and 0xFF
                !(b0 == 0 || (b0 == 100 && b1 in 64..127) || (b0 == 192 && b1 == 0 && (b[2].toInt() and 0xFF) == 0) ||
                    (b0 == 198 && b1 in 18..19) || b0 >= 240)
            }
            is Inet6Address -> {
                val b0 = b[0].toInt() and 0xFF
                // fc00::/7 unique-local; ::ffff:a.b.c.d mapped addresses are judged by the IPv4 part.
                val mapped = (0..9).all { b[it].toInt() == 0 } && (b[10].toInt() and 0xFF) == 0xFF && (b[11].toInt() and 0xFF) == 0xFF
                if (mapped) isPublic(InetAddress.getByAddress(b.copyOfRange(12, 16))) else (b0 and 0xFE) != 0xFC
            }
            else -> false
        }
    }
}
