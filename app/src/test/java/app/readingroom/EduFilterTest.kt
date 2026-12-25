package app.readingroom

import app.readingroom.youtube.EduFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EduFilterTest {
    @Test fun hardExcludeInTitleDropsItem() {
        assertFalse(EduFilter.evaluate("Artist - Song (Official Music Video)").keep)
        assertFalse(EduFilter.evaluate("Gameplay of a new level").keep)
    }

    @Test fun descriptionIsNotCheckedForHardExclude() {
        assertTrue(EduFilter.evaluate("Linear algebra, lecture 3", description = "Follow my vlog for more").keep)
    }

    @Test fun shortsAreDroppedByDuration() {
        assertFalse(EduFilter.evaluate("Quick tutorial", durationSeconds = 45).keep)
        assertTrue(EduFilter.evaluate("Quick tutorial", durationSeconds = 120).keep)
        assertTrue(EduFilter.evaluate("Quick tutorial", durationSeconds = null).keep)
    }

    @Test fun wholeWordMatchingAvoidsSubstringFalsePositives() {
        // "clip" must not match "eclipse"; the positive "explained" still counts.
        assertEquals(1, EduFilter.evaluate("Solar eclipse explained").score)
        // "mit" must not match "Smithsonian" / "Summit".
        assertEquals(0, EduFilter.evaluate("A talk", channel = "Smithsonian Summit").score)
    }

    @Test fun channelMarkerBoostIsAppliedOnce() {
        assertEquals(2, EduFilter.evaluate("Linear Algebra", channel = "MIT OpenCourseWare").score)
    }

    @Test fun pluralsMatch() {
        assertEquals(1, EduFilter.evaluate("Python tutorials for everyone").score)
    }

    @Test fun softNegativesLowerTheScoreButKeepTheItem() {
        val v = EduFilter.evaluate("Funny physics clip")
        assertTrue(v.keep)
        assertEquals(-2, v.score)
    }

    @Test fun rankingIsStable() {
        val items = listOf("a" to "Talk", "b" to "Lecture on proofs", "c" to "Another talk")
        val out = EduFilter.filterAndRank(items, { it.second }, { "" }, { "" }, { null })
        assertEquals(listOf("b", "a", "c"), out.map { it.first })
    }

    @Test fun queryIsAugmented() {
        val q = EduFilter.augmentQuery("calculus")
        assertTrue(q.startsWith("calculus "))
        assertTrue("-vlog" in q)
    }
}
