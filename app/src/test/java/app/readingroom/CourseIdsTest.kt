package app.readingroom

import app.readingroom.youtube.CourseIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseIdsTest {
    private val id = "PLabcdefghijklmnop"

    @Test fun parsesPlaylistLinks() {
        assertEquals(id, CourseIds.parsePlaylistId("https://www.youtube.com/playlist?list=$id"))
        assertEquals(id, CourseIds.parsePlaylistId("youtube.com/playlist?list=$id"))
        assertEquals("PLxyz1234567", CourseIds.parsePlaylistId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLxyz1234567"))
        assertEquals(id, CourseIds.parsePlaylistId("  $id  "))
    }

    @Test fun rejectsEverythingElse() {
        assertNull(CourseIds.parsePlaylistId(null))
        assertNull(CourseIds.parsePlaylistId(""))
        assertNull(CourseIds.parsePlaylistId("dQw4w9WgXcQ")) // a video id is not a playlist
        assertNull(CourseIds.parsePlaylistId("https://evil.example/playlist?list=$id"))
        assertNull(CourseIds.parsePlaylistId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(CourseIds.parsePlaylistId("https://www.youtube.com/playlist?list=" + "x".repeat(600)))
    }

    @Test fun validatesIds() {
        assertTrue(CourseIds.validVideoId("dQw4w9WgXcQ"))
        assertFalse(CourseIds.validVideoId("short"))
        assertFalse(CourseIds.validVideoId("dQw4w9WgXc'"))
        assertTrue(CourseIds.validPlaylistId(id))
        assertFalse(CourseIds.validPlaylistId("a b"))
    }

    @Test fun percent() {
        assertEquals(25, CourseIds.percent(3, 12))
        assertEquals(0, CourseIds.percent(0, 0))
        assertEquals(100, CourseIds.percent(5, 5))
    }

    @Test fun youtubeVideoLinks() {
        val id = "dQw4w9WgXcQ"
        for (u in listOf("https://www.youtube.com/watch?v=$id&t=5", "https://youtu.be/$id?si=x", "https://www.youtube.com/embed/$id",
            "//www.youtube-nocookie.com/embed/$id", "https://m.youtube.com/shorts/$id", "https://www.youtube.com/live/$id")) {
            assertEquals(u, id, app.readingroom.youtube.YoutubeLinks.videoId(u))
        }
        assertNull(app.readingroom.youtube.YoutubeLinks.videoId("https://www.youtube.com/playlist?list=PLabcdefghijklmnop"))
        assertNull(app.readingroom.youtube.YoutubeLinks.videoId("https://evil.example/watch?v=$id"))
        assertNull(app.readingroom.youtube.YoutubeLinks.videoId("https://www.youtube.com/watch?v=short"))
    }
}
