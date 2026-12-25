package app.readingroom.player

import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.readingroom.ReadingRoomApp

/**
 * Wraps the app's single player in a MediaSession: lock-screen / notification controls and
 * background playback. The player itself belongs to [PlaybackManager] and outlives this service.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val container = (application as ReadingRoomApp).container
        session = MediaSession.Builder(this, container.playback.player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping the app away stops playback unless it is actively playing in the background. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.release() // releases the session only; the player is owned by PlaybackManager
        session = null
        super.onDestroy()
    }
}
