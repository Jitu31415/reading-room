package app.readingroom.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import app.readingroom.data.prefs.AppPrefs
import app.readingroom.data.repo.LocalHits
import app.readingroom.ingest.Scheduler
import app.readingroom.reader.ReaderResult
import app.readingroom.reader.ReaderService
import app.readingroom.update.ExtractorUpdateChecker
import app.readingroom.ui.DetailScaffold
import app.readingroom.ui.ItemRoute
import app.readingroom.ui.PlayRoute
import app.readingroom.ui.SourcesRoute
import app.readingroom.ui.SubstackItemRoute
import app.readingroom.ui.components.ArticleWebView
import app.readingroom.ui.components.EmptyState
import app.readingroom.ui.components.ErrorNote
import app.readingroom.ui.components.Pills
import app.readingroom.ui.components.RssCard
import app.readingroom.ui.components.SectionTitle
import app.readingroom.ui.components.ShareButton
import app.readingroom.ui.components.SubstackCard
import app.readingroom.ui.components.UpdateSettings
import app.readingroom.ui.components.VideoCard
import app.readingroom.ui.components.openExternally
import app.readingroom.ui.theme.LocalContainer
import app.readingroom.ui.theme.rememberTokens
import app.readingroom.util.DateUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---- Saved -------------------------------------------------------------------------------------

@Composable
fun SavedScreen(nav: NavHostController, tab: String) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf(tab.ifEmpty { "articles" }) }
    val rss by remember { c.reading.savedRss(500) }.collectAsState(emptyList())
    val subs by remember { c.reading.savedSubstack(500) }.collectAsState(emptyList())
    val vids by remember { c.reading.savedVideos(500) }.collectAsState(emptyList())

    DetailScaffold(title = "Saved", nav = nav) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Pills(
                listOf("articles" to "Articles (${rss.size})", "substack" to "Substack (${subs.size})", "videos" to "Videos (${vids.size})"),
                selected, { selected = it }, Modifier.padding(vertical = 8.dp),
            )
            when (selected) {
                "substack" -> if (subs.isEmpty()) EmptyState("No saved Substack articles.") else LazyColumn {
                    items(subs, key = { it.articleId }) { r -> SubstackCard(r, { nav.navigate(SubstackItemRoute(r.articleId)) }, { scope.launch { c.reading.toggleSaveSubstack(r.articleId) } }) }
                }
                "videos" -> if (vids.isEmpty()) EmptyState("No saved videos.") else LazyColumn {
                    items(vids, key = { it.videoId }) { v -> VideoCard(v, { nav.navigate(PlayRoute(v.videoId, v.title)) }, { scope.launch { c.reading.toggleSaveVideo(v.videoId) } }) }
                }
                else -> if (rss.isEmpty()) EmptyState("No saved articles.") else LazyColumn {
                    items(rss, key = { it.itemId }) { r -> RssCard(r, { nav.navigate(ItemRoute(r.itemId)) }, { scope.launch { c.reading.toggleSaveRss(r.itemId) } }, showModule = true) }
                }
            }
        }
    }
}

// ---- Local search ------------------------------------------------------------------------------

@Composable
fun SearchScreen(nav: NavHostController, initial: String) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf(initial) }
    var deep by rememberSaveable { mutableStateOf(false) }
    var hits by remember { mutableStateOf<LocalHits?>(null) }

    // Debounced: typing does not run a query per keystroke. Re-runs when a saved/unsaved star changes the data.
    LaunchedEffect(query, deep) {
        if (query.isBlank()) { hits = null; return@LaunchedEffect }
        delay(300)
        hits = c.reading.search(query, deep)
    }

    DetailScaffold(title = "Search", nav = nav) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true, label = { Text("Search your library") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = {}),
            )
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = deep, onClick = { deep = !deep }, label = { Text("Search article text too") })
            }
            val h = hits
            when {
                h == null -> EmptyState("Searches titles, sources and channels on this device.")
                h.total == 0 -> EmptyState("Nothing found for “${query.trim()}”.")
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    if (h.rss.isNotEmpty()) {
                        item { SectionTitle("Articles") }
                        items(h.rss, key = { "r" + it.itemId }) { r -> RssCard(r, { nav.navigate(ItemRoute(r.itemId)) }, { scope.launch { c.reading.toggleSaveRss(r.itemId) } }, showModule = true) }
                    }
                    if (h.substack.isNotEmpty()) {
                        item { SectionTitle("Substack") }
                        items(h.substack, key = { "s" + it.articleId }) { r -> SubstackCard(r, { nav.navigate(SubstackItemRoute(r.articleId)) }, { scope.launch { c.reading.toggleSaveSubstack(r.articleId) } }) }
                    }
                    if (h.videos.isNotEmpty()) {
                        item { SectionTitle("Videos") }
                        items(h.videos, key = { "v" + it.videoId }) { v -> VideoCard(v, { nav.navigate(PlayRoute(v.videoId, v.title)) }, { scope.launch { c.reading.toggleSaveVideo(v.videoId) } }) }
                    }
                }
            }
        }
    }
}

