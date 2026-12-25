package app.readingroom.youtube

import kotlinx.serialization.Serializable
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

@Serializable
data class SearchResult(
    /** "Video" or "Playlist". */
    val type: String,
    val id: String,
    val title: String,
    val channel: String,
    val thumbnail: String = "",
    val durationSeconds: Long? = null,
    val description: String = "",
) {
    val isPlaylist get() = type == TYPE_PLAYLIST

    companion object {
        const val TYPE_VIDEO = "Video"
        const val TYPE_PLAYLIST = "Playlist"
    }
}

data class PlaylistVideo(val videoId: String, val title: String, val channel: String, val thumbnail: String)
data class PlaylistData(val title: String, val channel: String, val videos: List<PlaylistVideo>)

/** What the player needs. Preference order: HLS, then video-only + audio merged, then a muxed stream. */
data class StreamData(
    val title: String,
    val uploader: String,
    val hlsUrl: String?,
    val videoUrl: String?,
    val audioUrl: String?,
    val muxedUrl: String?,
    val isLive: Boolean,
)

/**
 * The ONLY class that talks to NewPipeExtractor. When the extractor's API changes between
 * releases, this is the one file to adapt. Every call blocks on the network: call from Dispatchers.IO.
 *
 * Replaces the web app's YouTube Data API + Invidious fallback. No API key, no quota, no
 * instance list; in exchange it depends on NewPipe keeping up with YouTube's changes.
 */
class NewPipeClient {
    private val yt get() = ServiceList.YouTube

    // ---- search ----------------------------------------------------------------------------

    /** Up to [pages] result pages of videos (or playlists when [courseMode]). Unfiltered: see EduFilter. */
    fun search(query: String, courseMode: Boolean, pages: Int = 2): List<SearchResult> {
        val filter = if (courseMode) YoutubeSearchQueryHandlerFactory.PLAYLISTS else YoutubeSearchQueryHandlerFactory.VIDEOS
        val handler = yt.searchQHFactory.fromQuery(query, listOf(filter), "")
        val info = SearchInfo.getInfo(yt, handler)
        val items = ArrayList<InfoItem>(info.relatedItems)
        var next = info.nextPage
        var fetched = 1
        while (next != null && fetched < pages) {
            val page = SearchInfo.getMoreItems(yt, handler, next)
            items += page.items
            next = page.nextPage
            fetched++
        }
        return items.mapNotNull(::toResult)
    }

    private fun toResult(item: InfoItem): SearchResult? = when (item) {
        is StreamInfoItem -> videoId(item.url)?.let {
            SearchResult(
                type = SearchResult.TYPE_VIDEO, id = it, title = item.name.orEmpty(), channel = item.uploaderName.orEmpty(),
                thumbnail = bestThumb(item), durationSeconds = item.duration.takeIf { d -> d >= 0 },
                description = item.shortDescription.orEmpty(),
            )
        }
        is PlaylistInfoItem -> playlistId(item.url)?.let {
            SearchResult(
                type = SearchResult.TYPE_PLAYLIST, id = it, title = item.name.orEmpty(),
                channel = item.uploaderName.orEmpty(), thumbnail = bestThumb(item),
            )
        }
        else -> null
    }

    // ---- playlists (course lesson lists) ---------------------------------------------------

    fun playlist(playlistId: String, maxVideos: Int = 300): PlaylistData {
        val url = "https://www.youtube.com/playlist?list=$playlistId"
        val info = PlaylistInfo.getInfo(yt, url)
        val videos = LinkedHashMap<String, PlaylistVideo>()
        fun add(items: List<StreamInfoItem>) {
            for (s in items) {
                val id = videoId(s.url) ?: continue
                val name = s.name.orEmpty()
                // Deleted / private entries have a placeholder title and no uploader.
                if (name.isBlank() || name == "Deleted video" || name == "Private video" || s.uploaderName.isNullOrBlank()) continue
                if (videos.size < maxVideos) videos.putIfAbsent(id, PlaylistVideo(id, name, s.uploaderName.orEmpty(), bestThumb(s)))
            }
        }
        add(info.relatedItems)
        var next = info.nextPage
        while (next != null && videos.size < maxVideos) {
            val page = PlaylistInfo.getMoreItems(yt, url, next)
            add(page.items)
            next = page.nextPage
        }
        return PlaylistData(info.name.orEmpty().ifBlank { "Untitled course" }, info.uploaderName.orEmpty(), videos.values.toList())
    }

