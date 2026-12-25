package app.readingroom.ui.components

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.View
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import app.readingroom.BuildConfig
import app.readingroom.ui.theme.LocalContainer
import app.readingroom.youtube.CourseIds
import kotlinx.coroutines.delay

/**
 * 16:9 video area. Native Media3 playback by default (background play, lock-screen controls);
 * if the stream cannot be played, or "Player: YouTube embed" is chosen in Settings, the
 * official iframe player is shown instead. [onProgress] gets 0..1 about every two seconds while
 * a video is playing; [onEnded] fires once at the end.
 */
@Composable
fun VideoPlayer(
    videoId: String,
    title: String,
    modifier: Modifier = Modifier,
    onProgress: (Float) -> Unit = {},
    onEnded: () -> Unit = {},
) {
    val container = LocalContainer.current
    val pm = container.playback
    val state by pm.state.collectAsState()
    val progress by rememberUpdatedState(onProgress)
    val ended by rememberUpdatedState(onEnded)
    val mode by container.prefs.playerMode.collectAsState()
    val audioOnly by container.prefs.audioOnly.collectAsState()
    var fullscreen by rememberSaveable { mutableStateOf(false) }

    // "Open in YouTube": no in-app playback; tapping hands the video to the YouTube app or browser.
    if (mode == "external") {
        val context = LocalContext.current
        Box(
            modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)
                .clickable { openExternally(context, "https://www.youtube.com/watch?v=$videoId") },
            contentAlignment = Alignment.Center,
        ) { Text("Open in YouTube", color = Color.White) }
        LaunchedEffect(videoId) { runCatching { container.history.add(videoId, title) } }
        return
    }

    LaunchedEffect(videoId) {
        pm.load(videoId, title)
        runCatching { container.history.add(videoId, title) }
    }

    val ready = state.videoId == videoId
    val embed = ready && state.useEmbed
    val loading = !ready || state.loading

    @Composable
    fun surface(m: Modifier) = PlayerSurface(
        videoId, loading, embed, audioOnly, fullscreen,
        onToggleAudio = { pm.setAudioOnly(!audioOnly) }, onToggleFullscreen = { fullscreen = !fullscreen },
        onProgress = { progress(it) }, onEnded = { ended() }, modifier = m,
    )

    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            if (!fullscreen) surface(Modifier.matchParentSize())
        }
        if (fullscreen) {
            // A full-window dialog, landscape, system bars hidden. The player itself is shared, so playback does not restart.
            Dialog(onDismissRequest = { fullscreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                ImmersiveLandscape(LocalView.current)
                Box(Modifier.fillMaxSize().background(Color.Black)) { surface(Modifier.fillMaxSize()) }
            }
        }
        if (ready) {
            state.note?.let {
                Text(it + " Showing the YouTube player instead.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
            }
        }
    }
}

@Composable
private fun ImmersiveLandscape(dialogContent: View) {
    val context = LocalContext.current
    val window = (dialogContent.parent as? DialogWindowProvider)?.window
    DisposableEffect(Unit) {
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
        val previous = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window?.let { w ->
            WindowInsetsControllerCompat(w, w.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        onDispose { activity?.requestedOrientation = previous }
    }
}

/** The picture (native, embed or spinner) plus small overlay controls: Audio only and Full screen. */
@Composable
private fun PlayerSurface(
    videoId: String,
    loading: Boolean,
    embed: Boolean,
    audioOnly: Boolean,
    fullscreen: Boolean,
    onToggleAudio: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onProgress: (Float) -> Unit,
    onEnded: () -> Unit,
    modifier: Modifier,
) {
    val pm = LocalContainer.current.playback
    var controlsVisible by remember { mutableStateOf(true) }
    Box(modifier) {
        when {
            loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            embed -> EmbedPlayer(videoId, Modifier.matchParentSize(), onProgress = onProgress, onEnded = onEnded)
            else -> {
                NativePlayer(Modifier.matchParentSize(), onControlsVisible = { controlsVisible = it })
                if (audioOnly) Text("Audio only", color = Color.White.copy(alpha = 0.7f), modifier = Modifier.align(Alignment.Center))
                // Native path: poll position and watch for the end of the stream.
                LaunchedEffect(videoId) {
                    while (true) {
                        delay(2000)
                        pm.progress()?.let { onProgress(it) }
                    }
                }
                DisposableEffect(videoId) {
                    val l = object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED) onEnded()
                        }
                    }
                    pm.player.addListener(l)
                    onDispose { pm.player.removeListener(l) }
                }
            }
        }
        if (!loading && (embed || controlsVisible)) {
            Row(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!embed) Chip(if (audioOnly) "Show video" else "Audio only", onToggleAudio)
                Chip(if (fullscreen) "Exit full screen" else "Full screen", onToggleFullscreen)
            }
        }
    }
}

