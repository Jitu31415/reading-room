package app.readingroom.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.readingroom.data.db.CourseRow
import app.readingroom.ui.CourseRoute
import app.readingroom.ui.CoursesRoute
import app.readingroom.ui.DetailScaffold
import app.readingroom.ui.HistoryRoute
import app.readingroom.ui.PlayRoute
import app.readingroom.ui.PlaylistRoute
import app.readingroom.ui.components.EmptyState
import app.readingroom.ui.components.ErrorNote
import app.readingroom.ui.components.LoadMore
import app.readingroom.ui.components.Pills
import app.readingroom.ui.components.ProgressBar
import app.readingroom.ui.components.SectionTitle
import app.readingroom.ui.components.ShareButton
import app.readingroom.ui.components.VideoCard
import app.readingroom.ui.components.VideoListItem
import app.readingroom.ui.components.VideoPlayer
import app.readingroom.ui.components.openExternally
import app.readingroom.ui.theme.LocalContainer
import app.readingroom.util.DateUtil
import app.readingroom.youtube.CourseException
import app.readingroom.youtube.CourseIds
import app.readingroom.youtube.PlaylistData
import app.readingroom.youtube.SearchResult
import app.readingroom.youtube.YoutubeLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PAGE = 30

private sealed interface SearchUi {
    data object Idle : SearchUi
    data object Loading : SearchUi
    data class Done(val results: List<SearchResult>, val cached: Boolean) : SearchUi
    data class Failed(val message: String) : SearchUi
}

// ---- YouTube home: category tabs + educational search ---------------------------------------

@Composable
fun YoutubeScreen(nav: NavHostController, tab: String) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    val sources by c.sources.state.collectAsState()
    val tabs = sources.youtubeTabs().map { it to it.replaceFirstChar { ch -> ch.uppercase() } }
    var selected by rememberSaveable { mutableStateOf(tab.ifEmpty { tabs.firstOrNull()?.first.orEmpty() }) }
    var limit by rememberSaveable(selected) { mutableIntStateOf(PAGE) }
    var query by rememberSaveable { mutableStateOf("") }
    var courseMode by rememberSaveable { mutableStateOf(false) }
    var ui by remember { mutableStateOf<SearchUi>(SearchUi.Idle) }
    val savedIds by remember { c.reading.savedVideoIds() }.collectAsState(emptySet())
    val videos by remember(selected, limit) { c.reading.videos(selected, limit) }.collectAsState(emptyList())

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) { ui = SearchUi.Idle; return }
        ui = SearchUi.Loading
        scope.launch {
            ui = try {
                val out = c.ytSearch.search(q, courseMode)
                SearchUi.Done(out.results, out.fromCache)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SearchUi.Failed("Search failed. Check your connection and try again.")
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.weight(1f),
                placeholder = { Text(if (courseMode) "Search courses (playlists)" else "Search educational videos") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { runSearch() }),
            )
            IconButton(onClick = { runSearch() }) { Icon(Icons.Filled.Search, "Search") }
        }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = courseMode, onClick = { courseMode = !courseMode; if (ui !is SearchUi.Idle) runSearch() }, label = { Text("Courses") })
            Box(Modifier.weight(1f))
            TextButton(onClick = { nav.navigate(CoursesRoute) }) { Text("My courses") }
            TextButton(onClick = { nav.navigate(HistoryRoute) }) { Text("History") }
        }

        when (val s = ui) {
            SearchUi.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            is SearchUi.Failed -> ErrorNote(s.message)
            is SearchUi.Done -> {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${s.results.size} results" + if (s.cached) " (saved from earlier)" else "",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { ui = SearchUi.Idle }) { Text("Clear") }
                }
                if (s.results.isEmpty()) EmptyState("Nothing educational matched. Try different words.")
                else LazyColumn(Modifier.fillMaxSize()) {
                    items(s.results, key = { it.type + it.id }) { r ->
                        VideoListItem(
                            thumb = r.thumbnail, title = r.title,
                            meta = (if (r.isPlaylist) "Course · " else "") + r.channel,
                            durationSeconds = r.durationSeconds,
                            onClick = { nav.navigate(if (r.isPlaylist) PlaylistRoute(r.id) else PlayRoute(r.id, r.title)) },
                            saved = if (r.isPlaylist) null else r.id in savedIds,
                            onToggleSave = if (r.isPlaylist) null else ({
                                scope.launch { if (r.id in savedIds) c.reading.toggleSaveVideo(r.id) else c.reading.saveSearchResult(r) }
                            }),
                        )
                    }
                }
            }
            SearchUi.Idle -> {
                if (tabs.isNotEmpty()) Pills(tabs, selected, { selected = it }, Modifier.padding(top = 4.dp))
                if (videos.isEmpty()) EmptyState("No videos yet. Run a sync, or search above.")
                else LazyColumn(Modifier.fillMaxSize()) {
                    items(videos, key = { it.videoId }) { v ->
                        VideoCard(v, onClick = { nav.navigate(PlayRoute(v.videoId, v.title)) }, onToggleSave = { scope.launch { c.reading.toggleSaveVideo(v.videoId) } })
                    }
                    if (videos.size >= limit) item { LoadMore({ limit += PAGE }) }
                }
            }
        }
    }
}