    // ---- channels (adding a source) ---------------------------------------------------------

    /** Accepts a UC… id, a /channel/UC… link, or an @handle / channel page link, and returns the UC… id. */
    fun channelId(input: String): String {
        val t = input.trim()
        CHANNEL_ID_IN_TEXT.find(t)?.let { return it.value }
        val url = when {
            "://" in t -> t
            else -> "https://www.youtube.com/" + t.removePrefix("/")
        }
        return ChannelInfo.getInfo(yt, url).id
    }

    // ---- playback --------------------------------------------------------------------------

    /** Resolves direct stream URLs. [maxHeight] caps the video-only stream chosen for merging. */
    fun stream(videoId: String, maxHeight: Int): StreamData {
        val info = StreamInfo.getInfo(yt, "https://www.youtube.com/watch?v=$videoId")
        val live = info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM

        val muxed = info.videoStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
            .maxByOrNull { it.height }
        val videoOnly = info.videoOnlyStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && it.height in 1..maxHeight }
            .let { all -> all.filter { it.format == MediaFormat.MPEG_4 }.ifEmpty { all } } // mp4/H.264 plays on the widest range of devices
            .maxByOrNull { it.height }
        val audio = info.audioStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
            // Multi-language videos list one audio stream per language. Take the uploader's original track,
            // never an auto-dubbed or audio-description one; single-track videos report no track type.
            .let { all ->
                all.filter { it.audioTrackType == AudioTrackType.ORIGINAL }
                    .ifEmpty { all.filter { it.audioTrackType == null } }
                    .ifEmpty { all.filter { it.audioTrackType != AudioTrackType.DUBBED && it.audioTrackType != AudioTrackType.DESCRIPTIVE } }
                    .ifEmpty { all }
            }
            .let { all -> all.filter { it.format == MediaFormat.M4A }.ifEmpty { all } }
            .maxByOrNull { it.averageBitrate }

        return StreamData(
            title = info.name.orEmpty(),
            uploader = info.uploaderName.orEmpty(),
            hlsUrl = info.hlsUrl?.takeIf { it.isNotBlank() },
            videoUrl = videoOnly?.content,
            audioUrl = audio?.content,
            muxedUrl = muxed?.content,
            isLive = live,
        )
    }

    // ---- helpers ---------------------------------------------------------------------------

    private fun bestThumb(item: InfoItem): String {
        val thumbs = item.thumbnails
        return (thumbs.firstOrNull { it.height in 150..400 } ?: thumbs.lastOrNull())?.url.orEmpty()
    }

    companion object {
        private val VIDEO_ID_IN_URL = Regex("[?&]v=([A-Za-z0-9_-]{11})")
        private val CHANNEL_ID_IN_TEXT = Regex("(?<![A-Za-z0-9_-])UC[A-Za-z0-9_-]{22}(?![A-Za-z0-9_-])")
        private val PLAYLIST_ID_IN_URL = Regex("[?&]list=([A-Za-z0-9_-]{10,64})")

        fun videoId(url: String?): String? = url?.let { VIDEO_ID_IN_URL.find(it)?.groupValues?.get(1) }
        fun playlistId(url: String?): String? = url?.let { PLAYLIST_ID_IN_URL.find(it)?.groupValues?.get(1) }
    }
}
