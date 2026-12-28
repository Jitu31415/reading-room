package app.readingroom.ui

import kotlinx.serialization.Serializable

// Type-safe navigation destinations. Each maps to a page of the web app.

@Serializable object HubRoute
@Serializable data class PapersRoute(val tab: String = "papers") // papers | blogs   (library.html)
@Serializable data class NewsRoute(val tab: String = "")          // tab label from sources.json (feed.html)
@Serializable object SubstackRoute
@Serializable data class ItemRoute(val id: String)                // item.html
@Serializable data class SubstackItemRoute(val id: String)        // substack_item.html
@Serializable data class YoutubeRoute(val tab: String = "")       // youtube.html
@Serializable data class PlaylistRoute(val id: String)            // youtube_playlist.html
@Serializable object CoursesRoute                                 // youtube_courses.html
@Serializable data class CourseRoute(val id: String, val v: String = "") // youtube_course.html
@Serializable object HistoryRoute                                 // youtube_history.html
@Serializable data class PlayRoute(val id: String, val title: String = "")
@Serializable data class SavedRoute(val tab: String = "")         // saved.html
@Serializable data class SearchRoute(val q: String = "")          // search.html
@Serializable data class ReaderRoute(val url: String, val full: Boolean = false)
@Serializable object SettingsRoute
@Serializable object SourcesRoute
@Serializable object SourcesJsonRoute
@Serializable object LanSyncRoute
@Serializable data class RestoreRoute(val uri: String)
