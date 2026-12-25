package app.readingroom

import app.readingroom.ingest.Sanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SanitizerTest {
    @Test fun scriptsAndTheirContentAreRemoved() {
        val out = Sanitizer.summary("<p>Hello</p><script>alert('x')</script><style>p{}</style>")
        assertTrue(out.contains("Hello"))
        assertFalse(out.contains("alert"))
        assertFalse(out.contains("p{}"))
    }

    @Test fun attributesAndImagesAreStripped() {
        val out = Sanitizer.summary("""<p onclick="evil()" style="x:y">Text <img src="https://t.example/p.png"> more</p>""")
        assertFalse(out.contains("onclick"))
        assertFalse(out.contains("<img"))
        assertTrue(out.contains("Text"))
    }

    @Test fun h1BecomesLowerHeading() {
        assertFalse(Sanitizer.summary("<h1>Big</h1>").contains("<h1"))
    }

    @Test fun nullAndEmptyGiveEmpty() {
        assertEquals("", Sanitizer.summary(null).trim())
        assertEquals("", Sanitizer.summary("").trim())
    }
}
