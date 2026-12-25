package app.readingroom.player

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.readingroom.data.prefs.AppPrefs
import app.readingroom.net.Http
import app.readingroom.youtube.NewPipeClient
import app.readingroom.youtube.StreamData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlayerState(
    val videoId: String? = null,
    val title: String = "",
    val loading: Boolean = false,
    /** True when native playback failed (or the user chose the embed): the UI then shows the YouTube iframe. */
    val useEmbed: Boolean = false,
    val note: String? = null,
)

/**
 * One ExoPlayer for the whole app, so playback survives screen changes and can continue in the
 * background through [PlaybackService] (which wraps this player in a MediaSession).
 *
 * Playback path: NewPipeExtractor resolves direct stream URLs -> Media3 plays them. This is the
 * part most exposed to YouTube changing its delivery (signature / PoToken rules), so any
 * failure falls back to the official iframe player instead of leaving a dead screen.
 * All methods must be called on the main thread.
 */
class PlaybackManager(
    private val context: Context,
    private val client: NewPipeClient,
    private val prefs: AppPrefs,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var exo: ExoPlayer? = null
    private var loadJob: Job? = null
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    /** The shared player. Created on first use. */
    val player: ExoPlayer
        get() = exo ?: ExoPlayer.Builder(context)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .also { p ->
                applyAudioOnly(p, prefs.audioOnly.value)
                p.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        playing = player.playWhenReady && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
                    }

                    override fun onPlayerError(error: PlaybackException) = fallBackToEmbed("Native playback failed (${error.errorCodeName}).")
                })
                exo = p
            }

    /** True while something is (about to be) playing, on screen or in the background. Safe to read from any thread. */
    @Volatile var playing = false
        private set

    /** Turns the video track off (audio only) or on. Remembered across launches. */
    fun setAudioOnly(on: Boolean) {
        prefs.setAudioOnly(on)
        applyAudioOnly(player, on)
    }

    private fun applyAudioOnly(p: ExoPlayer, on: Boolean) {
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, on).build()
    }

    /** Starts (or keeps) [videoId] playing. A no-op when that video is already loaded and healthy. */
    fun load(videoId: String, title: String) {
        val cur = _state.value
        if (cur.videoId == videoId && (cur.loading || cur.useEmbed || exo?.mediaItemCount?.let { it > 0 } == true)) return
        loadJob?.cancel()
        exo?.stop()
        if (prefs.playerMode.value == "embed") {
            _state.value = PlayerState(videoId, title, useEmbed = true)
            return
        }
        _state.value = PlayerState(videoId, title, loading = true)
        loadJob = scope.launch {
            try {
                val stream = withContext(Dispatchers.IO) { client.stream(videoId, prefs.maxVideoHeight.value) }
                if (_state.value.videoId != videoId) return@launch
                val source = buildSource(videoId, title.ifBlank { stream.title }, stream)
                    ?: return@launch fallBackToEmbed("No playable stream was found.")
                ensureServiceStarted()
                player.setMediaSource(source)
                player.prepare()
                player.playWhenReady = true
                _state.value = _state.value.copy(loading = false, title = title.ifBlank { stream.title })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fallBackToEmbed("Stream lookup failed.")
            }
        }
    }

    /** Fraction watched, 0..1, or null when nothing is loaded / duration unknown (live). */
    fun progress(): Float? {
        val p = exo ?: return null
        val d = p.duration
        if (d == C.TIME_UNSET || d <= 0 || p.mediaItemCount == 0) return null
        return (p.currentPosition.toFloat() / d).coerceIn(0f, 1f)
    }

    fun pause() {
        exo?.pause()
    }

    fun stop() {
        loadJob?.cancel()
        exo?.stop()
        exo?.clearMediaItems()
        _state.value = PlayerState()
    }

    /** User asked to switch to the iframe player for the current video (e.g. native stream is stuck). */
    fun useEmbedForCurrent() = fallBackToEmbed(null)

    private fun fallBackToEmbed(note: String?) {
        exo?.stop()
        exo?.clearMediaItems()
        val cur = _state.value
        if (cur.videoId != null) _state.value = cur.copy(loading = false, useEmbed = true, note = note)
    }

    private fun buildSource(videoId: String, title: String, s: StreamData): MediaSource? {
        // The same network stack that looked the stream up: YouTube ties stream links to the address that asked for them.
        val http = OkHttpDataSource.Factory(Http.streaming).setUserAgent(Http.USER_AGENT)
        val chunked = ChunkedDataSource.Factory(http)
        val meta = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(s.uploader)
            .setArtworkUri(android.net.Uri.parse("https://i.ytimg.com/vi/$videoId/hqdefault.jpg"))
            .build()
        fun item(url: String) = MediaItem.Builder().setUri(url).setMediaId(videoId).setMediaMetadata(meta).build()
        fun progressive(url: String) = ProgressiveMediaSource.Factory(chunked).createMediaSource(item(url))

        return when {
            s.hlsUrl != null && (s.isLive || (s.videoUrl == null && s.muxedUrl == null)) ->
                HlsMediaSource.Factory(http).createMediaSource(item(s.hlsUrl))
            s.videoUrl != null && s.audioUrl != null -> MergingMediaSource(progressive(s.videoUrl), progressive(s.audioUrl))
            s.muxedUrl != null -> progressive(s.muxedUrl)
            s.hlsUrl != null -> HlsMediaSource.Factory(http).createMediaSource(item(s.hlsUrl))
            else -> null
        }
    }

    /**
     * A MediaSessionService only runs once a controller is connected to it. Connecting one here
     * is what lets playback continue (with a notification) after the app is backgrounded.
     */
    private fun ensureServiceStarted() {
        if (controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(context, token).buildAsync()
    }
}
