package app.readingroom.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import app.readingroom.BuildConfig
import app.readingroom.data.prefs.AppPrefs
import app.readingroom.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val manifest: UpdateManifest) : UpdateState
    data class Downloading(val manifest: UpdateManifest, val percent: Int) : UpdateState
    /** Downloaded and verified; one tap away from being installed. */
    data class Ready(val manifest: UpdateManifest) : UpdateState
    data class Installing(val manifest: UpdateManifest) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * Updates the app itself from its GitHub releases.
 *
 * Reads `update.json` from the latest release through GitHub's plain download URL, not the REST API:
 * the API allows 60 requests an hour per IP address, which mobile carriers share between many people.
 *
 * An APK is only offered for install when its size and SHA-256 match the manifest, it is this package,
 * it is newer than what is installed, and it is signed with the same key. Android checks the
 * signature again itself.
 */
class AppUpdater(private val context: Context, private val prefs: AppPrefs, private val isPlaying: () -> Boolean) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Set by MainActivity. A silent install closes the app, so it only happens while this is false. */
    @Volatile var appVisible = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private val dir get() = File(context.cacheDir, "updates")
    private fun apkFor(m: UpdateManifest) = File(dir, "${m.versionCode}-${m.sha256.take(12)}.apk")

    private val downloads = Http.client.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    // For buttons: these keep going when the user leaves the screen.
    fun startCheck() { scope.launch { check() } }
    fun startDownload() { scope.launch { download() } }
    fun startInstall() { scope.launch { install() } }

    /** Asks GitHub for the latest release. Never throws; the result is in [state]. */
    suspend fun check() = lock.withLock { checkLocked() }

    /** Downloads and verifies the update found by [check]. */
    suspend fun download() = lock.withLock { downloadLocked() }

    /** Used at launch and by [AppUpdateWorker]: check at most every [minHours], then download unless on metered data. */
    suspend fun checkAndDownloadIfDue(minHours: Int = 12) {
        if (!prefs.autoUpdate.value) return
        lock.withLock {
            val due = System.currentTimeMillis() - prefs.lastUpdateCheckAt >= minHours * 3_600_000L
            val known = _state.value
            // After a restart the state is Idle: check again so an update that is already downloaded is offered.
            if (due || known is UpdateState.Idle || known is UpdateState.Failed) checkLocked()
            val metered = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true
            if (_state.value is UpdateState.Available && !metered) downloadLocked()
        }
    }

    private suspend fun checkLocked() {
        val before = _state.value
        if (before is UpdateState.Installing) return
        _state.value = UpdateState.Checking
        try {
            val m = withContext(Dispatchers.IO) { UpdateManifest.parse(Http.getBytes(MANIFEST_URL).body.decodeToString()) }
            prefs.lastUpdateCheckAt = System.currentTimeMillis()
            if (!m.isNewerThan(BuildConfig.VERSION_CODE)) {
                withContext(Dispatchers.IO) { dir.deleteRecursively() }
                _state.value = UpdateState.UpToDate
                return
            }
            val file = apkFor(m)
            val ready = withContext(Dispatchers.IO) { file.exists() && runCatching { verify(file, m) }.isSuccess }
            _state.value = if (ready) UpdateState.Ready(m) else UpdateState.Available(m)
        } catch (e: CancellationException) {
            _state.value = before
            throw e
        } catch (e: Exception) {
            _state.value = UpdateState.Failed("Could not check for updates: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun downloadLocked() {
        val m = (_state.value as? UpdateState.Available)?.manifest ?: return
        _state.value = UpdateState.Downloading(m, 0)
        val part = File(dir, "download.part")
        try {
            withContext(Dispatchers.IO) {
                dir.deleteRecursively()
                if (!dir.mkdirs()) throw IOException("no storage space for the update")
                fetch(m, part)
                verify(part, m)
                if (!part.renameTo(apkFor(m))) throw IOException("could not save the update")
            }
            _state.value = UpdateState.Ready(m)
        } catch (e: CancellationException) {
            part.delete()
            _state.value = UpdateState.Available(m)
            throw e
        } catch (e: Exception) {
            part.delete()
            _state.value = UpdateState.Failed("Update download failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun fetch(m: UpdateManifest, to: File) {
        downloads.newCall(Request.Builder().url(APK_URL).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val input = r.body?.byteStream() ?: throw IOException("empty response")
            to.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > m.size) throw IOException("the file is larger than expected")
                    out.write(buf, 0, n)
                    val percent = (total * 100 / m.size).toInt()
                    if ((_state.value as? UpdateState.Downloading)?.percent != percent) _state.value = UpdateState.Downloading(m, percent)
                }
            }
        }
    }

    /** Throws unless [file] is exactly the promised APK and can replace the installed app. */
    private fun verify(file: File, m: UpdateManifest) {
        if (file.length() != m.size) throw IOException("the file is incomplete")
        if (sha256(file) != m.sha256) throw IOException("the checksum does not match")
        val pm = context.packageManager
        val apk = pm.getPackageArchiveInfo(file.path, SIGNERS) ?: throw IOException("not a valid APK")
        if (apk.packageName != context.packageName) throw IOException("the APK is for a different app")
        if (versionOf(apk) != m.versionCode.toLong()) throw IOException("the APK version does not match update.json")
        val mine = signers(pm.getPackageInfo(context.packageName, SIGNERS))
        val theirs = signers(apk)
        // Some Android versions do not report archive signers; the system installer still checks them.
        if (theirs.isNotEmpty() && theirs != mine) throw IOException("the update is signed with a different key than this app")
    }

    /**
     * Hands the verified APK to Android. [silent] is for background runs: it gives up instead of showing a prompt.
     * From Android 12 an app may update itself without a prompt; before that Android asks every time.
     */
    suspend fun install(silent: Boolean = false) = lock.withLock {
        val m = (_state.value as? UpdateState.Ready)?.manifest ?: return@withLock
        if (silent && (Build.VERSION.SDK_INT < 31 || appVisible || isPlaying())) return@withLock
        _state.value = UpdateState.Installing(m)
        try {
            withContext(Dispatchers.IO) {
                val file = apkFor(m)
                verify(file, m) // it may have been sitting in the cache for days
                val installer = context.packageManager.packageInstaller
                installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    setSize(file.length())
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("app.apk", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val intent = Intent(context, InstallResultReceiver::class.java).putExtra(InstallResultReceiver.EXTRA_SILENT, silent)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
                }
            }
            // If a system prompt (Play Protect, for example) is dismissed, Android may not report back for a long time.
            // Offer the update again then; installing again replaces the unanswered attempt.
            scope.launch {
                delay(RETRY_AFTER_MS)
                if (_state.value == UpdateState.Installing(m)) _state.value = UpdateState.Ready(m)
            }
        } catch (e: CancellationException) {
            _state.value = UpdateState.Ready(m)
            throw e
        } catch (e: Exception) {
            _state.value = UpdateState.Failed("Could not install the update: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** The install did not finish (cancelled, or it needs a tap): keep the download and offer it again. */
    internal fun installNotFinished(error: String?) {
        val m = (_state.value as? UpdateState.Installing)?.manifest ?: return
        _state.value = if (error == null) UpdateState.Ready(m) else UpdateState.Failed("Could not install the update: $error")
    }

    private fun versionOf(p: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()

    private fun signers(p: PackageInfo): Set<String> {
        val certs = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") p.signatures
        return certs.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    companion object {
        private const val RETRY_AFTER_MS = 60_000L
        private const val RELEASES = "https://github.com/${BuildConfig.UPDATE_REPO}/releases"
        const val RELEASES_PAGE = "$RELEASES/latest"
        private const val MANIFEST_URL = "$RELEASES/latest/download/update.json"
        private const val APK_URL = "$RELEASES/latest/download/ReadingRoom.apk"

        @Suppress("DEPRECATION")
        private val SIGNERS = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    }
}
