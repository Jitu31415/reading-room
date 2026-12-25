package app.readingroom.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.readingroom.data.sources.Feed
import app.readingroom.data.sources.Sources
import app.readingroom.data.sources.SourcesJson
import app.readingroom.ingest.FeedParser
import app.readingroom.ingest.Scheduler
import app.readingroom.net.Http
import app.readingroom.ui.DetailScaffold
import app.readingroom.ui.SourcesJsonRoute
import app.readingroom.ui.components.ErrorNote
import app.readingroom.ui.components.SectionTitle
import app.readingroom.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Kind(val label: String, val isFeed: Boolean) {
    News("News", true), Papers("Papers", true), Blogs("Blogs", true), Substack("Substack", false), Youtube("YouTube channels", false)
}

/** What a pending delete is about: shown in a confirm dialog. */
private data class Removal(val what: String, val apply: (Sources) -> Sources)

/**
 * Add and remove sources without touching JSON. Every change is validated and saved at once;
 * adding also starts a sync. Items already stored from a removed source stay until they age out.
 */
@Composable
fun SourcesScreen(nav: NavHostController) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val src by c.sources.state.collectAsState()
    var adding by remember { mutableStateOf<Kind?>(null) }
    var removal by remember { mutableStateOf<Removal?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun save(transform: (Sources) -> Sources): String? = c.sources.update(transform).also { error = it }

    DetailScaffold(
        title = "Sources", nav = nav,
        actions = { TextButton(onClick = { nav.navigate(SourcesJsonRoute) }) { Text("JSON") } },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item(key = "json") {
                TextButton(onClick = { nav.navigate(SourcesJsonRoute) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Edit as JSON (advanced)") }
            }
            error?.let { item { ErrorNote(it) } }

            for (kind in Kind.entries) {
                item(key = "h-$kind") { SectionTitle(kind.label) { IconButton(onClick = { adding = kind }) { Icon(Icons.Filled.Add, "Add to ${kind.label}") } } }
                when (kind) {
                    Kind.News, Kind.Papers, Kind.Blogs -> {
                        val feeds = feedsOf(src, kind)
                        if (feeds.isEmpty()) item(key = "e-$kind") { Empty() }
                        items(feeds, key = { "$kind-${it.name}" }) { f ->
                            Entry(f.name, f.url + (f.tab?.let { "  ·  tab: $it" } ?: "")) {
                                removal = Removal("“${f.name}”") { s -> withFeeds(s, kind, feedsOf(s, kind).filter { it.name != f.name }) }
                            }
                        }
                    }
                    Kind.Substack -> {
                        if (src.substack.isEmpty()) item(key = "e-$kind") { Empty() }
                        items(src.substack, key = { "sub-$it" }) { a ->
                            Entry(a, "https://${app.readingroom.reader.ReaderHosts.substackHost(a)}") {
                                removal = Removal("“$a”") { s -> s.copy(substack = s.substack - a) }
                            }
                        }
                    }
                    Kind.Youtube -> {
                        if (src.youtube.isEmpty()) item(key = "e-$kind") { Empty() }
                        for ((category, ids) in src.youtube) {
                            item(key = "yc-$category") { Text(category, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 8.dp)) }
                            items(ids, key = { "yt-$category-$it" }) { id ->
                                Entry(id, "in “$category”") {
                                    removal = Removal("channel $id") { s ->
                                        val left = (s.youtube[category].orEmpty() - id)
                                        s.copy(youtube = if (left.isEmpty()) s.youtube - category else s.youtube + (category to left))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    adding?.let { kind ->
        AddDialog(
            kind = kind, categories = src.youtube.keys.toList(),
            onDismiss = { adding = null },
            onSubmit = { a, b, t ->
                val err = add(c, kind, a.trim(), b.trim(), t.trim(), src) { transform -> save(transform) }
                if (err == null) { adding = null; Scheduler.runNow(context) }
                err
            },
        )
    }

    removal?.let { r ->
        AlertDialog(
            onDismissRequest = { removal = null },
            title = { Text("Remove source?") },
            text = { Text("Stop following ${r.what}. Items already downloaded stay until they age out; saved items are kept.") },
            confirmButton = { TextButton(onClick = { save(r.apply); removal = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removal = null }) { Text("Cancel") } },
        )
    }
}

private fun feedsOf(s: Sources, k: Kind): List<Feed> = when (k) { Kind.News -> s.news; Kind.Papers -> s.papers; else -> s.blogs }
private fun withFeeds(s: Sources, k: Kind, f: List<Feed>): Sources = when (k) { Kind.News -> s.copy(news = f); Kind.Papers -> s.copy(papers = f); else -> s.copy(blogs = f) }

@Composable
private fun Empty() = Text("Nothing here. Tap + to add one.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))

@Composable
private fun Entry(title: String, subtitle: String, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Remove $title") }
    }
}

/** Validates the input (including a live fetch for feeds and channels), then saves. Returns an error message or null. */
private suspend fun add(
    c: app.readingroom.AppContainer, kind: Kind, a: String, b: String, tab: String, current: Sources,
    save: (((Sources) -> Sources)) -> String?,
): String? {
    try {
        return when (kind) {
            Kind.News, Kind.Papers, Kind.Blogs -> {
                if (a.isEmpty()) return "Give the feed a name."
                if (!(b.startsWith("http://") || b.startsWith("https://"))) return "The address must start with http:// or https://."
                if (current.news.any { it.name == a } || current.papers.any { it.name == a } || current.blogs.any { it.name == a }) return "A feed named “$a” already exists."
                val problem = withContext(Dispatchers.IO) {
                    try { FeedParser.parse(Http.getBytes(b).body, b).size.let { if (it == 0) "That feed has no entries." else null } }
                    catch (e: Exception) { "Not a readable RSS/Atom feed: ${e.message ?: e.javaClass.simpleName}" }
                }
                problem ?: save { s -> withFeeds(s, kind, feedsOf(s, kind) + Feed(a, b, if (kind == Kind.News) tab.ifEmpty { null } else null)) }
            }
            Kind.Substack -> {
                val author = SourcesJson.normalizeSubstack(a)
                if (author.isEmpty()) return "Enter a Substack name or address."
                if (author in current.substack) return "Already added."
                save { s -> s.copy(substack = s.substack + author) }
            }
            Kind.Youtube -> {
                if (a.isEmpty()) return "Choose or type a category."
                if (b.isEmpty()) return "Paste a channel link, @handle or ID."
                val id = withContext(Dispatchers.IO) { try { c.newPipe.channelId(b) } catch (e: Exception) { null } }
                    ?: return "Could not find that channel."
                if (current.youtube.values.any { id in it }) return "That channel is already added."
                save { s -> s.copy(youtube = s.youtube + (a to (s.youtube[a].orEmpty() + id))) }
            }
        }
    } catch (e: CancellationException) {
        throw e
    }
}

@Composable
private fun AddDialog(kind: Kind, categories: List<String>, onDismiss: () -> Unit, onSubmit: suspend (String, String, String) -> String?) {
    val scope = rememberCoroutineScope()
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    val (labelA, labelB) = when (kind) {
        Kind.News, Kind.Papers, Kind.Blogs -> "Name" to "Feed address (RSS/Atom)"
        Kind.Substack -> "Substack name or link" to ""
        Kind.Youtube -> "Category" to "Channel link, @handle or ID"
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Add to ${kind.label}") },
        text = {
            Column {
                OutlinedTextField(a, { a = it }, singleLine = true, label = { Text(labelA) })
                if (labelB.isNotEmpty()) OutlinedTextField(b, { b = it }, singleLine = true, label = { Text(labelB) }, modifier = Modifier.padding(top = 8.dp))
                if (kind == Kind.News) OutlinedTextField(tab, { tab = it }, singleLine = true, label = { Text("Tab (optional, default “country”)") }, modifier = Modifier.padding(top = 8.dp))
                if (kind == Kind.Youtube && categories.isNotEmpty()) {
                    Text("Existing: " + categories.joinToString(", "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
                if (busy) Text("Checking…", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && a.isNotBlank(), onClick = {
                busy = true; err = null
                scope.launch { err = onSubmit(a, b, tab); busy = false }
            }) { Text("Add") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}
