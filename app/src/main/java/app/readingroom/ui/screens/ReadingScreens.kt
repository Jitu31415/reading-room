package app.readingroom.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.readingroom.data.db.RssRow
import app.readingroom.data.repo.KIND_RSS
import app.readingroom.data.repo.KIND_SUBSTACK
import app.readingroom.ingest.Sanitizer
import app.readingroom.ingest.Scheduler
import app.readingroom.reader.ArticleHtml
import app.readingroom.reader.ReaderExtract
import app.readingroom.ui.DetailScaffold
import app.readingroom.ui.ItemRoute
import app.readingroom.ui.NewsRoute
import app.readingroom.ui.PapersRoute
import app.readingroom.ui.ReaderRoute
import app.readingroom.ui.SubstackItemRoute
import app.readingroom.ui.SubstackRoute
import app.readingroom.ui.YoutubeRoute
import app.readingroom.ui.components.ArticleWebView
import app.readingroom.ui.components.EmptyState
import app.readingroom.ui.components.LoadMore
import app.readingroom.ui.components.Pills
import app.readingroom.ui.components.RssCard
import app.readingroom.ui.components.SectionTitle
import app.readingroom.ui.components.ShareButton
import app.readingroom.ui.components.StarButton
import app.readingroom.ui.components.SubstackCard
import app.readingroom.ui.components.UpdateBanner
import app.readingroom.ui.components.openExternally
import app.readingroom.ui.theme.LocalContainer
import app.readingroom.ui.theme.rememberTokens
import app.readingroom.util.DateUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PAGE = 30

/** Distinguishes "still loading" (null) from "loaded, and there is no such row" (Loaded(null)). */
data class Loaded<T>(val value: T?)

/** Opens an in-app reader link (rrread://open?u=...) as a new reader screen. */
fun NavHostController.openReader(url: String, full: Boolean = false) = navigate(ReaderRoute(url, full))

// ---- Home --------------------------------------------------------------------------------------