@Composable
private fun Chip(text: String, onClick: () -> Unit) {
    Text(
        text, color = Color.White, style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.background(Color(0x99000000), RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

/**
 * Asks the window for a layout pass once this view has been given its size. The surface a video is drawn on is only
 * created during such a pass, and Compose does not start one when it places a view on a screen that is already
 * showing: the sound then plays over a black box until the screen is touched.
 */
private fun View.redrawWhenPlaced() = addOnLayoutChangeListener { v, l, t, r, b, oldL, oldT, oldR, oldB ->
    if (l != oldL || t != oldT || r != oldR || b != oldB) v.post { v.rootView.requestLayout() }
}

@Composable
private fun NativePlayer(modifier: Modifier, onControlsVisible: (Boolean) -> Unit) {
    val pm = LocalContainer.current.playback
    val onVisible by rememberUpdatedState(onControlsVisible)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            PlayerView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                player = pm.player
                useController = true
                setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> onVisible(v == View.VISIBLE) })
                redrawWhenPlaced()
            }
        },
        onRelease = { it.player = null }, // the player outlives this view (background playback)
    )
}

/**
 * The official YouTube iframe player in a WebView. This is the only WebView in the app with
 * JavaScript on, and it is confined to YouTube: every navigation away from the player is refused.
 * The page reports state and position back through the `RR` bridge.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EmbedPlayer(videoId: String, modifier: Modifier = Modifier, onProgress: (Float) -> Unit = {}, onEnded: () -> Unit = {}) {
    if (!CourseIds.validVideoId(videoId)) {
        Box(modifier, contentAlignment = Alignment.Center) { Text("Invalid video id.", color = Color.White) }
        return
    }
    val progress by rememberUpdatedState(onProgress)
    val ended by rememberUpdatedState(onEnded)
    val context = LocalContext.current
    var failed by remember(videoId) { mutableStateOf<Int?>(null) }
    failed?.let { code ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("YouTube won't play this video here (error $code).", color = Color.White, style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { openExternally(context, "https://www.youtube.com/watch?v=$videoId") }) { Text("Open in YouTube", color = Color.White) }
        }
        return
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val main = Handler(Looper.getMainLooper())
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                redrawWhenPlaced()
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.javaScriptEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.isForMainFrame
                }
                addJavascriptInterface(object {
                    @JavascriptInterface fun onError(code: Int) { main.post { failed = code } }
                    @JavascriptInterface fun onState(state: Int) { if (state == 0) main.post { ended() } }
                    @JavascriptInterface fun onTime(current: Double, duration: Double) {
                        if (duration > 0) main.post { progress((current / duration).toFloat().coerceIn(0f, 1f)) }
                    }
                }, "RR")
                loadDataWithBaseURL("$APP_ORIGIN/", embedHtml(videoId), "text/html", "utf-8", null)
            }
        },
        onRelease = {
            it.removeJavascriptInterface("RR")
            it.destroy()
        },
    )
}

/** YouTube only plays embeds that say who they are; for an app that is https:// plus its application id. */
private const val APP_ORIGIN = "https://${BuildConfig.APPLICATION_ID}"

private fun embedHtml(videoId: String) = """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{position:absolute;inset:0;width:100%;height:100%}</style></head>
<body><div id="p"></div>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
var pl;
function onYouTubeIframeAPIReady(){
  pl=new YT.Player('p',{width:'100%',height:'100%',videoId:'$videoId',
    playerVars:{playsinline:1,rel:0,modestbranding:1,autoplay:1,origin:'$APP_ORIGIN'},
    events:{onError:function(e){RR.onError(e.data)},
            onStateChange:function(e){RR.onState(e.data)},
            onReady:function(){setInterval(function(){try{RR.onTime(pl.getCurrentTime(),pl.getDuration())}catch(x){}},2000)}}});
}
</script></body></html>"""