// ---- Reader view -------------------------------------------------------------------------------

@Composable
fun ReaderScreen(nav: NavHostController, url: String, startFull: Boolean) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val tokens = rememberTokens(c.prefs)
    val fontSize by c.prefs.fontSize.collectAsState()
    var full by rememberSaveable { mutableStateOf(startFull) }
    val result by produceState<ReaderResult?>(null, url, full) {
        value = null
        value = c.reader.read(url, full)
    }

    DetailScaffold(
        title = (result as? ReaderResult.Ok)?.article?.site?.ifBlank { null } ?: "Reader", nav = nav,
        actions = {
            TextButton(onClick = { full = !full }) { Text(if (full) "Article view" else "Full page") }
            TextButton(onClick = { openExternally(context, url) }) { Text("Browser") }
            ShareButton((result as? ReaderResult.Ok)?.article?.title.orEmpty(), url)
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val r = result) {
                null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is ReaderResult.Failed -> Column(Modifier.fillMaxSize()) {
                    ErrorNote(r.message)
                    OutlinedButton(onClick = { openExternally(context, url) }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Open in browser instead") }
                }
                is ReaderResult.Ok -> {
                    val html = remember(r, tokens, fontSize) { ReaderService.readerPageHtml(r, tokens, fontSize) }
                    ArticleWebView(html, tokens.bg.toInt(), onReaderLink = { nav.openReader(it, full) }, onVideoLink = { nav.navigate(PlayRoute(it)) }, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

// ---- Settings ----------------------------------------------------------------------------------

@Composable
fun SettingsScreen(nav: NavHostController) {
    val c = LocalContainer.current
    val prefs = c.prefs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val theme by prefs.theme.collectAsState()
    val fontSize by prefs.fontSize.collectAsState()
    val playerMode by prefs.playerMode.collectAsState()
    val bgPlay by prefs.backgroundPlay.collectAsState()
    val maxHeight by prefs.maxVideoHeight.collectAsState()
    val trim by prefs.readerTrim.collectAsState()
    val syncHours by prefs.syncHours.collectAsState()
    val last by prefs.lastSync.collectAsState()
    val hasCookie by prefs.hasSubstackCookie.collectAsState()
    val syncing by remember { Scheduler.syncing(context) }.collectAsState(false)
    var cookie by rememberSaveable { mutableStateOf("") }
    var cacheCleared by remember { mutableStateOf(false) }
    val engine by prefs.extractorStatus.collectAsState()
    var checking by remember { mutableStateOf(false) }

    var notifGranted by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifGranted = it }

    DetailScaffold(title = "Settings", nav = nav) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Group("Appearance") {
                Choice("Theme", listOf("system" to "System", "light" to "Light", "sepia" to "Sepia", "dark" to "Dark"), theme, prefs::setTheme)
                Text("Text size: $fontSize", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                Slider(
                    value = fontSize.toFloat(), onValueChange = { prefs.setFontSize(it.toInt()) },
                    valueRange = AppPrefs.MIN_FONT.toFloat()..AppPrefs.MAX_FONT.toFloat(), steps = AppPrefs.MAX_FONT - AppPrefs.MIN_FONT - 1,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            Group("Video player") {
                Choice("Player", listOf("native" to "Native", "embed" to "YouTube embed", "external" to "Open in YouTube"), playerMode, prefs::setPlayerMode)
                Choice("Max quality (native)", listOf(360, 480, 720, 1080).map { it.toString() to "${it}p" }, maxHeight.toString()) { prefs.setMaxVideoHeight(it.toInt()) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Keep playing in the background")
                        Text("Native player only.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = bgPlay, onCheckedChange = prefs::setBackgroundPlay)
                }
                if (!notifGranted) {
                    OutlinedButton(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Allow playback notification") }
                }
            }

            Group("Reader") {
                Choice("Cleanup", listOf("light" to "Light", "strict" to "Strict"), trim, prefs::setReaderTrim)
                Text(
                    "Strict removes more page furniture (related links, share bars) but may cut real content.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            Group("Sync") {
                Choice("Every", listOf(1, 3, 6, 12, 24).map { it.toString() to "${it}h" }, syncHours.toString()) {
                    prefs.setSyncHours(it.toInt())
                    Scheduler.schedulePeriodic(context, it.toInt())
                }
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { Scheduler.runNow(context) }, enabled = !syncing) { Text(if (syncing) "Syncing…" else "Sync now") }
                }
                val lastText = if (last.at > 0) "Last sync ${DateUtil.ago(last.at)}: ${last.summary}" else "Not synced yet."
                Text(lastText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                if (last.errors.isNotBlank()) Text(last.errors, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { nav.navigate(SourcesRoute) }) { Text("Add / remove sources") }
                    OutlinedButton(onClick = { nav.navigate(app.readingroom.ui.SourcesJsonRoute) }) { Text("Edit sources JSON") }
                }
            }

            Group("Wi-Fi sync") {
                Text(
                    "Copy sources and saved items between your own devices on the same Wi-Fi. You choose what is shared and what is added.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp),
                )
                OutlinedButton(onClick = { nav.navigate(app.readingroom.ui.LanSyncRoute) }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { Text("Sync with another device") }
            }

            Group("Backup") { BackupSettings(nav) }

            Group("Substack account") {
                Text(
                    if (hasCookie) "A cookie is saved: full text is fetched for paywalled posts you can read." else "No cookie: paywalled posts show only the free preview.",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                OutlinedTextField(
                    value = cookie, onValueChange = { cookie = it }, singleLine = true, label = { Text("substack.sid value") },
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { prefs.substackCookie = cookie; cookie = "" }, enabled = cookie.isNotBlank()) { Text("Save") }
                    OutlinedButton(onClick = { prefs.substackCookie = "" }, enabled = hasCookie) { Text("Remove") }
                }
                Text(
                    "The cookie is your login: it stays on this device (app-private storage, not encrypted) and is sent only to Substack. " +
                        "Using it to fetch subscriber content may be against Substack's terms; use it for your own subscriptions only.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp),
                )
            }

            Group("App updates") { UpdateSettings() }

            Group("YouTube engine (NewPipeExtractor)") {
                Text("Built into this app: ${engine.bundled}", Modifier.padding(horizontal = 16.dp))
                val status = when {
                    engine.error.isNotEmpty() -> engine.error
                    engine.latest.isEmpty() -> "Not checked yet."
                    engine.updateAvailable -> "Newer release available: ${engine.latest}"
                    else -> "Up to date (latest is ${engine.latest})."
                }
                Text(
                    status + if (engine.checkedAt > 0) "  ·  checked ${DateUtil.ago(engine.checkedAt)}" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (engine.updateAvailable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !checking, onClick = { checking = true; scope.launch { c.extractorUpdates.check(); checking = false } }) { Text(if (checking) "Checking…" else "Check now") }
                    OutlinedButton(onClick = { openExternally(context, ExtractorUpdateChecker.RELEASES_PAGE) }) { Text("Release notes") }
                }
                Text(
                    "Checked automatically about once a day after a sync. The extractor is compiled into the app, so to update it, " +
                        "set newpipeExtractor in gradle/libs.versions.toml to the new tag and rebuild. Do this when YouTube search or playback stops working.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp),
                )
            }

            Group("Storage") {
                OutlinedButton(
                    onClick = { scope.launch { c.db.searchCache().clear(); cacheCleared = true } },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) { Text(if (cacheCleared) "Search cache cleared" else "Clear YouTube search cache") }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    SectionTitle(title)
    content()
}

@Composable
private fun Choice(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    Pills(options, selected, onSelect, Modifier.padding(bottom = 8.dp))
}

// ---- Sources editor ----------------------------------------------------------------------------

@Composable
fun SourcesJsonScreen(nav: NavHostController) {
    val c = LocalContainer.current
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf(c.sources.raw()) }
    var message by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    DetailScaffold(title = "Sources (JSON)", nav = nav) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(16.dp)) {
            OutlinedTextField(
                value = text, onValueChange = { text = it; message = null },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
            message?.let {
                Text(it, color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp))
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val err = c.sources.save(text)
                    isError = err != null
                    message = err ?: "Saved. New sources appear after the next sync."
                    if (err == null) Scheduler.runNow(context)
                }) { Text("Save and sync") }
                OutlinedButton(onClick = { c.sources.reset(); text = c.sources.raw(); isError = false; message = "Restored the bundled list." }) { Text("Reset") }
            }
        }
    }
}
