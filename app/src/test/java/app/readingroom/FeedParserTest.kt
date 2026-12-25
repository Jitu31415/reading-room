package app.readingroom

import app.readingroom.ingest.FeedParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class FeedParserTest {
    private fun parse(xml: String) = FeedParser.parse(xml.toByteArray(Charsets.UTF_8))

    @Test fun rss2() {
        val items = parse(
            """<?xml version="1.0"?><rss version="2.0"><channel><title>T</title>
            <item><title>Hello</title><link>https://example.com/a</link><guid>g-1</guid>
            <pubDate>Wed, 06 Aug 2025 12:00:00 GMT</pubDate><description>short</description></item>
            </channel></rss>""",
        )
        assertEquals(1, items.size)
        val e = items[0]
        assertEquals("g-1", e.id)
        assertEquals("Hello", e.title)
        assertEquals("https://example.com/a", e.link)
        assertEquals(1754481600000L, e.publishedMs)
        assertEquals("short", e.html)
    }

    @Test fun longerContentEncodedWinsOverDescription() {
        val items = parse(
            """<rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/"><channel>
            <item><title>X</title><link>https://example.com/x</link><description>tiny</description>
            <content:encoded>&lt;p&gt;The full body is clearly longer than the description&lt;/p&gt;</content:encoded></item>
            </channel></rss>""",
        )
        assertTrue(items[0].html.contains("The full body"))
        assertEquals("https://example.com/x", items[0].id) // no guid: the link is the id
    }

    @Test fun atom() {
        val items = parse(
            """<feed xmlns="http://www.w3.org/2005/Atom"><entry><title>Atom post</title>
            <id>tag:example.com,2025:1</id><link rel="alternate" href="https://example.com/p"/>
            <link rel="edit" href="https://example.com/edit"/><updated>2025-08-06T12:00:00Z</updated>
            <summary>sum</summary></entry></feed>""",
        )
        assertEquals(1, items.size)
        assertEquals("tag:example.com,2025:1", items[0].id)
        assertEquals("https://example.com/p", items[0].link)
        assertEquals(1754481600000L, items[0].publishedMs)
    }

    @Test fun webPageIsNotAFeed() {
        try {
            parse("<html><body>hi</body></html>")
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("not an RSS/Atom feed"))
        }
    }
}
