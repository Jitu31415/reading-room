package app.readingroom.youtube

import app.readingroom.data.db.SearchCacheDao
import app.readingroom.data.db.SearchCacheEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

data class SearchOutcome(val results: List<SearchResult>, val fromCache: Boolean)

/**
 * Educational search = query augmentation + post-fetch heuristic filter (see EduFilter).
 * Layer 2 of the web app (YouTube's Education category, videoCategoryId=27) has no equivalent
 * through NewPipeExtractor; search results here carry real durations, so the Shorts cutoff
 * works for every result.
 *
 * Results are cached per (query, course mode) for [ttlHours] to avoid re-hitting YouTube for
 * repeat searches. They are deliberately not written to the category tabs.
 */
class YoutubeSearchService(
    private val client: NewPipeClient,
    private val cache: SearchCacheDao,
    private val ttlHours: Int = 6,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val ser = ListSerializer(SearchResult.serializer())

    suspend fun search(query: String, courseMode: Boolean, now: Long = System.currentTimeMillis()): SearchOutcome {
        val q = query.trim()
        val key = cacheKey(q, courseMode)
        cache.get(key)?.let { hit ->
            if (now - hit.cachedAt <= ttlHours * HOUR_MS) {
                runCatching { json.decodeFromString(ser, hit.resultsJson) }.getOrNull()?.let { return SearchOutcome(it, true) }
            }
        }
        val raw = withContext(Dispatchers.IO) { client.search(EduFilter.augmentQuery(q), courseMode) }
        val kept = EduFilter.filterAndRank(raw, { it.title }, { it.description }, { it.channel }, { it.durationSeconds })
        runCatching { // a failed cache write must not discard results that were fetched
            cache.put(SearchCacheEntry(key, q, courseMode, json.encodeToString(ser, kept), now))
        }
        return SearchOutcome(kept, false)
    }

    companion object {
        private const val HOUR_MS = 60L * 60 * 1000
        fun cacheKey(query: String, courseMode: Boolean) = "${query.trim().lowercase()}::course=${if (courseMode) 1 else 0}"
    }
}
