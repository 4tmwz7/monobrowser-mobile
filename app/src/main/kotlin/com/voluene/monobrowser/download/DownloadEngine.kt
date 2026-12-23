package com.voluene.monobrowser.download

import com.voluene.monobrowser.util.writeTextAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Where the engine's files are (MediaStore in the app, a folder in tests). Blocking. */
interface DownloadFiles {
    /** A new, still hidden file; null when it cannot be made. */
    fun create(name: String, mimeType: String): String?
    fun open(uri: String): DownloadSink
    /** The file is complete: everyone may see it. Returns the name it has now. */
    fun publish(uri: String): String?
    /** A partial file is kept for longer (the system drops hidden files after a week). */
    fun keep(uri: String)
    fun delete(uri: String)
    fun exists(uri: String): Boolean
}

/** A download the app does itself. */
@Serializable
data class OwnDownload(
    /** Below zero: ids of the system's DownloadManager are above. */
    val id: Long,
    val url: String,
    val name: String,
    val mimeType: String,
    val userAgent: String? = null,
    val referer: String? = null,
    /** The page's cookies for [url]; dropped with the end of the download and never saved for a private tab. */
    val cookie: String? = null,
    val private: Boolean = false,
    val uri: String = "",
    val status: DownloadStatus = DownloadStatus.PENDING,
    val done: Long = 0,
    val total: Long = -1,
    val etag: String? = null,
    val modified: String? = null,
)

/**
 * Downloads the app does itself, because the system's DownloadManager cannot pause one: at most [PARALLEL] at a time, each
 * can be paused and resumed (also after the app was closed), and a broken connection is picked up again where it ended.
 * The list is `downloads-own.json`; the bytes go straight into the final, still hidden file. One per process, thread-safe;
 * calls may read or write a small file, so not for the main thread where it can be helped.
 */
