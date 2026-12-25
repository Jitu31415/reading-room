package app.readingroom

import app.readingroom.data.sources.Feed
import app.readingroom.data.sources.Sources
import app.readingroom.reader.ReaderError
import app.readingroom.reader.ReaderFetch
import app.readingroom.reader.ReaderHosts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderSecurityTest {
    private val sources = Sources(
        substack = listOf("karpathy", "example.com"),
        news = listOf(Feed("AJ", "https://www.aljazeera.com/xml/rss/all.xml")),
        readerHosts = listOf("extra.example.org"),
    )
    private val allowed = ReaderHosts.derive(sources)

    @Test fun derivesHostsFromSources() {
        assertTrue("www.aljazeera.com" in allowed)
        assertTrue("karpathy.substack.com" in allowed)
        assertTrue("example.com" in allowed) // dotted Substack author = custom domain
        assertTrue("extra.example.org" in allowed)
    }

    @Test fun wwwIsEquivalent() {
        assertTrue(ReaderHosts.hostAllowed("aljazeera.com", allowed))
        assertTrue(ReaderHosts.hostAllowed("WWW.ALJAZEERA.COM.", allowed))
        assertFalse(ReaderHosts.hostAllowed("evil.com", allowed))
        assertFalse(ReaderHosts.hostAllowed("", allowed))
    }

    @Test fun readerTargetResolvesAndFilters() {
        val base = "https://www.aljazeera.com/news/x"
        assertEquals("https://www.aljazeera.com/a/b", ReaderHosts.readerTarget("/a/b#frag", base, allowed))
        assertNull(ReaderHosts.readerTarget("https://evil.com/a", base, allowed))
        assertNull(ReaderHosts.readerTarget("https://user:pw@www.aljazeera.com/a", base, allowed))
        assertNull(ReaderHosts.readerTarget("", base, allowed))
    }

    @Test fun cleanHostRejectsIpsAndJunk() {
        assertEquals("", ReaderHosts.cleanHost("1.2.3.4"))
        assertEquals("example.com", ReaderHosts.cleanHost(" Example.COM. "))
        assertEquals("", ReaderHosts.cleanHost(null))
    }

    private fun status(url: String, resolves: Boolean = true): Int? = try {
        ReaderFetch.checkUrl(url, allowed) { resolves }
        null
    } catch (e: ReaderError) {
        e.status
    }

    @Test fun checkUrlPolicy() {
        assertNull(status("https://www.aljazeera.com/news/a"))
        assertEquals(400, status("not a url"))
        assertEquals(400, status("https://www.aljazeera.com:8443/a"))
        assertEquals(400, status("https://u:p@www.aljazeera.com/a"))
        assertEquals(403, status("https://93.184.216.34/a"))
        assertEquals(403, status("https://evil.com/a"))
        assertEquals(403, status("https://www.aljazeera.com/a", resolves = false))
        assertEquals(400, status("ftp://www.aljazeera.com/a"))
    }

    @Test fun inAppLinkRoundTrips() {
        val link = ReaderHosts.inAppLink("https://www.aljazeera.com/a?b=1&c=2")
        assertTrue(link.startsWith("rrread://open?u="))
        assertFalse(link.contains("&c=2")) // the target is percent-encoded
    }

}
