package app.readingroom.data.prefs

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Result of the last "is there a newer NewPipeExtractor?" check. [latest] is empty until a check succeeds. */
data class ExtractorStatus(val bundled: String, val latest: String, val checkedAt: Long, val error: String) {
    val updateAvailable: Boolean get() = latest.isNotEmpty() && app.readingroom.update.ExtractorUpdateChecker.isNewer(latest, bundled)
}

data class LastSync(val at: Long, val summary: String, val errors: String)

/**
 * Everything that was `.env` + `system_state` in the web app.
 * Stored in app-private SharedPreferences. The Substack cookie lives here too: it is protected
 * by Android's per-app sandbox, not encrypted at rest (see README).
 */
class AppPrefs(context: Context) {
    private val sp = context.getSharedPreferences("reading_room", Context.MODE_PRIVATE)

    // ---- appearance (same three themes + text-size range as the web app) -------------------
    private val _theme = MutableStateFlow(sp.getString(K_THEME, "system") ?: "system")
    /** "system" | "light" | "sepia" | "dark" */
    val theme: StateFlow<String> = _theme.asStateFlow()

    fun setTheme(value: String) {
        sp.edit().putString(K_THEME, value).apply()
        _theme.value = value
    }

    /** Light -> sepia -> dark -> light, like the web app's toggle. */
    fun cycleTheme(currentEffective: String) {
        val order = listOf("light", "sepia", "dark")
        setTheme(order[(order.indexOf(currentEffective) + 1).mod(order.size)])
    }

    private val _fontSize = MutableStateFlow(sp.getInt(K_FONT, DEFAULT_FONT).coerceIn(MIN_FONT, MAX_FONT))
    /** Base size in "px" on the web scale (14..28, default 17). */
    val fontSize: StateFlow<Int> = _fontSize.asStateFlow()

    fun setFontSize(value: Int) {
        val v = value.coerceIn(MIN_FONT, MAX_FONT)
        sp.edit().putInt(K_FONT, v).apply()
        _fontSize.value = v
    }

    // ---- player ----------------------------------------------------------------------------
    private val _playerMode = MutableStateFlow(sp.getString(K_PLAYER, "native") ?: "native")
    /** "native" (Media3, background play) | "embed" (YouTube iframe in a WebView). */
    val playerMode: StateFlow<String> = _playerMode.asStateFlow()

    fun setPlayerMode(value: String) {
        sp.edit().putString(K_PLAYER, value).apply()
        _playerMode.value = value
    }

    private val _backgroundPlay = MutableStateFlow(sp.getBoolean(K_BG_PLAY, true))
    val backgroundPlay: StateFlow<Boolean> = _backgroundPlay.asStateFlow()

    fun setBackgroundPlay(value: Boolean) {
        sp.edit().putBoolean(K_BG_PLAY, value).apply()
        _backgroundPlay.value = value
    }

    private val _audioOnly = MutableStateFlow(sp.getBoolean(K_AUDIO_ONLY, false))
    /** Native player: play the audio stream only (saves data, like NewPipe's background mode). */
    val audioOnly: StateFlow<Boolean> = _audioOnly.asStateFlow()

    fun setAudioOnly(value: Boolean) {
        sp.edit().putBoolean(K_AUDIO_ONLY, value).apply()
        _audioOnly.value = value
    }

    private val _maxVideoHeight = MutableStateFlow(sp.getInt(K_MAX_HEIGHT, 720))
    val maxVideoHeight: StateFlow<Int> = _maxVideoHeight.asStateFlow()

    fun setMaxVideoHeight(value: Int) {
        sp.edit().putInt(K_MAX_HEIGHT, value).apply()
        _maxVideoHeight.value = value
    }

    // ---- reader ----------------------------------------------------------------------------
    private val _readerTrim = MutableStateFlow(sp.getString(K_TRIM, "light") ?: "light")
    /** "light" | "strict" (READER_TRIM in the web app). */
    val readerTrim: StateFlow<String> = _readerTrim.asStateFlow()

    fun setReaderTrim(value: String) {
        sp.edit().putString(K_TRIM, value).apply()
        _readerTrim.value = value
    }

    // ---- sync ------------------------------------------------------------------------------
    private val _syncHours = MutableStateFlow(sp.getInt(K_SYNC_HOURS, 6))
    /** WORKER_INTERVAL_HOURS. WorkManager's floor for periodic work is 15 minutes. */
    val syncHours: StateFlow<Int> = _syncHours.asStateFlow()

    fun setSyncHours(value: Int) {
        sp.edit().putInt(K_SYNC_HOURS, value).apply()
        _syncHours.value = value
    }

    var firstSyncRequested: Boolean
        get() = sp.getBoolean(K_FIRST_SYNC, false)
        set(v) = sp.edit().putBoolean(K_FIRST_SYNC, v).apply()