@Composable
fun HubScreen(nav: NavHostController) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val unread by remember { c.reading.unreadByModule() }.collectAsState(emptyMap())
    val subUnread by remember { c.reading.unreadSubstack() }.collectAsState(0)
    val recent by remember { c.reading.recent(5) }.collectAsState(emptyList())
    val latest by remember { c.reading.latest(12) }.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    val engine by c.prefs.extractorStatus.collectAsState()

    Column(Modifier.fillMaxSize()) {
        UpdateBanner() // above the list, not in it: a row that appears later at the top of a list starts scrolled out of view
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (engine.updateAvailable) item {
                Card(
                    onClick = { nav.navigate(app.readingroom.ui.SettingsRoute) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Text("YouTube engine update available (${engine.latest}). Tap for details.", Modifier.padding(14.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModuleRow("News", unread["News"] ?: 0) { nav.navigate(NewsRoute()) }
                    ModuleRow("Library", (unread["Paper"] ?: 0) + (unread["Blog"] ?: 0)) { nav.navigate(PapersRoute()) }
                    ModuleRow("Substack", subUnread) { nav.navigate(SubstackRoute) }
                    ModuleRow("YouTube", null) { nav.navigate(YoutubeRoute()) }
                }
            }
            if (recent.isNotEmpty()) {
                item { SectionTitle("Continue reading") }
                items(recent, key = { it.kind + it.itemId }) { r ->
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        TextButton(onClick = { nav.navigate(if (r.kind == KIND_SUBSTACK) SubstackItemRoute(r.itemId) else ItemRoute(r.itemId)) }) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(r.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 2)
                                Text(r.source + " · " + DateUtil.ago(r.readAt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            item { SectionTitle("Latest") }
            if (latest.isEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Nothing here yet. The first sync fills the app with items from your sources.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(onClick = { Scheduler.runNow(context) }, modifier = Modifier.padding(top = 12.dp)) { Text("Sync now") }
                    }
                }
            } else {
                items(latest, key = { it.itemId }) { row ->
                    RssCard(row, onClick = { nav.navigate(ItemRoute(row.itemId)) }, onToggleSave = { scope.launch { c.reading.toggleSaveRss(row.itemId) } }, showModule = true)
                }
            }
        }
    }
}

@Composable
private fun ModuleRow(label: String, unread: Int?, onClick: () -> Unit) {
    Card(
        onClick = onClick, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (unread != null) Text(if (unread > 0) "$unread unread" else "all read", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---- News / Library lists --------------------------------------------------------------------

@Composable
fun FeedScreen(nav: NavHostController, news: Boolean, tab: String) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    val sources by c.sources.state.collectAsState()

    val tabs: List<Pair<String, String>> =
        if (news) sources.newsTabs().keys.map { it to it.replaceFirstChar { ch -> ch.uppercase() } }
        else listOf("papers" to "Papers", "blogs" to "Blogs")
    var selected by rememberSaveable { mutableStateOf(tab.ifEmpty { tabs.firstOrNull()?.first.orEmpty() }) }
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var limit by rememberSaveable(selected, unreadOnly) { mutableIntStateOf(PAGE) }

    val rows by remember(news, selected, unreadOnly, limit, sources) {
        when {
            news -> c.reading.news(sources.newsTabs()[selected].orEmpty(), unreadOnly, limit)
            selected == "blogs" -> c.reading.library("Blog", unreadOnly, limit)
            else -> c.reading.library("Paper", unreadOnly, limit)
        }
    }.collectAsState(emptyList())

    Column(Modifier.fillMaxSize()) {
        if (tabs.isNotEmpty()) Pills(tabs, selected, { selected = it }, Modifier.padding(top = 8.dp))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = unreadOnly, onClick = { unreadOnly = !unreadOnly }, label = { Text("Unread only") })
            Box(Modifier.weight(1f))
            TextButton(onClick = { scope.launch { c.reading.markAllRead(KIND_RSS, rows.map { it.itemId }) } }, enabled = rows.isNotEmpty()) { Text("Mark shown as read") }
        }
        FeedList(rows, limit, nav, onMore = { limit += PAGE }, emptyText = if (unreadOnly) "Nothing unread here." else "No items yet. Try Sync now in Settings.")
    }
}

@Composable
private fun FeedList(rows: List<RssRow>, limit: Int, nav: NavHostController, onMore: () -> Unit, emptyText: String) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    if (rows.isEmpty()) {
        EmptyState(emptyText)
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(rows, key = { it.itemId }) { row ->
            RssCard(row, onClick = { nav.navigate(ItemRoute(row.itemId)) }, onToggleSave = { scope.launch { c.reading.toggleSaveRss(row.itemId) } })
        }
        if (rows.size >= limit) item { LoadMore(onMore) }
    }
}

// ---- Substack ----------------------------------------------------------------------------------

@Composable
fun SubstackScreen(nav: NavHostController) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var limit by rememberSaveable(unreadOnly) { mutableIntStateOf(PAGE) }
    val rows by remember(unreadOnly, limit) { c.reading.substack(unreadOnly, limit) }.collectAsState(emptyList())
    val hasCookie by c.prefs.hasSubstackCookie.collectAsState()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = unreadOnly, onClick = { unreadOnly = !unreadOnly }, label = { Text("Unread only") })
            Box(Modifier.weight(1f))
            TextButton(onClick = { scope.launch { c.reading.markAllRead(KIND_SUBSTACK, rows.map { it.articleId }) } }, enabled = rows.isNotEmpty()) { Text("Mark shown as read") }
        }
        if (!hasCookie) {
            Text(
                "Not signed in: paywalled posts show only their preview. Add your Substack cookie in Settings for full text.",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (rows.isEmpty()) {
            EmptyState(if (unreadOnly) "Nothing unread here." else "No articles yet.")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(rows, key = { it.articleId }) { row ->
                    SubstackCard(row, onClick = { nav.navigate(SubstackItemRoute(row.articleId)) }, onToggleSave = { scope.launch { c.reading.toggleSaveSubstack(row.articleId) } })
                }
                if (rows.size >= limit) item { LoadMore({ limit += PAGE }) }
            }
        }
    }
}

