package app.readingroom

import app.readingroom.util.DateUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

class DateUtilTest {
    private val aug6 = 1754481600000L // 2025-08-06T12:00:00Z

    @Test fun parsesCommonFeedFormats() {
        assertEquals(aug6, DateUtil.parse("Wed, 06 Aug 2025 12:00:00 GMT"))
        assertEquals(aug6, DateUtil.parse("2025-08-06T12:00:00Z"))
        assertEquals(aug6, DateUtil.parse("2025-08-06T14:00:00+02:00"))
        assertEquals(1754438400000L, DateUtil.parse("2025-08-06"))
    }

    @Test fun parsesNewspaperVariants() {
        val dec25 = 1798221759000L // 2026-12-25T18:02:39Z
        assertEquals(dec25, DateUtil.parse("Sat, 26 Dec 26 00:02:39 +0600")) // The Daily Star
        assertEquals(dec25 - 39_000, DateUtil.parse("Sat, 26 Dec 2026 00:02 +0600")) // The Business Standard
    }

    @Test fun garbageIsNull() {
        assertNull(DateUtil.parse("not a date"))
        assertNull(DateUtil.parse("  "))
        assertNull(DateUtil.parse(null))
    }

    @Test fun parseOrNowFallsBack() {
        assertEquals(42L, DateUtil.parseOrNow("garbage", now = 42L))
    }

    @Test fun relativeTimes() {
        val now = 1765368000000L // 2025-12-10T12:00:00Z
        assertEquals("just now", DateUtil.ago(now - 10_000, now))
        assertEquals("5m ago", DateUtil.ago(now - 5 * 60_000, now))
        assertEquals("3h ago", DateUtil.ago(now - 3 * 3_600_000L, now))
        assertEquals("2d ago", DateUtil.ago(now - 2 * 86_400_000L, now))
        assertEquals("6 Aug", DateUtil.ago(aug6, now, ZoneOffset.UTC))
        assertEquals("6 Aug 2025", DateUtil.ago(aug6, 1768046400000L, ZoneOffset.UTC)) // viewed in 2026
    }
}