    // Last sync result, shown in Settings. Observable so the screen updates when a sync finishes.
    private val _lastSync = MutableStateFlow(LastSync(sp.getLong(K_LAST_AT, 0), sp.getString(K_LAST_SUMMARY, "") ?: "", sp.getString(K_LAST_ERRORS, "") ?: ""))
    val lastSync: StateFlow<LastSync> = _lastSync.asStateFlow()

    var lastSyncAt: Long
        get() = _lastSync.value.at
        set(v) { sp.edit().putLong(K_LAST_AT, v).apply(); _lastSync.value = _lastSync.value.copy(at = v) }

    var lastSyncSummary: String
        get() = _lastSync.value.summary
        set(v) { sp.edit().putString(K_LAST_SUMMARY, v).apply(); _lastSync.value = _lastSync.value.copy(summary = v) }

    var lastSyncErrors: String
        get() = _lastSync.value.errors
        set(v) { sp.edit().putString(K_LAST_ERRORS, v).apply(); _lastSync.value = _lastSync.value.copy(errors = v) }

    // ---- app updates -----------------------------------------------------------------------
    private val _autoUpdate = MutableStateFlow(sp.getBoolean(K_AUTO_UPDATE, true))
    /** Check for, download and (when possible) install new versions of this app without being asked. */
    val autoUpdate: StateFlow<Boolean> = _autoUpdate.asStateFlow()

    fun setAutoUpdate(value: Boolean) {
        sp.edit().putBoolean(K_AUTO_UPDATE, value).apply()
        _autoUpdate.value = value
    }

    /** Last successful check for a new version of this app. */
    var lastUpdateCheckAt: Long
        get() = sp.getLong(K_UPDATE_AT, 0)
        set(v) = sp.edit().putLong(K_UPDATE_AT, v).apply()

    private val _extractor = MutableStateFlow(
        ExtractorStatus(app.readingroom.BuildConfig.NEWPIPE_VERSION, sp.getString(K_EX_LATEST, "") ?: "", sp.getLong(K_EX_AT, 0), ""),
    )
    val extractorStatus: StateFlow<ExtractorStatus> = _extractor.asStateFlow()

    fun setExtractorStatus(latest: String?, checkedAt: Long, error: String) {
        val keep = latest ?: _extractor.value.latest
        sp.edit().putString(K_EX_LATEST, keep).putLong(K_EX_AT, checkedAt).apply()
        _extractor.value = _extractor.value.copy(latest = keep, checkedAt = checkedAt, error = error)
    }

    // ---- secrets / state -------------------------------------------------------------------
    private val _hasCookie = MutableStateFlow(!sp.getString(K_COOKIE, "").isNullOrBlank())
    val hasSubstackCookie: StateFlow<Boolean> = _hasCookie.asStateFlow()

    /** The `substack.sid` value only (not the whole Cookie header). Empty = anonymous. */
    var substackCookie: String
        get() = sp.getString(K_COOKIE, "") ?: ""
        set(v) {
            sp.edit().putString(K_COOKIE, v.trim()).apply()
            _hasCookie.value = v.isNotBlank()
        }

    /** JSON object author -> final feed host, for Substack publications on their own domain. */
    var dynamicReaderHosts: String
        get() = sp.getString(K_DYN_HOSTS, "") ?: ""
        set(v) = sp.edit().putString(K_DYN_HOSTS, v).apply()

    /** YouTube channel id -> name, learned during sync. The sources list holds ids only. */
    val channelNames: Map<String, String>
        get() = runCatching { JSONObject(sp.getString(K_CHANNELS, "{}") ?: "{}").let { o -> o.keys().asSequence().associateWith(o::getString) } }.getOrDefault(emptyMap())

    @Synchronized
    fun addChannelNames(names: Map<String, String>) {
        val known = channelNames
        val all = known + names
        if (all != known) sp.edit().putString(K_CHANNELS, JSONObject(all).toString()).apply()
    }

    companion object {
        const val MIN_FONT = 14
        const val MAX_FONT = 28
        const val DEFAULT_FONT = 17
        private const val K_THEME = "theme"
        private const val K_FONT = "font_size"
        private const val K_PLAYER = "player_mode"
        private const val K_BG_PLAY = "background_play"
        private const val K_AUDIO_ONLY = "audio_only"
        private const val K_MAX_HEIGHT = "max_video_height"
        private const val K_TRIM = "reader_trim"
        private const val K_SYNC_HOURS = "sync_hours"
        private const val K_FIRST_SYNC = "first_sync_requested"
        private const val K_LAST_AT = "last_sync_at"
        private const val K_LAST_SUMMARY = "last_sync_summary"
        private const val K_LAST_ERRORS = "last_sync_errors"
        private const val K_AUTO_UPDATE = "auto_update"
        private const val K_UPDATE_AT = "update_checked_at"
        private const val K_EX_LATEST = "extractor_latest"
        private const val K_EX_AT = "extractor_checked_at"
        private const val K_COOKIE = "substack_cookie"
        private const val K_CHANNELS = "youtube_channel_names"
        private const val K_DYN_HOSTS = "reader_hosts_dynamic"
    }
}
