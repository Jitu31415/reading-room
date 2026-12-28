package app.readingroom.lansync

import app.readingroom.data.sources.Feed
import app.readingroom.data.sources.Sources
import app.readingroom.data.sources.SourcesJson
import app.readingroom.youtube.CourseIds
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The rows of the "choose what to sync" lists, in the order they are shown. The names are part of the backup file format. */
enum class SyncGroup(val label: String, val isSource: Boolean) {
    News("News", true), Papers("Papers", true), Blogs("Blogs", true), Substack("Substack", true), Youtube("YouTube channels", true),
    SavedArticles("Articles", false), SavedSubstack("Substack posts", false), SavedVideos("Videos", false),
}

/** One line that can be ticked. */
data class SyncChoice(val key: String, val group: SyncGroup, val title: String, val subtitle: String)

/** A saved article, Substack post or video. [body] is null while the item is only being chosen from a list. */
@Serializable
data class SharedItem(
    val group: SyncGroup,
    val id: String,
    val title: String,
    val source: String,
    val publishedAt: Long,
    val url: String = "",
    /** News | Paper | Blog for an article, the category of a video. */
    val category: String = "",
    val thumbnail: String? = null,
    val body: String? = null,
) {
    val key get() = "$group|$id"
}

/**
 * What one device is willing to share, or what is left of it after choosing. [Sources.readerHosts] is never part of
 * it: that list widens what the reader may open, so it is only ever edited by hand.
 */
