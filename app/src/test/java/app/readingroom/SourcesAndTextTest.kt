package app.readingroom

import app.readingroom.data.sources.SourcesJson
import app.readingroom.util.TextUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcesAndTextTest {
    private val channel = "UCBcRF18a7Qf58cCRy5xuWwQ"

    @Test fun validSourcesPass() {
        val raw = """{"youtube":{"math":["$channel"]},"substack":["karpathy"],
            "news":[{"name":"A","url":"https://a.example/feed"},{"name":"B","url":"https://b.example/feed","tab":"international"}],
            "papers":[],"blogs":[]}"""
        assertNull(SourcesJson.validate(raw))
        val s = SourcesJson.parse(raw)
        assertEquals(mapOf("country" to listOf("A"), "international" to listOf("B")), s.newsTabs())
        assertEquals(listOf("math"), s.youtubeTabs())
    }

    @Test fun substackInputIsNormalised() {
        assertEquals("karpathy", SourcesJson.normalizeSubstack("karpathy"))
        assertEquals("karpathy", SourcesJson.normalizeSubstack("https://karpathy.substack.com/p/some-post"))
        assertEquals("karpathy", SourcesJson.normalizeSubstack("karpathy.substack.com"))
        assertEquals("example.com", SourcesJson.normalizeSubstack("https://www.example.com/"))
    }

    @Test fun oldNewspaperAddressesAreRepaired() {
        val s = SourcesJson.parse("""{"news":[{"name":"Daily_Star","url":"https://www.thedailystar.net/frontpage/","tab":"bd"},
            {"name":"Mine","url":"https://example.com/feed"}],"blogs":[{"name":"B","url":"https://b.example/feed"}]}""")
        val fixed = SourcesJson.repair(s)
        assertEquals("https://www.thedailystar.net/news/rss.xml", fixed.news[0].url)
        assertEquals("Daily_Star" to "bd", fixed.news[0].name to fixed.news[0].tab)
        assertEquals(s.news[1], fixed.news[1])
        assertEquals(s.blogs, fixed.blogs)
        assertEquals(fixed, SourcesJson.repair(fixed))
    }

    @Test fun bundledSourcesAreValid() {
        assertNull(SourcesJson.validate(java.io.File("src/main/assets/sources.json").readText()))
    }

    @Test fun emptyObjectIsFine() = assertNull(SourcesJson.validate("{}"))

    @Test fun problemsAreReported() {
        assertTrue(SourcesJson.validate("{oops")!!.startsWith("Not valid JSON"))
        assertNotNull(SourcesJson.validate("""{"youtube":{"x":["nope"]}}"""))
        assertNotNull(SourcesJson.validate("""{"substack":["bad slug!"]}"""))
        assertNotNull(SourcesJson.validate("""{"news":[{"name":"A","url":"ftp://x"}]}"""))
        assertNotNull(SourcesJson.validate("""{"news":[{"name":"A","url":"https://x"},{"name":"A","url":"https://y"}]}"""))
    }

    @Test fun excerptTruncatesOnWordBoundary() {
        val e = TextUtil.excerpt("<p>" + "word ".repeat(100) + "</p>", 50)
        assertTrue(e.endsWith("…"))
        assertTrue(e.length <= 51)
        assertEquals("short text", TextUtil.excerpt("<p>short   text</p>"))
        assertEquals("", TextUtil.excerpt(null))
    }

    @Test fun likeEscapeAndTerms() {
        assertEquals("100\\%\\_\\\\", TextUtil.likeEscape("100%_\\"))
        assertEquals(listOf("a", "b"), TextUtil.terms("  A   b "))
        assertEquals(6, TextUtil.terms("1 2 3 4 5 6 7 8").size)
    }

    @Test fun extractorVersionComparison() {
        val n = app.readingroom.update.ExtractorUpdateChecker::isNewer
        assertTrue(n("v0.27.2", "v0.27.1"))
        assertTrue(n("v0.28.0", "v0.27.9"))
        assertTrue(n("v1.0", "v0.99.9"))
        assertTrue(!n("v0.27.1", "v0.27.1"))
        assertTrue(!n("v0.27.0", "v0.27.1"))
        assertTrue(!n("v0.27", "v0.27.0"))
    }

    @Test fun durations() {
        assertEquals("1:15", TextUtil.formatDuration(75))
        assertEquals("1:01:01", TextUtil.formatDuration(3661))
        assertEquals("", TextUtil.formatDuration(null))
    }
}
