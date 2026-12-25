package app.readingroom.youtube

import androidx.room.withTransaction
import app.readingroom.data.db.AppDatabase
import app.readingroom.data.db.Course
import app.readingroom.data.db.CourseProgress
import app.readingroom.data.db.CourseRow
import app.readingroom.data.db.CourseVideo
import app.readingroom.data.db.LessonRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Why adding or refreshing a course failed. Codes match the web app's COURSE_MESSAGES. */
class CourseException(val code: Code) : Exception(code.message) {
    enum class Code(val message: String) {
        INVALID("That does not look like a YouTube playlist link or ID."),
        LIMIT("You already have $MAX_COURSES courses. Remove one to add another."),
        DUP("That course is already in your list."),
        FETCH("The playlist could not be read. It may be private, or YouTube may be unavailable. Try again later."),
        EMPTY("That playlist has no playable videos."),
    }
}

const val MAX_COURSES = 10
const val MAX_LESSONS = 300

/** Pure id handling, kept separate so it is unit-testable. */
object CourseIds {
    private val PLAYLIST_ID = Regex("^[A-Za-z0-9_-]{10,64}$")

    /** A bare id is only accepted with a known playlist prefix, so a pasted 11-character video id is not mistaken for a playlist. */
    private val BARE_PLAYLIST_ID = Regex("^(PL|UU|OL|FL|LL|RD)[A-Za-z0-9_-]{8,62}$")
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val YT_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be", "www.youtube-nocookie.com")

    fun validPlaylistId(v: String?) = !v.isNullOrEmpty() && PLAYLIST_ID.matches(v)
    fun validVideoId(v: String?) = !v.isNullOrEmpty() && VIDEO_ID.matches(v)

    /** Accepts a playlist link (watch?v=..&list=.., /playlist?list=..) or a bare playlist id. Returns the id, or null. */
    fun parsePlaylistId(text: String?): String? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty() || t.length > 500) return null
        if (BARE_PLAYLIST_ID.matches(t)) return t
        val url = (if ("://" in t) t else "https://$t").toHttpUrlOrNull() ?: return null
        if (url.host.lowercase() !in YT_HOSTS) return null
        val pid = url.queryParameter("list") ?: return null
        return pid.takeIf { PLAYLIST_ID.matches(it) }
    }

    fun percent(done: Int, total: Int): Int = if (total > 0) done * 100 / total else 0
}

/**
 * Courses: up to [MAX_COURSES] YouTube playlists, with progress. Adding one snapshots its lesson
 * list; progress is the set of lessons marked complete. A page view never re-reads the playlist
 * (no network needed); "Refresh" does, and keeps marks for lessons still in it.
 * Per-device by nature: it all lives in this device's database.
 */
class CoursesRepository(private val db: AppDatabase, private val client: NewPipeClient) {
    private val dao get() = db.courses()

    fun courses(): Flow<List<CourseRow>> = dao.observeAll()
    fun course(pid: String): Flow<CourseRow?> = dao.observe(pid)
    fun lessons(pid: String): Flow<List<LessonRow>> = dao.observeLessons(pid)
    fun doneIds(pid: String): Flow<List<String>> = dao.observeDone(pid)

    private suspend fun fetch(pid: String): PlaylistData = withContext(Dispatchers.IO) {
        val data = try {
            client.playlist(pid, MAX_LESSONS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw CourseException(CourseException.Code.FETCH)
        }
        if (data.videos.isEmpty()) throw CourseException(CourseException.Code.EMPTY)
        data
    }

    /** Returns the playlist id. Checks run before fetching, so a refused add spends no network. */
    suspend fun add(input: String): String {
        val pid = CourseIds.parsePlaylistId(input) ?: throw CourseException(CourseException.Code.INVALID)
        return addById(pid)
    }

    suspend fun addById(pid: String): String {
        if (dao.has(pid)) throw CourseException(CourseException.Code.DUP)
        if (dao.count() >= MAX_COURSES) throw CourseException(CourseException.Code.LIMIT)
        val data = fetch(pid)
        db.withTransaction { // the cap is re-checked inside the transaction so two simultaneous adds cannot both pass
            if (dao.has(pid)) throw CourseException(CourseException.Code.DUP)
            if (dao.count() >= MAX_COURSES) throw CourseException(CourseException.Code.LIMIT)
            dao.insertCourse(Course(pid, data.title, data.channel, data.videos.first().videoId, data.videos.size, System.currentTimeMillis()))
            dao.insertLessons(data.videos.mapIndexed { i, v -> CourseVideo(pid, i, v.videoId, v.title) })
        }
        return pid
    }

    /** Replaces the lesson list. Completion marks are keyed by video id, so marks for lessons still in the playlist are kept. */
    suspend fun refresh(pid: String) {
        val data = fetch(pid)
        db.withTransaction {
            dao.updateMeta(pid, data.title, data.channel, data.videos.first().videoId, data.videos.size)
            dao.deleteLessons(pid)
            dao.insertLessons(data.videos.mapIndexed { i, v -> CourseVideo(pid, i, v.videoId, v.title) })
        }
    }

    suspend fun remove(pid: String) = db.withTransaction {
        dao.deleteProgress(pid)
        dao.deleteLessons(pid)
        dao.deleteCourse(pid)
    }

    /** False if the video is not a lesson of this course. */
    suspend fun setDone(pid: String, videoId: String, done: Boolean): Boolean {
        if (!dao.hasLesson(pid, videoId)) return false
        if (done) dao.setDone(CourseProgress(pid, videoId, System.currentTimeMillis())) else dao.unsetDone(pid, videoId)
        return true
    }
}
