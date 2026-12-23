package com.voluene.monobrowser.download

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class HttpResumeTest {
    private fun plan(status: Int, offset: Long, known: Long = 200, safe: Boolean = true, range: String? = null, length: Long = -1) =
        HttpResume.plan(status, offset, known, safe, range, length)

    @Test fun goesOnOnlyWithTheSameFileAtTheRightPlace() {
        assertEquals(HttpResume.Plan.Continue(200), plan(206, 100, range = "bytes 100-199/200"))
        assertEquals(HttpResume.Plan.Continue(200), plan(206, 100, range = "bytes 100-199/*"))
        assertEquals(HttpResume.Plan.AskWhole, plan(206, 100, range = "bytes 0-199/200"))
        assertEquals(HttpResume.Plan.AskWhole, plan(206, 100, range = null))
        // Without a validator an unchanged size is asked for.
        assertEquals(HttpResume.Plan.Continue(200), plan(206, 100, safe = false, range = "bytes 100-199/200"))
        assertEquals(HttpResume.Plan.AskWhole, plan(206, 100, safe = false, range = "bytes 100-299/300"))
        assertEquals(HttpResume.Plan.AskWhole, plan(206, 100, known = -1, safe = false, range = "bytes 100-199/200"))
    }

    @Test fun otherAnswers() {
        assertEquals(HttpResume.Plan.Restart(300), plan(200, 100, length = 300))
        assertEquals(HttpResume.Plan.Complete, plan(416, 200))
        assertEquals(HttpResume.Plan.AskWhole, plan(416, 100))
        assertEquals(HttpResume.Plan.Fail(true), plan(503, 0))
        assertEquals(HttpResume.Plan.Fail(true), plan(429, 0))
        assertEquals(HttpResume.Plan.Fail(false), plan(404, 0))
        assertEquals(HttpResume.Plan.Fail(false), plan(403, 10))
        assertNull(HttpResume.Validators("W/\"x\"").ifRange)
        assertEquals("date", HttpResume.Validators("W/\"x\"", "date").ifRange)
        assertEquals("\"x\"", HttpResume.Validators("\"x\"", "date").ifRange)
        assertEquals(60_000L, HttpResume.backoff(30))
    }
}

class DownloadEngineTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val content = ByteArray(600_000) { (it * 31 % 251).toByte() }
    private val requests = CopyOnWriteArrayList<Map<String, String?>>()
    @Volatile private var etag = "\"one\""
    /** Bytes after which the server cuts the connection off once; 0 = never. */
    @Volatile private var cutAt = 0
    /** Milliseconds per 20 000 bytes. */
    @Volatile private var slow = 0L
    private val scopes = ArrayList<CoroutineScope>()

    private inner class Folder : DownloadFiles {
        private fun part(uri: String) = File("$uri.part")
        override fun create(name: String, mimeType: String): String {
            var uri = File(folder.root, name).path
            var n = 1
            while (File(uri).exists() || part(uri).exists()) uri = File(folder.root, "${n++}-$name").path
            part(uri).createNewFile()
            return uri
        }
        override fun open(uri: String): DownloadSink {
            val file = RandomAccessFile(part(uri), "rw").also { it.seek(it.length()) }
            return object : DownloadSink {
                override val size get() = file.length()
                override fun truncate(size: Long) { file.setLength(size); file.seek(size) }
                override fun write(buffer: ByteArray, count: Int) = file.write(buffer, 0, count)
                override fun sync() = file.fd.sync()
                override fun close() = file.close()
            }
        }
        override fun publish(uri: String): String? = File(uri).name.takeIf { part(uri).renameTo(File(uri)) }
        override fun keep(uri: String) = Unit
        override fun delete(uri: String) { part(uri).delete(); File(uri).delete() }
        override fun exists(uri: String) = part(uri).exists() || File(uri).exists()
    }

    private fun engine(online: () -> Boolean = { true }, giveUpMs: Long = 60_000) = DownloadEngine(
        File(folder.root, "list.json"), Folder(), CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it },
        online = online, giveUpMs = giveUpMs, retryDelay = { 20 },
    )

    private fun DownloadEngine.begin(path: String, private: Boolean = false, cookie: String? = "c=1", cookies: ((String) -> String?)? = null) =
        start("$base$path", "file.bin", "application/octet-stream", "UA", "$base/page", cookie, private, cookies)!!.id

    private fun await(what: String, timeout: Long = 10_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (!condition()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun DownloadEngine.awaitStatus(id: Long, status: DownloadStatus) = await("$status, is ${get(id)}") { get(id)?.status == status }

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/file") { x ->
            val range = x.requestHeaders.getFirst("Range")
            val ifRange = x.requestHeaders.getFirst("If-Range")
            requests += mapOf("range" to range, "ifRange" to ifRange, "cookie" to x.requestHeaders.getFirst("Cookie"), "referer" to x.requestHeaders.getFirst("Referer"))
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()?.takeIf { ifRange == null || ifRange == etag } ?: 0
            x.responseHeaders.add("ETag", etag)
            if (from > 0) x.responseHeaders.add("Content-Range", "bytes $from-${content.size - 1}/${content.size}")
            runCatching {
                x.sendResponseHeaders(if (from > 0) 206 else 200, (content.size - from).toLong())
                var at = from
                while (at < content.size) {
                    if (cutAt in 1..at) { cutAt = 0; break }
                    val n = minOf(20_000, content.size - at)
                    x.responseBody.write(content, at, n)
                    x.responseBody.flush()
                    at += n
                    if (slow > 0) Thread.sleep(slow)
                }
            }
            x.close()
        }
        server.createContext("/missing") { x -> x.sendResponseHeaders(404, -1); x.close() }
        server.createContext("/moved") { x -> x.responseHeaders.add("Location", "http://localhost:${server.address.port}/file"); x.sendResponseHeaders(302, -1); x.close() }
        server.start()
    }

    @After fun stop() {
        server.stop(0)
        scopes.forEach { scope -> scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    private fun file(engine: DownloadEngine, id: Long) = File(engine.get(id)!!.uri).readBytes()

    @Test fun downloadsAFile() {
        val e = engine()
        val id = e.begin("/file")
        e.awaitStatus(id, DownloadStatus.DONE)
        assertArrayEquals(content, file(e, id))
        val item = e.item(id)!!
        assertEquals(100, item.percent)
        assertTrue(item.isOwn)
        assertNull(e.get(id)!!.cookie) // not needed any more
        assertEquals("$base/page", requests.single()["referer"])
        assertEquals("c=1", requests.single()["cookie"])
    }

    @Test fun pausedAndResumedItGoesOnWhereItStopped() {
        slow = 15
        val e = engine()
        val id = e.begin("/file")
        await("some bytes") { e.get(id)!!.done > 60_000 }
        e.pause(id)
        assertEquals(DownloadStatus.PAUSED, e.get(id)!!.status)
        await("the last write") { !e.busy }
        Thread.sleep(150)
        val stopped = e.get(id)!!.done
        assertTrue(stopped < content.size)
        Thread.sleep(100)
        assertEquals(stopped, e.get(id)!!.done)
        assertTrue(e.item(id)!!.canResume)
        slow = 0
        e.resume(id)
        e.awaitStatus(id, DownloadStatus.DONE)
        assertArrayEquals(content, file(e, id))
        assertEquals("bytes=$stopped-", requests.last()["range"])
        assertEquals("\"one\"", requests.last()["ifRange"])
    }

    @Test fun quickPausesAndResumesNeverMixTheFile() {
        slow = 2
        val e = engine()
        val id = e.begin("/file")
        repeat(15) {
            Thread.sleep(8)
            e.pause(id)
            e.resume(id)
        }
        slow = 0
        e.awaitStatus(id, DownloadStatus.DONE)
        assertArrayEquals(content, file(e, id))
    }

    @Test fun aChangedFileComesFromTheStart() {
        slow = 15
        val e = engine()
        val id = e.begin("/file")
        await("some bytes") { e.get(id)!!.done > 60_000 }
        e.pause(id)
        slow = 0
        etag = "\"two\""
        content.reverse()
        e.resume(id)
        e.awaitStatus(id, DownloadStatus.DONE)
        assertArrayEquals(content, file(e, id))
    }

    @Test fun aBrokenConnectionIsPickedUpAgain() {
        cutAt = 200_000
        val e = engine()
        val id = e.begin("/file")
        e.awaitStatus(id, DownloadStatus.DONE)
        assertArrayEquals(content, file(e, id))
        assertEquals(2, requests.size)
        assertTrue(requests[1]["range"] != null)
    }

    @Test fun theNextProcessGoesOn() {
        slow = 15
        val first = engine()
        val id = first.begin("/file")
        val private = first.begin("/file", private = true, cookie = "secret=1")
        await("some bytes") { first.get(id)!!.done > 60_000 && first.get(private)!!.done > 60_000 }
        // The process dies: its coroutines are gone, the list is what was last written.
        first.pause(id)
        first.pause(private)
        Thread.sleep(150)
        val saved = File(folder.root, "list.json")
        assertFalse(saved.readText().contains("secret"))
        saved.writeText(saved.readText().replace("PAUSED", "RUNNING"))
        slow = 0
        val second = engine()
        assertTrue(second.resumeInterrupted())
        second.awaitStatus(id, DownloadStatus.DONE)
        second.awaitStatus(private, DownloadStatus.DONE)
        assertArrayEquals(content, file(second, id))
        assertArrayEquals(content, file(second, private))
        assertFalse(engine().resumeInterrupted())
    }

    @Test fun whatTheServerRefusesFails() {
        val e = engine()
        val id = e.begin("/missing")
        e.awaitStatus(id, DownloadStatus.FAILED)
        val part = File(e.get(id)!!.uri + ".part")
        assertTrue(part.exists())
        e.forget(id)
        assertNull(e.get(id))
        assertFalse(part.exists())
    }

    @Test fun cancelDeletesAndForgetKeepsAFinishedFile() {
        val e = engine()
        val id = e.begin("/file")
        e.awaitStatus(id, DownloadStatus.DONE)
        val kept = File(e.get(id)!!.uri)
        e.forget(id)
        assertTrue(kept.exists())
        slow = 15
        val other = e.begin("/file")
        assertNotEquals(id, other)
        await("some bytes") { e.get(other)!!.done > 0 }
        val part = File(e.get(other)!!.uri + ".part")
        e.cancel(other)
        assertNull(e.get(other))
        assertFalse(part.exists())
    }

    @Test fun withoutANetworkItWaitsAndThenPauses() {
        cutAt = 100_000
        var online = false
        val e = engine(online = { online }, giveUpMs = 1_500)
        val id = e.begin("/file")
        await("the wait") { e.get(id)!!.status == DownloadStatus.PENDING && e.get(id)!!.done > 0 }
        e.awaitStatus(id, DownloadStatus.PAUSED)
        online = true
        e.resume(id)
        e.awaitStatus(id, DownloadStatus.DONE)
        assertArrayEquals(content, file(e, id))
    }

    @Test fun cookiesStayWithTheirSite() {
        val e = engine()
        // Another host after the redirect: the cookies the download began with are not for it.
        val id = e.begin("/moved")
        e.awaitStatus(id, DownloadStatus.DONE)
        assertNull(requests.last()["cookie"])
        // The tab's profile is asked for the new address.
        val live = e.begin("/moved", cookies = { url -> "for=" + java.net.URL(url).host })
        e.awaitStatus(live, DownloadStatus.DONE)
        assertEquals("for=localhost", requests.last()["cookie"])
    }

    @Test fun theNotificationOffersPauseOrResume() {
        fun item(id: Long, status: DownloadStatus) = DownloadItem(id, "f", status, 1, 2, null)
        val running = DownloadProgress.summary(listOf(item(-1, DownloadStatus.RUNNING), item(5, DownloadStatus.RUNNING)))
        assertEquals(listOf(-1L), running.pausable)
        assertFalse(running.paused)
        val paused = DownloadProgress.summary(listOf(item(-1, DownloadStatus.PAUSED)))
        assertEquals(listOf(-1L), paused.resumable)
        assertTrue(paused.paused)
        // The system's own downloads cannot be paused by us.
        assertFalse(item(5, DownloadStatus.RUNNING).canPause)
        assertFalse(item(5, DownloadStatus.PAUSED).canResume)
    }
}
