package app.readingroom

import app.readingroom.reader.PageCache
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class PageCacheTest {
    private val downloads = AtomicInteger()
    private var time = 0L

    private fun cache(maxBytes: Int = 1000, size: Int = 10) = PageCache(maxBytes, maxAgeMs = 100, now = { time }) {
        downloads.incrementAndGet()
        Thread.sleep(30)
        it to ByteArray(size)
    }

    @Test fun aPrefetchedPageIsDownloadedOnce() = runBlocking {
        val c = cache()
        c.start("a")
        List(5) { async { c.get("a") } }.awaitAll()
        c.get("a")
        assertEquals(1, downloads.get())
    }

    @Test fun oldPagesAreDownloadedAgain() = runBlocking {
        val c = cache()
        c.get("a")
        time = 100
        c.get("a")
        assertEquals(2, downloads.get())
    }

    @Test fun failuresAreNotRemembered() = runBlocking {
        val c = PageCache(1000, 100, { time }) {
            if (downloads.incrementAndGet() == 1) throw IllegalStateException("offline")
            it to ByteArray(1)
        }
        assertTrue(runCatching { c.get("a") }.isFailure)
        Thread.sleep(50)
        assertEquals("a", c.get("a").first)
    }

    @Test fun theLeastRecentlyUsedPageIsDroppedWhenFull() = runBlocking {
        val c = cache(maxBytes = 25)
        c.get("a"); c.get("b"); c.get("a"); c.get("c")
        Thread.sleep(50)
        assertEquals(3, downloads.get())
        c.get("a")
        assertEquals(3, downloads.get())
        c.get("b")
        assertEquals(4, downloads.get())
    }
}
