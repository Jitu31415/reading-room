package app.readingroom.lansync

import app.readingroom.data.sources.Sources
import app.readingroom.data.sources.SourcesJson
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import java.io.InputStream
import java.io.OutputStream

/**
 * A backup file: an [Offer] with everything in it, as JSON. `sources` has the shape of sources.json. Old files must stay
 * readable, so only ever add optional fields; raise [VERSION] for a change that this version could not read correctly.
 */
object Backup {
    private const val FORMAT = "reading-room-backup"
    private const val VERSION = 1

    @Serializable
    private data class File(
        val format: String = "",
        val version: Int = 0,
        val sources: Sources = Sources(),
        val channelNames: Map<String, String> = emptyMap(),
        val saved: List<SharedItem> = emptyList(),
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Written piece by piece, one saved item per line, so the text of every saved article is never in memory at once.
     * Returns how many saved items were written. Leaves [out] open.
     */
    suspend fun write(out: OutputStream, offer: Offer, createdAt: String, load: suspend (SharedItem) -> SharedItem?): Int {
        val w = out.bufferedWriter(Charsets.UTF_8)
        val names = json.encodeToString(MapSerializer(String.serializer(), String.serializer()), offer.channelNames)
        w.write("{\n\"format\": \"$FORMAT\",\n\"version\": $VERSION,\n\"createdAt\": \"$createdAt\",\n")
        w.write("\"sources\": ${SourcesJson.json.encodeToString(Sources.serializer(), offer.sources)},\n\"channelNames\": $names,\n\"saved\": [")
        var n = 0
        for (item in offer.saved) {
            val full = load(item) ?: continue
            w.write(if (n++ == 0) "\n" else ",\n")
            w.write(json.encodeToString(SharedItem.serializer(), full))
        }
        w.write("\n]\n}\n")
        w.flush()
        return n
    }

    /** Throws [LanSyncException] with a message for the user when this is not a usable backup. */
    @OptIn(ExperimentalSerializationApi::class)
    fun read(input: InputStream): Offer {
        val file = try {
            json.decodeFromStream(File.serializer(), input)
        } catch (e: SerializationException) {
            throw LanSyncException("This is not a Reading Room backup, or the file is damaged.")
        }
        if (file.format != FORMAT) throw LanSyncException("This is not a Reading Room backup.")
        if (file.version > VERSION) throw LanSyncException("This backup was made by a newer Reading Room. Update the app, then try again.")
        return Offer(file.sources, file.channelNames, file.saved).cleaned()
    }
}
