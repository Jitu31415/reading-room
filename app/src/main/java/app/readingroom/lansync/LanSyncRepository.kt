package app.readingroom.lansync

import androidx.room.withTransaction
import app.readingroom.data.db.AppDatabase
import app.readingroom.data.db.RssItem
import app.readingroom.data.db.SubstackArticle
import app.readingroom.data.db.YoutubeVideo
import app.readingroom.data.prefs.AppPrefs
import app.readingroom.data.sources.SourcesRepository
import app.readingroom.ingest.Sanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Reads what this device could share and stores what was accepted from another one. Only ever adds. */
class LanSyncRepository(private val db: AppDatabase, private val sources: SourcesRepository, private val prefs: AppPrefs) {

    /** Everything on this device that can be shared or backed up, without article text. The Substack cookie is not part of it. */
    suspend fun everything(limit: Int = Exchange.MAX_ITEMS): Offer = withContext(Dispatchers.IO) {
        val src = sources.current
        Offer(
            sources = src.copy(readerHosts = emptyList()),
            channelNames = prefs.channelNames.filterKeys { id -> src.youtube.values.any { id in it } },
            saved = db.rss().saved(limit).first().map { SharedItem(SyncGroup.SavedArticles, it.itemId, it.title, it.sourceName, it.publishedAt, it.url, it.moduleType) } +
                db.substack().saved(limit).first().map { SharedItem(SyncGroup.SavedSubstack, it.articleId, it.title, it.author, it.publishedAt, it.url) } +
                db.youtube().saved(limit).first().map { SharedItem(SyncGroup.SavedVideos, it.videoId, it.title, it.channelName, it.publishedAt, thumbnail = it.thumbnailUrl) },
        )
    }

    /** The full item, or null when it has been deleted since it was listed. */
    suspend fun load(item: SharedItem): SharedItem? = when (item.group) {
        SyncGroup.SavedArticles -> db.rss().get(item.id)?.let { item.copy(body = it.summary) }
        SyncGroup.SavedSubstack -> db.substack().get(item.id)?.let { item.copy(body = it.contentHtml) }
        SyncGroup.SavedVideos -> db.youtube().get(item.id)?.let { item.copy(category = it.category) }
        else -> null
    }

    suspend fun newHere(offer: Offer): Offer {
        val have = db.rss().savedIds().map { "${SyncGroup.SavedArticles}|$it" } +
            db.substack().savedIds().map { "${SyncGroup.SavedSubstack}|$it" } +
            db.youtube().savedIds().first().map { "${SyncGroup.SavedVideos}|$it" }
        return offer.newTo(sources.current, have.toSet())
    }

    /** Returns an error message, or null when everything was added. Text is sanitised again: it came from outside. */
    suspend fun add(offer: Offer): String? = withContext(Dispatchers.IO) {
        db.withTransaction {
            for (i in offer.saved) when (i.group) {
                SyncGroup.SavedArticles -> {
                    db.rss().insertAll(listOf(RssItem(i.id, i.category, i.source, i.publishedAt, i.url, i.title, isSaved = true, summary = i.body?.let { Sanitizer.summary(it) })))
                    db.rss().markSaved(i.id)
                }
                SyncGroup.SavedSubstack -> {
                    db.substack().insertAll(listOf(SubstackArticle(i.id, i.title, i.source, i.publishedAt, i.url, Sanitizer.substack(i.body, i.url), isSaved = true)))
                    db.substack().markSaved(i.id)
                }
                SyncGroup.SavedVideos -> {
                    db.youtube().insertAll(listOf(YoutubeVideo(i.id, i.title, i.source, i.category, i.publishedAt, i.thumbnail, isSaved = true)))
                    db.youtube().markSaved(i.id)
                }
                else -> Unit
            }
        }
        if (offer.sources == app.readingroom.data.sources.Sources()) return@withContext null
        prefs.addChannelNames(offer.channelNames)
        sources.update { Offer.merge(it, offer.sources) }
    }
}
