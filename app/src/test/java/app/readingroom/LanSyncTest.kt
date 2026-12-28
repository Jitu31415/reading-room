package app.readingroom

import app.readingroom.data.sources.Feed
import app.readingroom.data.sources.Sources
import app.readingroom.data.sources.SourcesJson
import app.readingroom.lansync.Backup
import app.readingroom.lansync.Exchange
import app.readingroom.lansync.LanSync
import app.readingroom.lansync.LanSyncException
import app.readingroom.lansync.Offer
import app.readingroom.lansync.SecureLink
import app.readingroom.lansync.SharedItem
import app.readingroom.lansync.SyncGroup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class LanSyncTest {
    private val ch1 = "UC" + "a".repeat(22)
    private val ch2 = "UC" + "b".repeat(22)

    private fun article(id: String, body: String? = "<p>text</p>") = SharedItem(SyncGroup.SavedArticles, id, "Title $id", "Feed", 5, "https://a.example/$id", "Blog", body = body)

    private fun sockets(): Pair<Socket, Socket> = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { s ->
        val joiner = Socket(InetAddress.getLoopbackAddress(), s.localPort)
        joiner to s.accept()
    }

    // ---- choosing and merging ------------------------------------------------------------------

    private val shared = Offer(
        Sources(
            youtube = mapOf("math" to listOf(ch1, ch2)), substack = listOf("karpathy"),
            news = listOf(Feed("N", "https://n.example/rss", "bd")), blogs = listOf(Feed("B", "http://b.example/feed/")),
        ),
        mapOf(ch1 to "Channel one", ch2 to "Channel two"), listOf(article("1"), article("2")),
    )

    @Test fun onlyTickedLinesAreShared() {
        val keys = shared.choices().filter { it.title in setOf("N", "Channel two", "Title 2") }.map { it.key }.toSet()
        assertEquals(3, keys.size)
        assertEquals(
            Offer(Sources(youtube = mapOf("math" to listOf(ch2)), news = shared.sources.news), mapOf(ch2 to "Channel two"), listOf(article("2"))),
            shared.pick(keys),
        )
        assertEquals(Offer(), shared.pick(emptySet()))
        assertEquals(shared, shared.pick(shared.choices().map { it.key }.toSet()))
    }

    @Test fun whatThisDeviceHasIsLeftOut() {
        val here = Sources(youtube = mapOf("other" to listOf(ch1)), substack = listOf("https://karpathy.substack.com"), papers = listOf(Feed("Renamed", "https://b.example/feed")))
        val fresh = shared.newTo(here, setOf(article("1").key))
        assertEquals(listOf("N", "Channel two", "Title 2"), fresh.choices().map { it.title })
    }

    @Test fun mergeOnlyAdds() {
        val here = Sources(
            youtube = mapOf("math" to listOf(ch1)), news = listOf(Feed("N", "https://different.example/rss")),
            readerHosts = listOf("mine.example"),
        )
        val merged = Offer.merge(here, shared.sources.copy(readerHosts = listOf("evil.example")))
        assertEquals(mapOf("math" to listOf(ch1, ch2)), merged.youtube)
        assertEquals(listOf(here.news[0], Feed("N (2)", "https://n.example/rss", "bd")), merged.news)
        assertEquals(listOf("mine.example"), merged.readerHosts)
        assertEquals(merged, Offer.merge(merged, shared.sources))
        assertNull(SourcesJson.validate(SourcesJson.json.encodeToString(Sources.serializer(), merged)))
    }

    @Test fun malformedThingsAreDropped() {
        val dirty = Offer(
            Sources(
                youtube = mapOf("" to listOf(ch1), "x" to listOf("nope", ch1, ch1)), substack = listOf("bad slug!", "ok", "ok"),
                news = listOf(Feed("", "https://a.example"), Feed("F", "file:///etc/passwd"), Feed("G", "https://g.example"), Feed("G", "https://h.example")),
                readerHosts = listOf("evil.example"),
            ),
            saved = listOf(
                article("1"), article("1"), article("2").copy(url = "javascript:alert(1)"), article("3").copy(category = "Weird"),
                SharedItem(SyncGroup.SavedVideos, "short", "v", "c", 0, category = "x"), SharedItem(SyncGroup.News, "1", "t", "s", 0),
                SharedItem(SyncGroup.SavedSubstack, "s", "t", "a", 0, body = ""),
                SharedItem(SyncGroup.SavedVideos, "abcdefghijk", "v", "c", Long.MAX_VALUE, category = "x", thumbnail = "http://t.example/a.jpg"),
            ),
        ).cleaned(now = 100)
        assertEquals(Sources(youtube = mapOf("x" to listOf(ch1)), substack = listOf("ok"), news = listOf(Feed("G", "https://g.example"))), dirty.sources)
        assertEquals(listOf("1", "2", "s", "abcdefghijk"), dirty.saved.map { it.id })
        assertEquals("", dirty.saved[1].url) // the text is kept, the bad link is not
        assertEquals(100L to null, dirty.saved[3].publishedAt to dirty.saved[3].thumbnail)
    }

    @Test fun onlyLocalAddressesAreAccepted() {
        assertEquals(LanSync.PORT, LanSync.parseAddress(" 192.168.0.12 ")!!.port)
        assertEquals(4000, LanSync.parseAddress("10.0.2.2:4000")!!.port)
        for (bad in listOf("8.8.8.8", "example.com", "192.168.0.300", "192.168.0.1:0", "192.168.0.1:99999", "")) assertNull(bad, LanSync.parseAddress(bad))
        assertTrue(LanSync.isLocal(InetAddress.getByName("fe80::1")))
        assertTrue(LanSync.isLocal(InetAddress.getByName("fd12::1")))
        assertFalse(LanSync.isLocal(InetAddress.getByName("2001:db8::1")))
    }

    // ---- backup file ---------------------------------------------------------------------------

    private fun backup(offer: Offer, load: suspend (SharedItem) -> SharedItem? = { it }): String =
        ByteArrayOutputStream().also { runBlocking { Backup.write(it, offer, "2026-12-28", load) } }.toString("UTF-8")

    private fun restore(text: String) = Backup.read(text.byteInputStream())

    @Test fun backupComesBackTheSame() {
        val offer = shared.copy(
            saved = shared.saved + SharedItem(SyncGroup.SavedSubstack, "p", "\"পড়া\" \u2028 \\ </script>", "a", 7, "https://a.example/p", body = "") +
                SharedItem(SyncGroup.SavedVideos, "abcdefghijk", "v", "c", 9, category = "math", thumbnail = "https://i.example/a.jpg"),
        )
        assertEquals(offer, restore(backup(offer)))
        assertEquals(Offer(), restore(backup(Offer())))
    }

    @Test fun anItemDeletedWhileSavingLeavesAValidFile() {
        assertEquals(listOf("2"), restore(backup(shared) { if (it.id == "1") null else it }).saved.map { it.id })
    }

    @Test fun backupSourcesAreAUsableSourcesFile() {
        val sources = Json.parseToJsonElement(backup(shared)).jsonObject["sources"].toString()
        assertNull(SourcesJson.validate(sources))
        assertEquals(shared.sources, SourcesJson.parse(sources))
    }

    @Test fun otherFilesAreRefused() {
        val good = backup(shared)
        for (bad in listOf("", "hello", "[]", "{}", "\u0000\u0001PK", good.dropLast(20), good.replace("reading-room-backup", "other"), """{"news":[]}""")) {
            assertTrue(bad.take(30), runCatching { restore(bad) }.exceptionOrNull() is LanSyncException)
        }
        assertTrue(runCatching { restore(good.replace("\"version\": 1", "\"version\": 2")) }.exceptionOrNull()!!.message!!.contains("newer"))
        assertEquals(shared, restore(good.replace("\"version\": 1", "\"version\": 1, \"added later\": {\"x\": 1}")))
    }

    // ---- the connection ------------------------------------------------------------------------

    private class Outcome(val code: String, val peer: String, val got: Result<Offer>)

    /** Runs both devices against each other over real sockets. */
    private fun meet(a: Offer, b: Offer, aSays: Boolean = true, bSays: Boolean = true, load: suspend (SharedItem) -> SharedItem? = { it }): Pair<Outcome, Outcome> = runBlocking {
        withTimeout(20_000) {
            val (joiner, host) = sockets()
            supervisorScope {
                fun side(socket: Socket, joining: Boolean, offer: Offer, says: Boolean) = async(Dispatchers.IO) {
                    val link = Exchange.handshake(socket, joining, if (joining) "Phone" else "Tablet")
                    Outcome(link.code, link.peerName, runCatching { Exchange.run(socket, link, offer, CompletableDeferred(says), load) {} })
                }
                val x = side(joiner, true, a, aSays)
                val y = side(host, false, b, bSays)
                x.await() to y.await()
            }
        }
    }

    @Test fun bothSidesGetWhatTheOtherShares() {
        val (phone, tablet) = meet(shared, Offer(Sources(substack = listOf("other"))))
        assertEquals(phone.code, tablet.code)
        assertTrue(phone.code.matches(Regex("\\d{6}")))
        assertEquals("Tablet" to "Phone", phone.peer to tablet.peer)
        assertEquals(listOf("other"), phone.got.getOrThrow().sources.substack)
        assertEquals(shared, tablet.got.getOrThrow())
    }

    @Test fun twoLongListsDoNotBlockEachOther() {
        val big = Offer(saved = List(60) { article("$it", body = null) })
        val text = "<p>" + "পড়া ".repeat(20_000) + "</p>"
        val (phone, tablet) = meet(big, big) { if (it.id == "7") null else it.copy(body = text) }
        for (got in listOf(phone.got, tablet.got)) {
            assertEquals(59, got.getOrThrow().saved.size) // one was deleted meanwhile
            assertEquals(text, got.getOrThrow().saved.last().body)
        }
    }

    @Test fun nothingIsSharedWhenOnePersonSaysNo() {
        var loaded = false
        val (phone, tablet) = meet(shared, shared, bSays = false) { loaded = true; it }
        assertTrue(phone.got.exceptionOrNull() is LanSyncException)
        assertTrue(tablet.got.exceptionOrNull() is LanSyncException)
        assertFalse(loaded)
    }

    @Test fun leavingTheScreenClosesTheConnection() = runBlocking<Unit> {
        withTimeout(10_000) {
            val (joiner, host) = sockets()
            val a = async(Dispatchers.IO) { Exchange.handshake(joiner, true, "A") }
            val hostLink = Exchange.handshake(host, false, "B")
            a.await()
            val waiting = launch { Exchange.run(host, hostLink, Offer(), CompletableDeferred(), { it }) {} }
            delay(200)
            waiting.cancel()
            waiting.join()
            assertTrue(host.isClosed)
        }
    }

    @Test fun someoneInTheMiddleGivesDifferentNumbers() = runBlocking<Unit> {
        val (phone, evilHost) = sockets()
        val (evilJoiner, tablet) = sockets()
        val links = listOf(phone to true, evilHost to false, evilJoiner to true, tablet to false)
            .map { (s, joining) -> async(Dispatchers.IO) { Exchange.handshake(s, joining, "x") } }.map { it.await() }
        assertEquals(links[0].code, links[1].code)
        // Equal by chance once in a million runs.
        assertFalse(links[0].code == links[3].code)
    }

    @Test fun sharedTextIsNotReadableOnTheWireAndChangesAreNoticed() = runBlocking<Unit> {
        val (joiner, host) = sockets()
        val wire = ByteArrayOutputStream()
        val tapped = object : OutputStream() {
            val real = joiner.getOutputStream()
            override fun write(b: Int) { wire.write(b); real.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) {
                // Flips the last byte of the second frame only.
                val copy = b.copyOfRange(off, off + len)
                if (wire.size() > 0 && tamper) copy[copy.size - 1] = (copy.last().toInt() xor 1).toByte()
                wire.write(copy); real.write(copy)
            }
            override fun flush() = real.flush()
            var tamper = false
        }
        val a = async(Dispatchers.IO) { SecureLink.open(joiner.getInputStream(), tapped, true, "A") }
        val b = SecureLink.open(host.getInputStream(), host.getOutputStream(), false, "B")
        val link = a.await()
        link.send(3, "a private article".toByteArray())
        assertEquals("a private article", String(b.receive(100).body))
        assertFalse("private" in String(wire.toByteArray(), Charsets.ISO_8859_1))
        tapped.tamper = true
        link.send(3, "another".toByteArray())
        assertNotNull(runCatching { b.receive(100) }.exceptionOrNull() as? LanSyncException)
        joiner.close(); host.close()
    }

    @Test fun anotherProgramOnThePortIsRefused() = runBlocking<Unit> {
        val (joiner, host) = sockets()
        joiner.getOutputStream().apply { write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); flush() }
        assertTrue(runCatching { Exchange.handshake(host, false, "B") }.exceptionOrNull() is LanSyncException)
        assertTrue(host.isClosed)
    }

    @Test fun namesFromTheNetworkAreOnePlainLine() {
        assertEquals("AB", SecureLink.cleanName("A\n\u202EB"))
        assertEquals("Another device", SecureLink.cleanName(" \u0000 "))
        assertEquals(40, SecureLink.cleanName("x".repeat(90)).length)
    }
}
