package app.readingroom.lansync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The conversation between two devices, the same on both sides once they are connected: each says "the numbers match",
 * then each sends what it shares, and each reads what the other shares. Nothing is stored here.
 */
object Exchange {
    private const val CONFIRM = 1
    private const val OFFER = 2
    private const val ITEM = 3
    private const val END = 4

    const val MAX_ITEMS = 5_000
    private const val MAX_FRAME = 16 * 1024 * 1024
    private const val MAX_TOTAL = 48L * 1024 * 1024

    private const val HANDSHAKE_MS = 10_000
    private const val PERSON_MS = 120_000
    private const val TRANSFER_MS = 30_000

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun handshake(socket: Socket, joining: Boolean, myName: String): SecureLink = socket.guarded {
        socket.tcpNoDelay = true
        socket.soTimeout = HANDSHAKE_MS
        SecureLink.open(socket.getInputStream(), socket.getOutputStream(), joining, myName)
    }

    /**
     * [confirmed] completes when the person has answered "do the numbers match?". [load] adds the text to an item just
     * before it is sent, so a long list of saved articles is never in memory as a whole; null skips an item that is gone.
     * Returns what the other device shares, already cleaned.
     */
    suspend fun run(
        socket: Socket,
        link: SecureLink,
        offer: Offer,
        confirmed: Deferred<Boolean>,
        load: suspend (SharedItem) -> SharedItem?,
        onTransfer: () -> Unit,
    ): Offer = socket.guarded {
        socket.soTimeout = PERSON_MS
        val peerConfirmed = async { if (link.receive(1).type != CONFIRM) throw LanSyncException("The other device stopped the sync.") }
        if (!confirmed.await()) throw LanSyncException("Stopped, because the numbers did not match. Nothing was shared.")
        link.send(CONFIRM)
        peerConfirmed.await()

        socket.soTimeout = TRANSFER_MS
        onTransfer()
        // Both sides send and read at the same time: if both only sent first, two long lists would block each other.
        val sending = launch { sendOffer(link, offer, load) }
        val received = readOffer(link)
        sending.join()
        received.cleaned()
    }.also { socket.close() }

    private suspend fun sendOffer(link: SecureLink, offer: Offer, load: suspend (SharedItem) -> SharedItem?) {
        var total = 0L
        fun send(type: Int, text: String) {
            val body = text.toByteArray()
            total += body.size
            if (body.size > MAX_FRAME || total > MAX_TOTAL) throw LanSyncException("That is too much to send at once. Choose fewer saved items.")
            link.send(type, body)
        }
        send(OFFER, json.encodeToString(Offer.serializer(), offer.copy(saved = emptyList())))
        for (item in offer.saved.take(MAX_ITEMS)) load(item)?.let { send(ITEM, json.encodeToString(SharedItem.serializer(), it)) }
        link.send(END)
    }

    private fun readOffer(link: SecureLink): Offer {
        var total = 0L
        var offer: Offer? = null
        val saved = ArrayList<SharedItem>()
        try {
            while (true) {
                val frame = link.receive(MAX_FRAME)
                total += frame.body.size
                if (total > MAX_TOTAL || saved.size > MAX_ITEMS) throw LanSyncException("The other device sent too much at once. Choose fewer saved items there.")
                val head = offer
                when {
                    frame.type == OFFER && head == null -> offer = json.decodeFromString(Offer.serializer(), String(frame.body, Charsets.UTF_8))
                    frame.type == ITEM && head != null -> saved += json.decodeFromString(SharedItem.serializer(), String(frame.body, Charsets.UTF_8))
                    frame.type == END && head != null -> return head.copy(saved = saved)
                    else -> throw LanSyncException("The other device sent something unexpected. Try again.")
                }
            }
        } catch (e: SerializationException) {
            throw LanSyncException("The two devices have different versions of Reading Room. Update both, then try again.")
        }
    }

    /** Socket reads ignore coroutine cancellation, so when [block] fails or is cancelled the socket is closed under it. */
    private suspend fun <T> Socket.guarded(block: suspend CoroutineScope.() -> T): T = try {
        withContext(Dispatchers.IO) {
            val finished = AtomicBoolean(false)
            val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { if (!finished.get()) runCatching { close() } }
            }
            block().also { finished.set(true); guard.cancel() }
        }
    } catch (e: IOException) {
        currentCoroutineContext().ensureActive() // cancelled: the "socket closed" error is our own doing, not a lost connection
        throw e
    }
}
