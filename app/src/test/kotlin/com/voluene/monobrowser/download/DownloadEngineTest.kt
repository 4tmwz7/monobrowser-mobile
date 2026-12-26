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
import java.util.concurrent.ConcurrentHashMap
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

    @Test fun refererByTheBrowsersRule() {
        fun referer(from: String?, to: String) = HttpResume.referer(from, to)
        assertEquals("https://a.com/p?q=1", referer("https://user:pw@a.com/p?q=1#frag", "https://a.com/file"))
        assertEquals("https://a.com/p", referer("https://a.com/p", "https://a.com:443/file"))
        assertEquals("https://a.com/", referer("https://a.com/p?token=1", "https://b.com/file"))
        assertEquals("http://a.com:8080/", referer("http://a.com:8080/p", "http://a.com/file"))
        assertNull(referer("https://a.com/p", "http://a.com/file"))
        assertEquals("http://a.com/", referer("http://a.com/p", "https://a.com/file"))
        assertNull(referer("about:blank", "https://a.com/"))
        assertNull(referer(null, "https://a.com/"))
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
    /** Where a published file is now, by its uri (which stays). */
    private val shown = ConcurrentHashMap<String, File>()
    private val types = ConcurrentHashMap<String, String>()
    /** Run in the middle of the engine's calls into the files. */
    @Volatile private var onExists: () -> Unit = {}
    @Volatile private var onCreate: () -> Unit = {}
    /** `/file` answers with a sign-in page / refuses. */
    @Volatile private var signIn = false
    @Volatile private var refuse = false
    /** What `/get` answers with. */
    @Volatile private var body = ByteArray(0)
    @Volatile private var contentType: String? = null
    @Volatile private var disposition: String? = null

    private inner class Folder : DownloadFiles {
        private fun part(uri: String) = File("$uri.part")
        override fun create(name: String, mimeType: String): String {
            onCreate()
            var uri = File(folder.root, name).path
            var n = 1
            while (File(uri).exists() || part(uri).exists() || shown.containsKey(uri)) uri = File(folder.root, "${n++}-$name").path
            part(uri).createNewFile()
            types[uri] = mimeType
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
        override fun readHead(uri: String, max: Int) = part(uri).inputStream().use { input ->
            val head = ByteArray(max)
            head.copyOf(input.read(head).coerceAtLeast(0))
        }
        override fun publish(uri: String, name: String, mimeType: String): String? {
            var target = File(folder.root, name)
            var n = 1
            while (target.exists()) target = File(folder.root, DownloadNames.numbered(name, n++))
            if (!part(uri).renameTo(target)) return null
            shown[uri] = target
            types[uri] = mimeType
            return target.name
        }
        override fun keep(uri: String) = Unit
        override fun delete(uri: String) { part(uri).delete(); shown.remove(uri)?.delete() }
        override fun exists(uri: String): Boolean {
            onExists()
            return part(uri).exists() || shown[uri]?.exists() == true
        }
    }

    private fun engine(
        online: () -> Boolean = { true }, giveUpMs: Long = 60_000, retryDelay: (Int) -> Long = { 20 }, maxAttempts: Int = 8,
        profileCookies: suspend (String) -> ((String) -> String?)? = { null }, lock: TransferLock = TransferLock.None,
    ) = DownloadEngine(
        File(folder.root, "list.json"), Folder(), CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it },
        online = online, giveUpMs = giveUpMs, retryDelay = retryDelay, names = TestNames.names,
        profileCookies = profileCookies, transferLock = lock, maxAttempts = maxAttempts,
    )

    private fun DownloadEngine.begin(
        path: String, private: Boolean = false, cookies: ((String) -> String?)? = { "c=1" }, profile: String? = null,
        mime: String? = "application/octet-stream", name: String? = "file.bin", onRecord: (Long) -> Unit = {},
    ): Long {
        val url = "$base$path"
        val file = if (name == null) TestNames.names.resolve(url, null, null, mime) else DownloadName(name, NameSource.URL, false)
        return start(url, file, mime, "UA", "$base/page", private, profile, cookies, onRecord)!!.id
    }

    /** `/get` with this answer, downloaded as the app would name it from what the WebView said. */
    private fun DownloadEngine.fetch(
        path: String, bytes: ByteArray, type: String? = null, header: String? = null, webViewType: String? = null,
    ): OwnDownload {
        body = bytes
        contentType = type
        disposition = header
        val id = begin(path, name = null, mime = webViewType)
        await("the end, is ${get(id)}") { get(id)?.status == DownloadStatus.DONE || get(id)?.status == DownloadStatus.FAILED }
        return get(id)!!
    }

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
            if (signIn || refuse) {
                val page = "<html>Sign in</html>".toByteArray()
                x.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                x.sendResponseHeaders(if (refuse) 403 else 200, page.size.toLong())
                x.responseBody.write(page)
                x.close()
                return@createContext
            }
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
        server.createContext("/get") { x ->
            requests += mapOf("path" to x.requestURI.path)
            contentType?.let { x.responseHeaders.add("Content-Type", it) }
            disposition?.let { x.responseHeaders.add("Content-Disposition", it) }
            x.sendResponseHeaders(200, body.size.toLong())
            x.responseBody.write(body)
            x.close()
        }
        server.createContext("/go") { x -> x.responseHeaders.add("Location", "/get/app.zip"); x.sendResponseHeaders(302, -1); x.close() }
        server.createContext("/busy") { x -> requests += mapOf("path" to "/busy"); x.sendResponseHeaders(503, -1); x.close() }
        server.createContext("/missing") { x -> x.sendResponseHeaders(404, -1); x.close() }
        server.createContext("/moved") { x -> x.responseHeaders.add("Location", "http://localhost:${server.address.port}/file"); x.sendResponseHeaders(302, -1); x.close() }
        server.start()
    }

    @After fun stop() {
        server.stop(0)
        scopes.forEach { scope -> scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }

    private fun file(engine: DownloadEngine, id: Long) = shown.getValue(engine.get(id)!!.uri).readBytes()

    @Test fun downloadsAFile() {
        val e = engine()
        val id = e.begin("/file")
        e.awaitStatus(id, DownloadStatus.DONE)
        assertArrayEquals(content, file(e, id))
        val item = e.item(id)!!
        assertEquals(100, item.percent)
        assertTrue(item.isOwn)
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
        val id = first.begin("/file", cookies = { "session=abc" }, profile = "site_a")
        val private = first.begin("/file", private = true, cookies = { "secret=1" })
        await("some bytes") { first.get(id)!!.done > 60_000 && first.get(private)!!.done > 60_000 }
        // The process dies: its coroutines are gone, the list is what was last written.
        first.pause(id)
        first.pause(private)
        Thread.sleep(150)
        val saved = File(folder.root, "list.json")
        // No cookies on the disk at all, and nothing of the page a private tab was on.
        assertFalse(saved.readText().contains("secret"))
        assertFalse(saved.readText().contains("session=abc"))
        assertEquals(1, Regex("/page").findAll(saved.readText()).count())
        saved.writeText(saved.readText().replace("PAUSED", "RUNNING"))
        slow = 0
        requests.clear()
        val asked = CopyOnWriteArrayList<String>()
        val second = engine(profileCookies = { profile -> asked += profile; { "again=$profile" } })
        assertTrue(second.resumeInterrupted())
        second.awaitStatus(id, DownloadStatus.DONE)
        second.awaitStatus(private, DownloadStatus.DONE)
        assertArrayEquals(content, file(second, id))
        assertArrayEquals(content, file(second, private))
        assertEquals(listOf("site_a"), asked) // never for the private one
        assertEquals(setOf("again=site_a", null), requests.map { it["cookie"] }.toSet())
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
        val kept = shown.getValue(e.get(id)!!.uri)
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

    @Test fun aRedirectIsAskedForCookiesAgainAndGetsATrimmedReferer() {
        val e = engine()
        val id = e.begin("/moved", cookies = { url -> "for=" + java.net.URL(url).host })
        e.awaitStatus(id, DownloadStatus.DONE)
        assertEquals("for=localhost", requests.last()["cookie"])
        assertEquals("$base/", requests.last()["referer"])
    }

    @Test fun anOldListLosesItsCookiesAtOnce() {
        val saved = File(folder.root, "list.json")
        saved.writeText("""[{"id":-1,"url":"$base/file","name":"a.bin","mimeType":"application/octet-stream","cookie":"secret=1","status":"DONE"}]""")
        assertEquals("a.bin", engine().get(-1)!!.name)
        assertFalse(saved.readText().contains("secret"))
    }

    @Test fun theProviderStaysAfterAFailureButNotAfterThePrivateSession() {
        refuse = true
        val e = engine()
        val normal = e.begin("/file", cookies = { "n=1" })
        e.awaitStatus(normal, DownloadStatus.FAILED)
        val private = e.begin("/file", private = true, cookies = { "p=1" })
        e.awaitStatus(private, DownloadStatus.FAILED)
        e.forgetPrivateCookies()
        refuse = false
        requests.clear()
        e.resume(normal)
        e.awaitStatus(normal, DownloadStatus.DONE)
        assertEquals("n=1", requests.last()["cookie"])
        e.resume(private)
        e.awaitStatus(private, DownloadStatus.DONE)
        assertNull(requests.last()["cookie"])
    }

    @Test fun theAnswerNamesAFileTheAddressDidNot() {
        val e = engine()
        val pdf = "%PDF-1.7 x".toByteArray()
        val byType = e.fetch("/get/download.php?id=1", pdf, type = "application/pdf")
        assertEquals("download.pdf", byType.name)
        assertEquals("application/pdf", byType.mimeType)
        assertEquals("application/pdf", types[byType.uri])
        assertEquals("report.pdf", e.fetch("/get/x.zip", pdf, header = "attachment; filename=\"report.pdf\"").name)
        // A redirect to the file's own name.
        assertEquals("app.zip", e.fetch("/go", byteArrayOf(1, 2, 3)).name)
        // A real extension is never replaced, a `.bin` of the server's own stays.
        assertEquals("firmware.bin", e.fetch("/get/firmware.bin", pdf, type = "application/pdf").name)
    }

    @Test fun theBytesNameWhatNothingElseDid() {
        val e = engine()
        val pdf = e.fetch("/get/blob", "%PDF-1.7 x".toByteArray(), type = "application/octet-stream")
        assertEquals("blob.pdf", pdf.name)
        assertEquals("application/pdf", pdf.mimeType)
        assertEquals("blob.pdf", shown.getValue(pdf.uri).name)
        val unknown = e.fetch("/get/what", byteArrayOf(1, 2, 3))
        assertEquals("what", unknown.name)
        assertEquals("application/octet-stream", unknown.mimeType)
    }

    @Test fun aSignInPageInsteadOfTheFileFails() {
        val e = engine()
        val failed = e.fetch("/get/a.pdf", "<html>Sign in</html>".toByteArray(), type = "text/html", webViewType = "application/pdf")
        assertEquals(DownloadStatus.FAILED, failed.status)
        assertEquals(1, requests.size) // not tried again
        // A page that was asked for, or that the server says to save, is the file.
        val page = "<html></html>".toByteArray()
        assertEquals(DownloadStatus.DONE, e.fetch("/get/a.html", page, type = "text/html", webViewType = "application/pdf").status)
        assertEquals(DownloadStatus.DONE, e.fetch("/get/b.pdf", page, type = "text/html", header = "attachment", webViewType = "application/pdf").status)
        assertEquals(DownloadStatus.DONE, e.fetch("/get/c.pdf", page, type = "text/html").status)
    }

    @Test fun aSignInPageOnResumeLeavesThePartialFile() {
        slow = 15
        val e = engine()
        // The expected type comes from the first answer here.
        val id = e.begin("/file", mime = null)
        await("some bytes") { e.get(id)!!.done > 60_000 }
        e.pause(id)
        Thread.sleep(150)
        val part = File(e.get(id)!!.uri + ".part")
        e.pause(id)
        val size = part.length()
        // The server of `/file` names no type at first; say it did.
        val list = File(folder.root, "list.json")
        list.writeText(list.readText().replace("\"status\":\"PAUSED\"", "\"status\":\"PAUSED\",\"expected\":\"application/zip\""))
        signIn = true
        val second = engine()
        second.resume(id)
        second.awaitStatus(id, DownloadStatus.FAILED)
        assertEquals(size, part.length())
        assertArrayEquals(content.copyOf(size.toInt()), part.readBytes())
    }

    @Test fun theIdIsListedBeforeAnythingIsAskedFor() {
        val e = engine()
        var listed = 0L
        val id = e.begin("/file", onRecord = { id ->
            Thread.sleep(100)
            assertTrue(requests.isEmpty())
            listed = id
        })
        assertEquals(id, listed)
        e.awaitStatus(id, DownloadStatus.DONE)
    }

    @Test fun aPauseDuringAResumeWins() {
        refuse = true
        val e = engine()
        val id = e.begin("/file")
        e.awaitStatus(id, DownloadStatus.FAILED)
        refuse = false
        requests.clear()
        onExists = { e.pause(id) }
        e.resume(id)
        // The partial file is gone: the new one made for the resume must not be left behind either.
        onExists = {}
        File(e.get(id)!!.uri + ".part").delete()
        onCreate = { e.pause(id) }
        e.resume(id)
        onCreate = {}
        Thread.sleep(150)
        assertEquals(DownloadStatus.FAILED, e.get(id)!!.status)
        assertTrue(requests.isEmpty())
        assertFalse(folder.root.listFiles()!!.any { it.name.endsWith(".part") })
    }

    @Test fun afterTheLastTryItFailsWithoutWaiting() {
        val e = engine(retryDelay = { if (it >= 3) 60_000 else 10 }, maxAttempts = 3)
        val id = e.begin("/busy")
        await("failed, is ${e.get(id)}", timeout = 5_000) { e.get(id)!!.status == DownloadStatus.FAILED }
        assertEquals(3, requests.size)
    }

    private class CountingLock : TransferLock {
        @Volatile var held = false
        @Volatile var released = 0
        override fun hold() { held = true }
        override fun release() { held = false; released++ }
    }

    @Test fun awakeOnlyWhileSomethingIsTransferred() {
        slow = 15
        val lock = CountingLock()
        val e = engine(lock = lock)
        val one = e.begin("/file")
        val two = e.begin("/file")
        await("some bytes") { e.get(one)!!.done > 0 && e.get(two)!!.done > 0 }
        assertTrue(lock.held)
        e.pause(one)
        assertTrue(lock.held) // the other one still runs
        e.pause(two)
        assertFalse(lock.held)
        assertEquals(1, lock.released)
        slow = 0
        e.resume(one)
        e.awaitStatus(one, DownloadStatus.DONE)
        await("released") { !lock.held }
    }

    @Test fun notAwakeWhileWaitingForTheNetwork() {
        cutAt = 100_000
        var online = false
        val lock = CountingLock()
        val e = engine(online = { online }, lock = lock)
        val id = e.begin("/file")
        await("the wait") { e.get(id)!!.status == DownloadStatus.PENDING && e.get(id)!!.done > 0 }
        await("released") { !lock.held }
        online = true
        e.awaitStatus(id, DownloadStatus.DONE)
        await("released") { !lock.held && lock.released == 2 }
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
