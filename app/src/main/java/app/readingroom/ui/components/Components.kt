package app.readingroom.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.readingroom.data.db.RssRow
import app.readingroom.data.db.SubRow
import app.readingroom.data.db.VideoRow
import app.readingroom.util.DateUtil
import app.readingroom.util.TextUtil
import coil3.compose.AsyncImage

@Composable
fun StarButton(saved: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            Icons.Filled.Star,
            contentDescription = if (saved) "Remove from saved" else "Save",
            tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

@Composable
fun ShareButton(title: String, url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    IconButton(onClick = { shareLink(context, title, url) }, modifier = modifier) { Icon(Icons.Filled.Share, "Share") }
}

/** Horizontal tab-like chips (the web app's pill rows). [options] are (value, label). */
@Composable
fun Pills(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)) {
        items(options, key = { it.first }) { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun EmptyState(message: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ErrorNote(message: String, modifier: Modifier = Modifier) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = modifier.padding(16.dp))
}

@Composable
fun LoadMore(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        OutlinedButton(onClick = onClick, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) { Text("Load more") }
    }
}

private val CardShape = RoundedCornerShape(12.dp)

@Composable
private fun RowCard(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { content() }
}

/** Unread items get a leading dot and a heavier title; read ones are muted. */
@Composable
private fun UnreadDot(unread: Boolean) {
    Box(
        Modifier.padding(top = 7.dp, end = 10.dp).size(8.dp)
            .background(if (unread) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, CircleShape),
    )
}

@Composable
fun RssCard(row: RssRow, onClick: () -> Unit, onToggleSave: () -> Unit, showModule: Boolean = false) {
    RowCard(onClick) {
        Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
            UnreadDot(!row.isRead)
            Column(Modifier.weight(1f)) {
                Text(
                    row.title, style = MaterialTheme.typography.titleSmall, maxLines = 4, overflow = TextOverflow.Ellipsis,
                    color = if (row.isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                val meta = listOfNotNull(row.sourceName, if (showModule) row.moduleType else null, DateUtil.ago(row.publishedAt)).joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            StarButton(row.isSaved, onToggleSave)
        }
    }
}

@Composable
fun SubstackCard(row: SubRow, onClick: () -> Unit, onToggleSave: () -> Unit) {
    RowCard(onClick) {
        Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
            UnreadDot(!row.isRead)
            Column(Modifier.weight(1f)) {
                Text(
                    row.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = if (row.isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                val excerpt = TextUtil.excerpt(row.head)
                if (excerpt.isNotEmpty()) {
                    Text(excerpt, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
                Text(
                    listOf(row.author, DateUtil.ago(row.publishedAt)).joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
            }
            StarButton(row.isSaved, onToggleSave)
        }
    }
}

@Composable
fun VideoThumb(url: String?, modifier: Modifier = Modifier, durationSeconds: Long? = null) {
    Box(modifier.aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))) {
        if (!url.isNullOrBlank()) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        }
        val d = TextUtil.formatDuration(durationSeconds)
        if (d.isNotEmpty()) {
            Text(
                d, style = MaterialTheme.typography.labelSmall, color = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .background(androidx.compose.ui.graphics.Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
fun VideoCard(row: VideoRow, onClick: () -> Unit, onToggleSave: () -> Unit) {
    VideoListItem(
        thumb = row.thumbnailUrl ?: "https://i.ytimg.com/vi/${row.videoId}/mqdefault.jpg",
        title = row.title,
        meta = listOf(row.channelName, DateUtil.ago(row.publishedAt)).filter { it.isNotBlank() }.joinToString(" · "),
        saved = row.isSaved, onClick = onClick, onToggleSave = onToggleSave,
    )
}

/** Thumbnail left, text right: used for feed videos, search results and playlist entries. */
@Composable
fun VideoListItem(
    thumb: String?,
    title: String,
    meta: String,
    onClick: () -> Unit,
    saved: Boolean? = null,
    onToggleSave: (() -> Unit)? = null,
    durationSeconds: Long? = null,
) {
    RowCard(onClick) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.Top) {
            VideoThumb(thumb, Modifier.width(140.dp), durationSeconds)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp), maxLines = 2)
            }
            if (saved != null && onToggleSave != null) StarButton(saved, onToggleSave)
        }
    }
}

@Composable
fun ProgressBar(percent: Int, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxWidth(percent.coerceIn(0, 100) / 100f).height(4.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
    }
}

@Composable
fun Gap(h: Int = 8) = Spacer(Modifier.height(h.dp))

@Composable
fun ClickableText(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, modifier = modifier.clickable(onClick = onClick).padding(8.dp))
}
