package app.readingroom.ui.components

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.readingroom.reader.ArticleHtml
import app.readingroom.reader.ReaderHosts
import app.readingroom.util.TextUtil
import app.readingroom.youtube.YoutubeLinks
import java.io.ByteArrayInputStream

/**
 * Shows article HTML. This replaces the web app's sandbox middleware (CSP + no scripts):
 *  - JavaScript, file/content access, geolocation and zoom UI are off;
 *  - only https sub-resources (images) may load, everything else gets an empty response;
 *  - a tapped link never navigates this view: in-app reader links (rrread://) go to
 *    [onReaderLink], ordinary http(s) links open in the system browser, other schemes are dropped.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArticleWebView(
    html: String,
    background: Int,
    onReaderLink: (String) -> Unit,
    onVideoLink: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val onReader by rememberUpdatedState(onReaderLink)
    val onVideo by rememberUpdatedState(onVideoLink)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    databaseEnabled = false
                    setGeolocationEnabled(false)
                    setSupportZoom(false)
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    cacheMode = WebSettings.LOAD_DEFAULT
                    blockNetworkImage = false
                }
                isHorizontalScrollBarEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val uri = request.url
                        when (uri.scheme?.lowercase()) {
                            ReaderHosts.LINK_SCHEME -> uri.getQueryParameter("u")?.let { onReader(it) }
                            "https", "http" -> if (YoutubeLinks.videoId(uri.toString()) != null) {
                                onVideo(YoutubeLinks.videoId(uri.toString())!!) // plays in the app's own player
                            } else try {
                                view.context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (_: ActivityNotFoundException) {
                            }
                            else -> Unit
                        }
                        return true
                    }

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val scheme = request.url.scheme?.lowercase()
                        // The page itself is served from a string, and WebView reports that main-frame load as a
                        // data: request, so it must be let through. Blocking it shows "Webpage not available".
                        if (request.isForMainFrame) return null
                        // Sub-resources: https only (images); data: needs no network.
                        return if (scheme == "https" || scheme == "data") null else blocked()
                    }
                }
            }
        },
        update = { web ->
            web.setBackgroundColor(background)
            if (web.tag != html) {
                web.tag = html
                web.loadDataWithBaseURL(ArticleHtml.BASE_URL, html, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
    )
}

private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

/** Opens [url] in the system browser. */
fun openExternally(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
    }
}

/** Opens Android's share sheet with the title and link. The user picks the app; nothing is sent by Reading Room itself. */
fun shareLink(context: android.content.Context, title: String, url: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, TextUtil.shareText(title, url))
    if (title.isNotBlank()) send.putExtra(Intent.EXTRA_SUBJECT, title)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
