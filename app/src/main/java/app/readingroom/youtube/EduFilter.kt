package app.readingroom.youtube

/**
 * Post-fetch educational-content heuristic filter (port of edu_filter.py).
 *
 * Neither a category tag nor query text alone can be trusted: uploaders control the category and
 * text search ranks by engagement, not rigour. This is the independent second layer applied after
 * the search backend returns, so a leak in one layer is caught by the other.
 *
 *  - HARD_EXCLUDE: near-certain non-educational signals. One whole-word match in the TITLE
 *    drops the item. Descriptions are not checked: they carry channel boilerplate that causes
 *    false exclusions.
 *  - Positive / soft-negative keywords adjust a ranking score only. A real lecture titled
 *    "Navier-Stokes Equations, Lecture 12" is not penalised for lacking the word "tutorial".
 *  - Anything shorter than 90 seconds is a Short/clip and is dropped, whatever the text says.
 */
object EduFilter {
    val HARD_EXCLUDE_KEYWORDS = listOf(
        "official music video", "official video", "music video", "lyric video", " lyrics", "full album",
        "official trailer", "movie trailer", "teaser trailer", "asmr", "mukbang", "prank", "gameplay",
        "let's play", "speedrun", "playthrough", "unboxing", "haul video", "reaction video",
        "try not to laugh", "fail compilation", "tiktok compilation", "vlog", "day in my life",
        "get ready with me", "grwm", "storytime",
    )
    val SOFT_NEGATIVE_KEYWORDS = listOf(
        "funny", "meme", "compilation", "clip", "highlights", "best moments", "you won't believe", "shorts",
    )
    val POSITIVE_KEYWORDS = listOf(
        "tutorial", "lecture", "course", "class", "lesson", "explained", "explanation", "introduction to",
        "fundamentals", "crash course", "guide", "how to", "chapter", "walkthrough", "derivation", "proof",
        "theorem", "seminar", "workshop", "masterclass", "syllabus", "study", "exam prep", "revision", "textbook",
    )
    val POSITIVE_CHANNEL_MARKERS = listOf(
        "university", "academy", "institute", "mit", "khan academy", "coursera", "edx", "opencourseware", "lecture series",
    )
    const val SHORTS_DURATION_CUTOFF_SECONDS = 90

    /**
     * Whole-word matchers (plus an optional plural "s"). Plain substring tests misfire on short
     * tokens: "clip" matched "eclipse", "mit" matched "Smithsonian"/"Summit".
     */
    private fun compile(words: List<String>): List<Regex> =
        words.map { Regex("(?<!\\w)" + Regex.escape(it.trim()) + "s?(?!\\w)", RegexOption.IGNORE_CASE) }

    private val hardExclude = compile(HARD_EXCLUDE_KEYWORDS)
    private val softNegative = compile(SOFT_NEGATIVE_KEYWORDS)
    private val positive = compile(POSITIVE_KEYWORDS)
    private val channelMarkers = compile(POSITIVE_CHANNEL_MARKERS)

    data class Verdict(val keep: Boolean, val score: Int)

    /** keep = false means hard-excluded. Otherwise [Verdict.score] ranks survivors (higher = stronger educational signal). */
    fun evaluate(title: String, description: String = "", channel: String = "", durationSeconds: Long? = null): Verdict {
        if (durationSeconds != null && durationSeconds in 0 until SHORTS_DURATION_CUTOFF_SECONDS) return Verdict(false, 0)
        if (hardExclude.any { it.containsMatchIn(title) }) return Verdict(false, 0)

        val text = "$title $description"
        var score = positive.count { it.containsMatchIn(text) } - softNegative.count { it.containsMatchIn(text) }
        if (channelMarkers.any { it.containsMatchIn(channel) }) score += 2 // one channel-level boost, not stacked
        return Verdict(true, score)
    }

    /** First filtering layer, applied to the query text before the search backend runs. Not sufficient alone. */
    fun augmentQuery(query: String): String {
        val include = "(tutorial OR lecture OR course OR explanation OR lesson OR guide)"
        val exclude = "-vlog -reaction -prank -gameplay -\"let's play\" -asmr -mukbang -\"official music video\""
        return "$query $include $exclude"
    }

    /** Drops excluded items and orders the rest by score (stable: ties keep the search backend's order). */
    fun <T> filterAndRank(items: List<T>, title: (T) -> String, description: (T) -> String, channel: (T) -> String, duration: (T) -> Long?): List<T> =
        items.map { it to evaluate(title(it), description(it), channel(it), duration(it)) }
            .filter { it.second.keep }
            .sortedByDescending { it.second.score }
            .map { it.first }
}