@Serializable
data class Offer(
    val sources: Sources = Sources(),
    /** Channel id -> name, so the other device can show more than ids. */
    val channelNames: Map<String, String> = emptyMap(),
    val saved: List<SharedItem> = emptyList(),
) {
    fun choices(): List<SyncChoice> = buildList {
        fun feeds(group: SyncGroup, list: List<Feed>) = list.forEach { add(SyncChoice(feedKey(group, it), group, it.name, it.url)) }
        feeds(SyncGroup.News, sources.news)
        feeds(SyncGroup.Papers, sources.papers)
        feeds(SyncGroup.Blogs, sources.blogs)
        sources.substack.forEach { add(SyncChoice(substackKey(it), SyncGroup.Substack, it, "")) }
        for ((category, ids) in sources.youtube) for (id in ids) {
            add(SyncChoice(channelKey(category, id), SyncGroup.Youtube, channelNames[id] ?: id, category))
        }
        saved.forEach { add(SyncChoice(it.key, it.group, it.title, it.source)) }
    }

    /** Only the ticked lines. */
    fun pick(keys: Set<String>): Offer {
        fun feeds(group: SyncGroup, list: List<Feed>) = list.filter { feedKey(group, it) in keys }
        val youtube = sources.youtube.mapValues { (category, ids) -> ids.filter { channelKey(category, it) in keys } }.filterValues { it.isNotEmpty() }
        val channels = youtube.values.flatten().toSet()
        return Offer(
            Sources(
                youtube = youtube,
                substack = sources.substack.filter { substackKey(it) in keys },
                news = feeds(SyncGroup.News, sources.news),
                papers = feeds(SyncGroup.Papers, sources.papers),
                blogs = feeds(SyncGroup.Blogs, sources.blogs),
            ),
            channelNames.filterKeys { it in channels },
            saved.filter { it.key in keys },
        )
    }

    /** What this device does not have yet: feeds are compared by address, so a renamed feed is still the same feed. */
    fun newTo(current: Sources, savedKeys: Set<String>): Offer {
        val feeds = (current.news + current.papers + current.blogs).mapTo(HashSet()) { address(it.url) }
        val authors = current.substack.mapTo(HashSet(), SourcesJson::normalizeSubstack)
        val channels = current.youtube.values.flatten().toSet()
        // `feeds.add` also drops a feed the other device lists twice (say, under both News and Blogs).
        fun fresh(list: List<Feed>) = list.filter { feeds.add(address(it.url)) }
        return copy(
            sources = Sources(
                youtube = sources.youtube.mapValues { (_, ids) -> ids - channels }.filterValues { it.isNotEmpty() },
                substack = sources.substack.filter { authors.add(SourcesJson.normalizeSubstack(it)) },
                news = fresh(sources.news), papers = fresh(sources.papers), blogs = fresh(sources.blogs),
            ),
            saved = saved.filter { it.key !in savedKeys },
        )
    }

    /** Drops anything malformed. Everything from the network or a file goes through this before it is shown or stored. */
    fun cleaned(now: Long = System.currentTimeMillis()): Offer {
        fun feeds(list: List<Feed>) = list
            .filter { it.name.isNotBlank() && it.name.length <= MAX_TITLE && it.url.length <= MAX_URL && it.url.toHttpUrlOrNull() != null }
            .distinctBy { it.name }
        return Offer(
            Sources(
                youtube = sources.youtube.filterKeys { it.isNotBlank() && it.length <= MAX_TITLE }
                    .mapValues { (_, ids) -> ids.filter(SourcesJson.CHANNEL_ID::matches).distinct() }.filterValues { it.isNotEmpty() },
                substack = sources.substack.filter { it.length <= MAX_TITLE && SourcesJson.SUBSTACK_SLUG.matches(it) }.distinct(),
                news = feeds(sources.news), papers = feeds(sources.papers), blogs = feeds(sources.blogs),
            ),
            channelNames.filterValues { it.isNotBlank() }.mapValues { it.value.take(MAX_TITLE) },
            saved.mapNotNull { it.cleaned(now) }.distinctBy { it.key },
        )
    }

    private fun SharedItem.cleaned(now: Long): SharedItem? {
        val usable = when (group) {
            SyncGroup.SavedArticles -> category in MODULE_TYPES
            SyncGroup.SavedSubstack -> true
            SyncGroup.SavedVideos -> CourseIds.validVideoId(id) && category.isNotBlank()
            else -> false
        }
        if (!usable || id.isBlank() || id.length > MAX_URL) return null
        return copy(
            url = url.takeIf { it.length <= MAX_URL && it.toHttpUrlOrNull() != null }.orEmpty(), // still worth keeping for its text
            title = title.take(MAX_TITLE).ifBlank { "Untitled" }, source = source.take(MAX_TITLE), category = category.take(MAX_TITLE),
            publishedAt = publishedAt.coerceIn(0, now), thumbnail = thumbnail?.takeIf { it.startsWith("https://") && it.length <= MAX_URL },
        )
    }

    companion object {
        private const val MAX_TITLE = 1_000
        private const val MAX_URL = 4_000
        private val MODULE_TYPES = setOf("News", "Paper", "Blog")

        private fun feedKey(group: SyncGroup, f: Feed) = "$group|${f.name}"
        private fun substackKey(author: String) = "${SyncGroup.Substack}|$author"
        private fun channelKey(category: String, id: String) = "${SyncGroup.Youtube}|$category|$id"

        /** The same feed written with http or https, or with a closing slash, is one feed. */
        private fun address(url: String): String {
            val u = url.trim().toHttpUrlOrNull() ?: return url.trim()
            return u.host + u.encodedPath.trimEnd('/') + (u.encodedQuery?.let { "?$it" } ?: "")
        }

        /**
         * [current] plus everything in [incoming] it does not have. Nothing is removed or changed. A new feed whose name
         * is taken by a different feed gets a number, because items are filed under the feed's name.
         */
        fun merge(current: Sources, incoming: Sources): Sources {
            val add = Offer(incoming).newTo(current, emptySet()).sources
            val names = (current.news + current.papers + current.blogs).mapTo(HashSet()) { it.name }
            fun named(list: List<Feed>) = list.map { f ->
                val name = if (f.name !in names) f.name else generateSequence(2) { it + 1 }.map { "${f.name} ($it)" }.first { it !in names }
                names += name
                f.copy(name = name)
            }
            return current.copy(
                youtube = (current.youtube.keys + add.youtube.keys).associateWith { (current.youtube[it].orEmpty() + add.youtube[it].orEmpty()).distinct() },
                substack = current.substack + add.substack,
                news = current.news + named(add.news),
                papers = current.papers + named(add.papers),
                blogs = current.blogs + named(add.blogs),
            )
        }
    }
}