// ---- Item pages --------------------------------------------------------------------------------

@Composable
fun ItemScreen(nav: NavHostController, id: String) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = rememberTokens(c.prefs)
    val fontSize by c.prefs.fontSize.collectAsState()
    val loaded by remember(id) { c.reading.rssItem(id).map { Loaded(it) } }.collectAsState(null)
    LaunchedEffect(id) { c.reading.markOpened(KIND_RSS, id) }
    val item = loaded?.value
    // The full article is the usual next tap, so its page is fetched while the summary is being read.
    LaunchedEffect(item?.url) { item?.url?.let { withContext(Dispatchers.IO) { c.reader.prefetch(it) } } }

    DetailScaffold(
        title = item?.sourceName ?: "",
        nav = nav,
        actions = {
            if (item != null) {
                ShareButton(item.title, item.url)
                StarButton(item.isSaved, { scope.launch { c.reading.toggleSaveRss(id) } })
            }
        },
        bottomBar = {
            if (item != null) ReadMoreBar(item.url, c.reader.canOpen(item.url) != null, nav, context)
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                loaded == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                item == null -> EmptyState("This item is no longer available.")
                else -> {
                    val body = remember(item.summary) { Sanitizer.summary(item.summary) }
                    val html = remember(item, body, tokens, fontSize) {
                        val note = if (body.isBlank()) "This feed only provides the headline." else ""
                        ArticleHtml.page(tokens, fontSize, item.sourceName, item.title, DateUtil.ago(item.publishedAt), body, note = note)
                    }
                    ArticleWebView(html, tokens.bg.toInt(), onReaderLink = { nav.openReader(it) }, onVideoLink = { nav.navigate(app.readingroom.ui.PlayRoute(it)) }, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun ReadMoreBar(url: String, canRead: Boolean, nav: NavHostController, context: android.content.Context) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (canRead) Button(onClick = { nav.openReader(url) }, modifier = Modifier.weight(1f)) { Text("Read full article") }
        OutlinedButton(onClick = { openExternally(context, url) }, modifier = Modifier.weight(1f)) { Text("Open in browser") }
    }
}

@Composable
fun SubstackItemScreen(nav: NavHostController, id: String) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = rememberTokens(c.prefs)
    val fontSize by c.prefs.fontSize.collectAsState()
    val loaded by remember(id) { c.reading.substackItem(id).map { Loaded(it) } }.collectAsState(null)
    LaunchedEffect(id) { c.reading.markOpened(KIND_SUBSTACK, id) }
    val item = loaded?.value

    DetailScaffold(
        title = item?.author ?: "",
        nav = nav,
        actions = {
            if (item != null) {
                ShareButton(item.title, item.url)
                StarButton(item.isSaved, { scope.launch { c.reading.toggleSaveSubstack(id) } })
            }
        },
        bottomBar = {
            if (item != null) Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                OutlinedButton(onClick = { openExternally(context, item.url) }, modifier = Modifier.fillMaxWidth()) { Text("Open in browser") }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                loaded == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                item == null -> EmptyState("This article is no longer available.")
                else -> {
                    val html = remember(item, tokens, fontSize) {
                        // Stored bodies keep their links; they are re-checked against the allowlist each time they are shown.
                        val body = ReaderExtract.rewriteLinks(item.contentHtml, item.url, c.allowlist.allowed())
                        ArticleHtml.page(tokens, fontSize, item.author, item.title, DateUtil.ago(item.publishedAt), body)
                    }
                    ArticleWebView(html, tokens.bg.toInt(), onReaderLink = { nav.openReader(it) }, onVideoLink = { nav.navigate(app.readingroom.ui.PlayRoute(it)) }, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}
