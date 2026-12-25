package app.readingroom.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.EOFException

/**
 * Reads a file as a series of small range requests instead of one long one.
 *
 * YouTube throttles a single open-ended request to well below playback speed, or refuses it with 403,
 * while the same bytes asked for in pieces arrive at full speed. To the player this looks like one stream.
 */
class ChunkedDataSource(private val upstream: HttpDataSource) : DataSource {
    private var spec: DataSpec? = null
    private var position = 0L
    /** Absolute end of the data, or [C.LENGTH_UNSET] until the server has told us. */
    private var end = C.LENGTH_UNSET.toLong()
    private var chunkLength = 0L
    private var chunkRead = 0L

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        position = dataSpec.position
        end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) position + dataSpec.length else C.LENGTH_UNSET.toLong()
        openChunk()
        return if (end == C.LENGTH_UNSET.toLong()) end else end - dataSpec.position
    }

    private fun openChunk() {
        chunkLength = if (end == C.LENGTH_UNSET.toLong()) CHUNK else minOf(CHUNK, end - position)
        chunkRead = 0
        upstream.open(spec!!.buildUpon().setPosition(position).setLength(chunkLength).build())
        if (end == C.LENGTH_UNSET.toLong()) totalSize()?.let { end = it }
    }

    /** The full size from "Content-Range: bytes 0-1048575/52428800". */
    private fun totalSize(): Long? = upstream.responseHeaders.entries
        .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
        ?.value?.firstOrNull()?.substringAfterLast('/')?.trim()?.toLongOrNull()

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            if (position == end) return C.RESULT_END_OF_INPUT
            if (chunkRead < chunkLength) {
                val n = upstream.read(buffer, offset, length)
                if (n != C.RESULT_END_OF_INPUT) {
                    position += n
                    chunkRead += n
                    return n
                }
                if (end == C.LENGTH_UNSET.toLong()) return C.RESULT_END_OF_INPUT // size never announced: a short piece is the last one
                if (chunkRead == 0L) throw EOFException("The server sent an empty piece at $position of $end")
            }
            upstream.close()
            openChunk()
        }
    }

    override fun getUri(): Uri? = upstream.uri
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders
    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)
    override fun close() = upstream.close()

    class Factory(private val upstream: HttpDataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedDataSource(upstream.createDataSource())
    }

    private companion object {
        const val CHUNK = 1024L * 1024
    }
}