class DownloadEngine(
    private val file: File,
    private val files: DownloadFiles,
    private val scope: CoroutineScope,
    private val online: () -> Boolean = { true },
    /** A download started, stopped or changed its status. */
    private val onChanged: () -> Unit = {},
    /** Longest wait for the network before a download is paused. */
    private val giveUpMs: Long = 15 * 60_000L,
    private val retryDelay: (attempt: Int) -> Long = HttpResume::backoff,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }
    private val slots = Semaphore(PARALLEL)

    /** Newest state of every download; null until first used. */
    private var list: LinkedHashMap<Long, OwnDownload>? = null

    /** Downloads with a running coroutine. */
    private val active = HashMap<Long, Run>()

    /** The last coroutine of a download: the next one waits for it, so two never write to one file. */
    private val jobs = HashMap<Long, kotlinx.coroutines.Job>()

    /** Cookies asked for freshly (a tab's profile), for as long as the process lives. */
    private val liveCookies = HashMap<Long, (String) -> String?>()

    private class Run {
        @Volatile var http: HttpDownload? = null
        @Volatile var stopped = false
        fun stop() {
            stopped = true
            http?.stop()
        }
    }

    private val _finished = MutableSharedFlow<DownloadItem>(extraBufferCapacity = 16)

    /** Downloads that have just ended, done or failed. */
    val finished: SharedFlow<DownloadItem> = _finished.asSharedFlow()

    private fun records(): LinkedHashMap<Long, OwnDownload> = list ?: LinkedHashMap<Long, OwnDownload>().also { map ->
        runCatching { json.decodeFromString(ListSerializer(OwnDownload.serializer()), file.readText()) }.getOrDefault(emptyList())
            .forEach { map[it.id] = it }
        list = map
    }

    private fun save() {
        val all = records().values.map { if (it.private) it.copy(cookie = null) else it }
        runCatching { writeTextAtomically(file, json.encodeToString(ListSerializer(OwnDownload.serializer()), all)) }
    }

    /** [transform] of a download still in the list; saved unless only the byte count moved. */
    private fun update(id: Long, save: Boolean = true, transform: (OwnDownload) -> OwnDownload): OwnDownload? = synchronized(lock) {
        val next = transform(records()[id] ?: return null)
        records()[id] = next
        if (save) save()
        next
    }

    fun get(id: Long): OwnDownload? = synchronized(lock) { records()[id] }

    /** Something is being downloaded (or waits for its turn or the network). */
    val busy: Boolean get() = synchronized(lock) { active.isNotEmpty() }

    fun fileExists(id: Long): Boolean = get(id)?.uri?.let { it.isNotEmpty() && files.exists(it) } == true

    fun item(id: Long): DownloadItem? = get(id)?.toItem()

    private fun OwnDownload.toItem() = DownloadItem(id, name, status, done, total, mimeType)

    /** Starts a download; null when no file can be made for it. [cookies]: the tab's cookies for an address, asked for as long as the process lives. */
    fun start(
        url: String, name: String, mimeType: String, userAgent: String?, referer: String?, cookie: String?, private: Boolean,
        cookies: ((String) -> String?)? = null,
    ): OwnDownload? {
        val uri = files.create(name, mimeType) ?: return null
        val record = synchronized(lock) {
            // Never an id used before: lists elsewhere remember them.
            val id = minOf((records().keys.minOrNull() ?: 0L) - 1, -now())
            OwnDownload(id, url, name, mimeType, userAgent, referer, cookie, private, uri).also {
                records()[id] = it
                if (cookies != null) liveCookies[id] = cookies
                // The app's own list is shorter: older finished entries are shown nowhere any more.
                records().values.filter { old -> old.status == DownloadStatus.DONE }.sortedByDescending { old -> old.id }.dropLast(MAX_DONE).forEach { old ->
                    records().remove(old.id)
                    jobs.remove(old.id)
                }
                save()
            }
        }
        launch(record.id)
        return record
    }

    fun pause(id: Long) {
        synchronized(lock) {
            val record = records()[id] ?: return
            if (record.status != DownloadStatus.RUNNING && record.status != DownloadStatus.PENDING) return
            active.remove(id)?.stop()
            records()[id] = record.copy(status = DownloadStatus.PAUSED)
            save()
        }
        get(id)?.let { runCatching { files.keep(it.uri) } }
        onChanged()
    }

    /** Goes on with a paused or failed download. */
    fun resume(id: Long) {
        val record = get(id) ?: return
        if (record.status != DownloadStatus.PAUSED && record.status != DownloadStatus.FAILED) return
        // The partial file may be gone (the system clears old ones, the user cleaned up): from the start again.
        val uri = if (record.uri.isNotEmpty() && files.exists(record.uri)) record.uri else files.create(record.name, record.mimeType) ?: return
        synchronized(lock) {
            if (id in active) return
            update(id) {
                if (uri == it.uri) it.copy(status = DownloadStatus.PENDING)
                else it.copy(status = DownloadStatus.PENDING, uri = uri, done = 0, total = -1, etag = null, modified = null)
            } ?: return
        }
        runCatching { files.keep(uri) }
        launch(id)
    }

    /** Downloads the end of the last process cut off go on. True when there were any. */
    fun resumeInterrupted(): Boolean {
        val cut = synchronized(lock) {
            val ids = records().values.filter { (it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.PENDING) && it.id !in active }.map { it.id }
            ids.forEach { id -> records()[id] = records().getValue(id).copy(status = DownloadStatus.PAUSED) }
            ids
        }
        cut.forEach(::resume)
        return cut.isNotEmpty()
    }

    /** Stops it, deletes what came so far and forgets it. */
    fun cancel(id: Long) = drop(id, deleteDone = true)

    /** Leaves the list; a finished file stays, a partial one goes. */
    fun forget(id: Long) = drop(id, deleteDone = false)

    private fun drop(id: Long, deleteDone: Boolean) {
        val record = synchronized(lock) {
            active.remove(id)?.stop()
            liveCookies.remove(id)
            jobs.remove(id)
            records().remove(id)?.also { save() }
        } ?: return
        if (deleteDone || record.status != DownloadStatus.DONE) runCatching { files.delete(record.uri) }
        onChanged()
    }

    private fun launch(id: Long) {
        val run = Run()
        synchronized(lock) {
            if (id in active) return
            active[id] = run
            val before = jobs[id]
            jobs[id] = scope.launch(Dispatchers.IO) {
                before?.join()
                runToEnd(id, run)
            }
        }
        onChanged()
    }

    private suspend fun runToEnd(id: Long, run: Run) {
        val result = try {
            slots.withPermit { follow(id, run) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) { // the file cannot be opened, out of memory...
            DownloadStatus.FAILED
        }
        val ended = synchronized(lock) {
            if (run.stopped || active[id] !== run) return // paused or cancelled: that call has said so
            active.remove(id)
            if (result != DownloadStatus.PAUSED) liveCookies.remove(id)
            update(id) { it.copy(status = result, cookie = if (result == DownloadStatus.DONE) null else it.cookie) }
        } ?: return
        onChanged()
        if (result != DownloadStatus.PAUSED) _finished.tryEmit(ended.toItem())
    }

    /** Tries until the file is there, the server says no, or there was no progress for [giveUpMs]. */
    private suspend fun follow(id: Long, run: Run): DownloadStatus {
        var attempt = 0
        var waited = 0L
        while (!run.stopped) {
            val record = update(id) { if (run.stopped) it else it.copy(status = DownloadStatus.RUNNING) } ?: return DownloadStatus.FAILED
            onChanged()
            val live = synchronized(lock) { liveCookies[id] }
            val http = HttpDownload(record.url, record.userAgent, record.referer) { at -> cookieFor(record, live, at) }
            run.http = http
            if (run.stopped) break
            val before = record.done
            val result = files.open(record.uri).use { sink ->
                // Only what is known to be on the disk counts (a crash can leave a longer, half-written file).
                if (sink.size > record.done) sink.truncate(record.done)
                http.run(sink, record.total, HttpResume.Validators(record.etag, record.modified), object : HttpDownload.Listener {
                    override fun onStart(total: Long, validators: HttpResume.Validators) {
                        update(id) { if (it.uri != record.uri) it else it.copy(total = total, etag = validators.etag, modified = validators.modified) }
                    }
                    override fun onProgress(done: Long) { update(id, save = false) { if (it.uri != record.uri) it else it.copy(done = done) } }
                    override fun onSaved(done: Long) { update(id) { if (it.uri != record.uri) it else it.copy(done = done) } }
                })
            }
            when (result) {
                HttpDownload.Result.Done -> {
                    val name = files.publish(record.uri) ?: return DownloadStatus.FAILED
                    update(id) { it.copy(name = name, total = it.done) }
                    return DownloadStatus.DONE
                }
                HttpDownload.Result.Stopped -> break
                is HttpDownload.Result.Failed -> {
                    if (!result.retry) return DownloadStatus.FAILED
                    if ((get(id) ?: break).done > before) { attempt = 0; waited = 0 }
                    attempt++
                    update(id) { if (run.stopped) it else it.copy(status = DownloadStatus.PENDING) }
                    onChanged()
                    var left = retryDelay(attempt)
                    while (!run.stopped && (left > 0 || !online())) {
                        if (waited >= giveUpMs) return DownloadStatus.PAUSED
                        val step = left.coerceIn(1L, WAIT_STEP_MS).let { if (left <= 0) WAIT_STEP_MS else it }
                        delay(step)
                        left -= step
                        waited += step
                    }
                    if (attempt >= MAX_ATTEMPTS && online()) return DownloadStatus.FAILED
                }
            }
        }
        return DownloadStatus.PAUSED
    }

    /** The tab's own cookies while it can be asked; else those the download began with, for the same site only. */
    private fun cookieFor(record: OwnDownload, live: ((String) -> String?)?, url: String): String? {
        if (live != null) return runCatching { live(url) }.getOrNull()
        val from = com.voluene.monobrowser.browser.SiteKey.ofUrl(record.url) ?: return null
        val same = com.voluene.monobrowser.browser.SiteKey.ofUrl(url) == from
        // Never from https to a plain connection.
        val downgrade = record.url.startsWith("https:", ignoreCase = true) && !url.startsWith("https:", ignoreCase = true)
        return record.cookie.takeIf { same && !downgrade }
    }

    companion object {
        const val PARALLEL = 3
        private const val MAX_DONE = 300
        private const val MAX_ATTEMPTS = 8
        private const val WAIT_STEP_MS = 1_000L
    }
}
