package app.readingroom.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.readingroom.ui.screens.CourseScreen
import app.readingroom.ui.screens.CoursesScreen
import app.readingroom.ui.screens.FeedScreen
import app.readingroom.ui.screens.HistoryScreen
import app.readingroom.ui.screens.HubScreen
import app.readingroom.ui.screens.ItemScreen
import app.readingroom.ui.screens.LanSyncScreen
import app.readingroom.ui.screens.PlayScreen
import app.readingroom.ui.screens.PlaylistScreen
import app.readingroom.ui.screens.ReaderScreen
import app.readingroom.ui.screens.RestoreScreen
import app.readingroom.ui.screens.SavedScreen
import app.readingroom.ui.screens.SearchScreen
import app.readingroom.ui.screens.SettingsScreen
import app.readingroom.ui.screens.SourcesJsonScreen
import app.readingroom.ui.screens.SourcesScreen
import app.readingroom.ui.screens.SubstackItemScreen
import app.readingroom.ui.screens.SubstackScreen
import app.readingroom.ui.screens.YoutubeScreen
import app.readingroom.ui.theme.LocalContainer
import app.readingroom.ui.theme.rememberTokens

private data class TopLevel(val label: String, val icon: ImageVector, val route: Any, val matches: (NavDestination) -> Boolean)

private val topLevels = listOf(
    TopLevel("Home", Icons.Filled.Home, HubRoute) { it.hasRoute(HubRoute::class) },
    TopLevel("Library", Icons.AutoMirrored.Filled.List, PapersRoute()) { it.hasRoute(PapersRoute::class) },
    TopLevel("News", Icons.Filled.DateRange, NewsRoute()) { it.hasRoute(NewsRoute::class) },
    TopLevel("Substack", Icons.Filled.Email, SubstackRoute) { it.hasRoute(SubstackRoute::class) },
    TopLevel("YouTube", Icons.Filled.PlayArrow, YoutubeRoute()) { it.hasRoute(YoutubeRoute::class) },
)

@Composable
fun AppNav() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val dest = entry?.destination
    val current = dest?.let { d -> topLevels.firstOrNull { it.matches(d) } }

    Scaffold(
        topBar = { if (current != null) MainTopBar(current.label, nav) },
        bottomBar = {
            if (current != null) NavigationBar {
                topLevels.forEach { t ->
                    NavigationBarItem(
                        selected = t === current,
                        onClick = {
                            if (t.route == HubRoute) {
                                // Home is the start destination: pop back to it (keeping other tabs' state) instead of stacking a copy.
                                if (!nav.popBackStack(HubRoute, inclusive = false, saveState = true)) nav.navigate(HubRoute) { launchSingleTop = true }
                            } else nav.navigate(t.route) {
                                popUpTo<HubRoute> { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        // Detail screens bring their own top bar (DetailScaffold) and take the full window.
        val inner = if (current != null) padding else PaddingValues()
        Box(Modifier.padding(inner)) {
            NavHost(nav, startDestination = HubRoute) {
                composable<HubRoute> { HubScreen(nav) }
                composable<PapersRoute> { FeedScreen(nav, news = false, tab = it.toRoute<PapersRoute>().tab) }
                composable<NewsRoute> { FeedScreen(nav, news = true, tab = it.toRoute<NewsRoute>().tab) }
                composable<SubstackRoute> { SubstackScreen(nav) }
                composable<ItemRoute> { ItemScreen(nav, it.toRoute<ItemRoute>().id) }
                composable<SubstackItemRoute> { SubstackItemScreen(nav, it.toRoute<SubstackItemRoute>().id) }
                composable<YoutubeRoute> { YoutubeScreen(nav, it.toRoute<YoutubeRoute>().tab) }
                composable<PlaylistRoute> { PlaylistScreen(nav, it.toRoute<PlaylistRoute>().id) }
                composable<CoursesRoute> { CoursesScreen(nav) }
                composable<CourseRoute> { CourseScreen(nav, it.toRoute<CourseRoute>().id, it.toRoute<CourseRoute>().v) }
                composable<HistoryRoute> { HistoryScreen(nav) }
                composable<PlayRoute> { PlayScreen(nav, it.toRoute<PlayRoute>().id, it.toRoute<PlayRoute>().title) }
                composable<SavedRoute> { SavedScreen(nav, it.toRoute<SavedRoute>().tab) }
                composable<SearchRoute> { SearchScreen(nav, it.toRoute<SearchRoute>().q) }
                composable<ReaderRoute> { ReaderScreen(nav, it.toRoute<ReaderRoute>().url, it.toRoute<ReaderRoute>().full) }
                composable<SettingsRoute> { SettingsScreen(nav) }
                composable<SourcesRoute> { SourcesScreen(nav) }
                composable<SourcesJsonRoute> { SourcesJsonScreen(nav) }
                composable<LanSyncRoute> { LanSyncScreen(nav) }
                composable<RestoreRoute> { RestoreScreen(nav, it.toRoute<RestoreRoute>().uri) }
            }
        }
    }
}

/** Top bar of the five main tabs: Search, Saved, and an overflow with text size / theme / Settings. */
@Composable
private fun MainTopBar(title: String, nav: NavHostController) {
    val prefs = LocalContainer.current.prefs
    val fontSize by prefs.fontSize.collectAsState()
    val tokens = rememberTokens(prefs)
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text(if (title == "Home") "Reading Room" else title) },
        actions = {
            IconButton(onClick = { nav.navigate(SearchRoute()) }) { Icon(Icons.Filled.Search, "Search") }
            IconButton(onClick = { nav.navigate(SavedRoute()) }) { Icon(Icons.Filled.Star, "Saved") }
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Smaller text") }, onClick = { prefs.setFontSize(fontSize - 1) })
                DropdownMenuItem(text = { Text("Larger text") }, onClick = { prefs.setFontSize(fontSize + 1) })
                DropdownMenuItem(text = { Text("Theme: ${tokens.name.replaceFirstChar { it.uppercase() }}") }, onClick = { prefs.cycleTheme(tokens.name) })
                DropdownMenuItem(text = { Text("Settings") }, onClick = { menu = false; nav.navigate(SettingsRoute) })
            }
        },
    )
}

/** Shell for every non-tab screen: back arrow, title and optional actions. */
@Composable
fun DetailScaffold(
    title: String,
    nav: NavHostController,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = actions,
            )
        },
        bottomBar = bottomBar,
        content = content,
    )
}