// ---- A single video ----------------------------------------------------------------------------

@Composable
fun PlayScreen(nav: NavHostController, id: String, title: String) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (c.prefs.playerMode.value == "external") {
        // Nothing to show in-app: hand the video to YouTube and return to the list.
        LaunchedEffect(id) {
            runCatching { c.history.add(id, title) }
            openExternally(context, "https://www.youtube.com/watch?v=$id")
            nav.popBackStack()
        }
        return
    }
    val suggestions by remember(id) { c.reading.suggestions(id) }.collectAsState(emptyList())

    DetailScaffold(title = "Video", nav = nav, actions = { ShareButton(title, YoutubeLinks.watchUrl(id)) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            VideoPlayer(id, title)
            LazyColumn(Modifier.fillMaxSize()) {
                if (title.isNotBlank()) item { Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp)) }
                if (suggestions.isNotEmpty()) item { SectionTitle("More videos") }
                items(suggestions, key = { it.videoId }) { v ->
                    VideoCard(
                        v,
                        // Replace this screen instead of stacking players: Back returns to the list you came from.
                        onClick = { nav.navigate(PlayRoute(v.videoId, v.title)) { popUpTo<PlayRoute> { inclusive = true } } },
                        onToggleSave = { scope.launch { c.reading.toggleSaveVideo(v.videoId) } },
                    )
                }
            }
        }
    }
}

// ---- Playlist (a course candidate) -------------------------------------------------------------

@Composable
fun PlaylistScreen(nav: NavHostController, id: String) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<PlaylistData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    val courses by remember { c.courses.courses() }.collectAsState(emptyList())
    val isCourse = courses.any { it.playlistId == id }

    LaunchedEffect(id) {
        try {
            data = withContext(Dispatchers.IO) { c.newPipe.playlist(id, 300) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "The playlist could not be read."
        }
    }

    DetailScaffold(title = data?.title ?: "Playlist", nav = nav, actions = { ShareButton(data?.title.orEmpty(), YoutubeLinks.playlistUrl(id)) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val d = data
            when {
                error != null -> ErrorNote(error!!)
                d == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                else -> {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.title, style = MaterialTheme.typography.titleMedium)
                            Text("${d.channel} · ${d.videos.size} videos", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (isCourse) OutlinedButton(onClick = { nav.navigate(CourseRoute(id)) }) { Text("Open course") }
                        else Button(enabled = !adding, onClick = {
                            adding = true
                            scope.launch {
                                try {
                                    c.courses.addById(id)
                                    nav.navigate(CourseRoute(id))
                                } catch (e: CourseException) {
                                    addError = e.message
                                } finally {
                                    adding = false
                                }
                            }
                        }) { Text("Add as course") }
                    }
                    addError?.let { ErrorNote(it) }
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(d.videos, key = { _, v -> v.videoId }) { i, v ->
                            VideoListItem(v.thumbnail, "${i + 1}. ${v.title}", v.channel, onClick = { nav.navigate(PlayRoute(v.videoId, v.title)) })
                        }
                    }
                }
            }
        }
    }
}

// ---- Courses -----------------------------------------------------------------------------------

