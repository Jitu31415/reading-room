package app.readingroom

import app.readingroom.ingest.FeedParser
import app.readingroom.util.TextUtil
import app.readingroom.util.TitleText
import org.junit.Assert.assertEquals
import org.junit.Test

class TitleTextTest {
    private fun check(expected: String, raw: String) = assertEquals(expected, TitleText.clean(raw))

    @Test fun formattingBecomesText() {
        check("Soil CO₂ and N₂O fluxes", "Soil CO<sub>2</sub> and N<sub>2</sub>O fluxes")
        check("The k-ε model at 10⁻³ m", "The <em>k</em>-<i>ε</i> model at 10<sup>−3</sup> m")
        check("Estimating ks in sand", "Estimating <em>k<sub>s</sub></em> in sand")
        check("Flow over θ slopes", "Flow over <img class=\"glyph\" src=\"https://x.org/a.gif\" alt=\"θ\"> slopes")
        check("Flow over slopes", "Flow over <img class=\"glyph\" src=\"https://x.org/a.gif\"/> slopes")
    }

    @Test fun escapedTwice() {
        check("Hydrology & Earth", "Hydrology &amp; Earth")
        check("CO₂ uptake", "CO&lt;sub&gt;2&lt;/sub&gt; uptake")
    }

    @Test fun ordinaryTitlesAreLeftAlone() {
        for (t in listOf("Why Vec<T> is slow", "When a < b and c > d", "AT&T; or not", "The <img> element", "Use <b> wisely", "Q&A")) check(t, t)
    }

    @Test fun cleaningTwiceChangesNothing() {
        val once = TitleText.clean("CO<sub>2</sub> &amp; <em>k</em>")
        check(once, once)
    }

    @Test fun sharedText() {
        assertEquals("A title\nhttps://e.org/1", TextUtil.shareText(" A\n title ", "https://e.org/1"))
        assertEquals("https://e.org/1", TextUtil.shareText("", "https://e.org/1"))
        assertEquals("https://e.org/1", TextUtil.shareText("https://e.org/1", "https://e.org/1"))
    }

    @Test fun feedTitles() {
        val xml = """<rss version="2.0"><channel>
            <item><title>Plain &amp; simple</title><link>https://e.org/1</link></item>
            <item><title>CO&lt;sub&gt;2&lt;/sub&gt; rise</title><link>https://e.org/2</link></item>
            <item><title><![CDATA[The <em>k</em> value]]></title><link>https://e.org/3</link></item>
            <item><title>Inline CO<sub>2</sub> &amp; more</title><link>https://e.org/4</link></item></channel></rss>"""
        assertEquals(
            listOf("Plain & simple", "CO₂ rise", "The k value", "Inline CO₂ & more"),
            FeedParser.parse(xml.toByteArray()).map { it.title },
        )
    }
}
