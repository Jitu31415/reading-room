package app.readingroom.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Bump `version` and add a Migration whenever an entity changes: saved items live here, so
 * destructive migration is not enabled.
 */
@Database(
    entities = [
        RssItem::class, YoutubeVideo::class, SubstackArticle::class, HistoryEntry::class,
        WorkerLog::class, SearchCacheEntry::class, YoutubeSkip::class, Course::class,
        CourseVideo::class, CourseProgress::class, ReadItem::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun rss(): RssDao
    abstract fun substack(): SubstackDao
    abstract fun youtube(): YoutubeDao
    abstract fun history(): HistoryDao
    abstract fun read(): ReadDao
    abstract fun searchCache(): SearchCacheDao
    abstract fun workerLog(): WorkerLogDao
    abstract fun courses(): CourseDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "reading_room.db")
                .build()
    }
}