@Composable
fun CoursesScreen(nav: NavHostController) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    val courses by remember { c.courses.courses() }.collectAsState(emptyList())
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<CourseRow?>(null) }

    fun add() {
        if (CourseIds.parsePlaylistId(input) == null) { error = CourseException.Code.INVALID.message; return }
        busy = true; error = null
        scope.launch {
            try {
                val pid = c.courses.add(input)
                input = ""
                nav.navigate(CourseRoute(pid))
            } catch (e: CourseException) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    DetailScaffold(title = "My courses", nav = nav) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input, onValueChange = { input = it }, singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text("Paste a YouTube playlist link") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
                )
                Button(onClick = { add() }, enabled = !busy && input.isNotBlank(), modifier = Modifier.padding(start = 8.dp)) { Text(if (busy) "…" else "Add") }
            }
            error?.let { ErrorNote(it) }
            if (courses.isEmpty()) EmptyState("No courses yet. Add a playlist, or search “Courses” on the YouTube tab.")
            else LazyColumn(Modifier.fillMaxSize()) {
                items(courses, key = { it.playlistId }) { course ->
                    VideoListItem(
                        thumb = "https://i.ytimg.com/vi/${course.thumbVideo}/mqdefault.jpg", title = course.title,
                        meta = "${course.channel} · ${course.done}/${course.total} done (${course.percent}%)",
                        onClick = { nav.navigate(CourseRoute(course.playlistId)) },
                    )
                    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProgressBar(course.percent, Modifier.weight(1f))
                        IconButton(onClick = { removing = course }) { Icon(Icons.Filled.Delete, "Remove course") }
                    }
                }
            }
        }
    }

    removing?.let { course ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove course?") },
            text = { Text("“${course.title}” and its progress will be deleted from this device.") },
            confirmButton = { TextButton(onClick = { scope.launch { c.courses.remove(course.playlistId) }; removing = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** A lesson counts as done at this fraction watched, or when the video ends. */
private const val DONE_FRACTION = 0.9f

@Composable
fun CourseScreen(nav: NavHostController, pid: String, startVideo: String) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    val course by remember(pid) { c.courses.course(pid) }.collectAsState(null)
    val lessons by remember(pid) { c.courses.lessons(pid) }.collectAsState(emptyList())
    val done by remember(pid) { c.courses.doneIds(pid) }.collectAsState(emptyList())
    var current by rememberSaveable(pid) { mutableStateOf(startVideo) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    // Resume at the first unfinished lesson when none was asked for.
    LaunchedEffect(lessons) {
        if (current.isEmpty() && lessons.isNotEmpty()) current = (lessons.firstOrNull { it.videoId !in done } ?: lessons.first()).videoId
    }
    val lesson = lessons.firstOrNull { it.videoId == current }

    DetailScaffold(
        title = course?.title ?: "Course", nav = nav,
        actions = {
            ShareButton(course?.title.orEmpty(), YoutubeLinks.playlistUrl(pid))
            IconButton(enabled = !refreshing, onClick = {
                refreshing = true; error = null
                scope.launch {
                    try { c.courses.refresh(pid) } catch (e: CourseException) { error = e.message } finally { refreshing = false }
                }
            }) { Icon(Icons.Filled.Refresh, "Refresh lesson list") }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (lesson != null) {
                VideoPlayer(
                    videoId = lesson.videoId, title = lesson.title,
                    onProgress = { f -> if (f >= DONE_FRACTION && lesson.videoId !in done) scope.launch { c.courses.setDone(pid, lesson.videoId, true) } },
                    onEnded = {
                        scope.launch { c.courses.setDone(pid, lesson.videoId, true) }
                        lessons.getOrNull(lesson.position + 1)?.let { current = it.videoId } // autoplay the next lesson
                    },
                )
                Text(lesson.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            course?.let {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text("${it.done}/${it.total} lessons · ${it.percent}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ProgressBar(it.percent, Modifier.padding(top = 4.dp))
                }
            }
            error?.let { ErrorNote(it) }
            LazyColumn(Modifier.fillMaxSize()) {
                items(lessons, key = { it.position }) { l ->
                    val isDone = l.videoId in done
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { current = l.videoId }, modifier = Modifier.weight(1f)) {
                            Text(
                                "${l.position + 1}. ${l.title}", modifier = Modifier.fillMaxWidth(), maxLines = 2,
                                color = if (l.videoId == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        IconButton(onClick = { scope.launch { c.courses.setDone(pid, l.videoId, !isDone) } }) {
                            Icon(
                                Icons.Filled.Check, if (isDone) "Mark not done" else "Mark done",
                                tint = if (isDone) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---- Watch history -----------------------------------------------------------------------------

@Composable
fun HistoryScreen(nav: NavHostController) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    val entries by remember { c.history.list() }.collectAsState(emptyList())
    DetailScaffold(
        title = "Watch history", nav = nav,
        actions = { if (entries.isNotEmpty()) TextButton(onClick = { scope.launch { c.history.clear() } }) { Text("Clear") } },
    ) { padding ->
        if (entries.isEmpty()) Box(Modifier.padding(padding)) { EmptyState("Nothing watched yet.") }
        else LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            items(entries, key = { it.id }) { e ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { nav.navigate(PlayRoute(e.videoId, e.title)) }, modifier = Modifier.weight(1f)) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(e.title, maxLines = 2, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
                            Text(DateUtil.ago(e.accessedAt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    IconButton(onClick = { scope.launch { c.history.delete(e.id) } }) { Icon(Icons.Filled.Delete, "Remove from history") }
                }
            }
        }
    }
}
