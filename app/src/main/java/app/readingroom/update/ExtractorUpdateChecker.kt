package app.readingroom.update

import app.readingroom.BuildConfig
import app.readingroom.data.prefs.AppPrefs
import app.readingroom.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Looks for a newer NewPipeExtractor release on GitHub.
 *
 * It can only tell you: the extractor is compiled into the app, so applying an update means
 * bumping `newpipeExtractor` in gradle/libs.versions.toml and rebuilding. This matters because
 * YouTube breaks the extractor regularly, and a newer release is the usual fix when search or
 * playback stops working.
 */
class ExtractorUpdateChecker(private val prefs: AppPrefs) {

    /** Runs a check unless one succeeded within the last [minHours]. Called after every sync. */
    suspend fun checkIfDue(minHours: Int = 24) {
        val last = prefs.extractorStatus.value
        if (last.error.isEmpty() && System.currentTimeMillis() - last.checkedAt < minHours * 3_600_000L && last.checkedAt > 0) return
        check()
    }

    /** Always asks GitHub. The result lands in [AppPrefs.extractorStatus]. */
    suspend fun check() {
        val now = System.currentTimeMillis()
        try {
            val tag = withContext(Dispatchers.IO) {
                val body = Http.getBytes(LATEST_URL, mapOf("Accept" to "application/vnd.github+json")).body
                Json.parseToJsonElement(body.decodeToString()).jsonObject["tag_name"]?.jsonPrimitive?.content
            }
            if (tag.isNullOrBlank()) prefs.setExtractorStatus(null, now, "GitHub did not return a release.")
            else prefs.setExtractorStatus(tag, now, "")
        } catch (e: Exception) {
            prefs.setExtractorStatus(null, now, "Could not check: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    companion object {
        const val LATEST_URL = "https://api.github.com/repos/TeamNewPipe/NewPipeExtractor/releases/latest"
        const val RELEASES_PAGE = "https://github.com/TeamNewPipe/NewPipeExtractor/releases"
        val bundled: String get() = BuildConfig.NEWPIPE_VERSION

        private fun parts(v: String): List<Int> = Regex("\\d+").findAll(v).map { it.value.toIntOrNull() ?: 0 }.toList()

        /** "v0.27.2" is newer than "v0.27.1"; compares numeric parts, missing parts count as 0. */
        fun isNewer(candidate: String, current: String): Boolean {
            val a = parts(candidate)
            val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
