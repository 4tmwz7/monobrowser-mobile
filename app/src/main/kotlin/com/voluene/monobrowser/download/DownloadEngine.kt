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
    /** Up to [max] bytes from the start of the file. */
    fun readHead(uri: String, max: Int): ByteArray
    /**
     * The file is complete: everyone may see it, called [name] (with a copy number when that is taken). Returns the name
     * it has now; null when it cannot be shown.
     */
    fun publish(uri: String, name: String, mimeType: String): String?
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
    /** Never saved for a private tab. */
    val referer: String? = null,
    /** The WebView profile of the tab: its cookies go with the requests (they are not stored here). Null for a private tab. */
    val profile: String? = null,
    val private: Boolean = false,
    val uri: String = "",
    val status: DownloadStatus = DownloadStatus.PENDING,
    val done: Long = 0,
    val total: Long = -1,
    val etag: String? = null,
    val modified: String? = null,
    /** The type the file should be: the WebView's word, else the first answer's. */
    val expected: String? = null,
    val nameSource: NameSource = NameSource.URL,
    /** The name has no extension to go by. */
    val uncertain: Boolean = false,
    /** The first answer has been looked at (and [name] settled by it). */
    val resolved: Boolean = true,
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
    private val names: DownloadNames = DownloadNames(),
    /** The cookies of a WebView profile, for a download whose tab cannot be asked any more. */
    private val profileCookies: suspend (profile: String) -> ((url: String) -> String?)? = { null },
    private val transferLock: TransferLock = TransferLock.None,
    private val maxAttempts: Int = MAX_ATTEMPTS,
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

    /** Downloads of private tabs that have a provider in [liveCookies]. */
    private val privateCookies = HashSet<Long>()

    /** How often each download was paused: a resume that was under way then must not undo it. */
    private val pauses = HashMap<Long, Int>()

    /** Guards the transfer lock's count. */
    private val gate = Any()
    private var holders = 0
    private var renewedAt = 0L

    private class Run {
        @Volatile var http: HttpDownload? = null
        @Volatile var stopped = false
        /** Counted in [holders]. */
        var holding = false
        fun stop() {
            stopped = true
            http?.stop()
        }
    }

    private val _finished = MutableSharedFlow<DownloadItem>(extraBufferCapacity = 16)

    /** Downloads that have just ended, done or failed. */
    val finished: SharedFlow<DownloadItem> = _finished.asSharedFlow()

    private fun records(): LinkedHashMap<Long, OwnDownload> = list ?: LinkedHashMap<Long, OwnDownload>().also { map ->
        val text = runCatching { file.readText() }.getOrDefault("")
        runCatching { json.decodeFromString(ListSerializer(OwnDownload.serializer()), text) }.getOrDefault(emptyList())
            .forEach { map[it.id] = it }
        list = map
        // Lists written before had the cookies in them: off the disk right away.
        if ("\"cookie\":" in text) save()
    }

    private fun save() {
        val all = records().values.map { if (it.private) it.copy(referer = null, profile = null) else it }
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

    /**
     * Starts a download; null when no file can be made for it. [mimeType]: what the WebView was told. [profile] and
     * [cookies]: the tab's cookies for an address, asked for as long as the process lives. [onRecord] gets the new id
     * before anything is downloaded.
     */
    fun start(
        url: String, name: DownloadName, mimeType: String?, userAgent: String?, referer: String?, private: Boolean,
        profile: String? = null, cookies: ((String) -> String?)? = null, onRecord: (id: Long) -> Unit = {},
    ): OwnDownload? {
        val type = names.typeFor(name.name, mimeType)
        val uri = files.create(name.name, type) ?: return null
        val record = synchronized(lock) {
            // Never an id used before: lists elsewhere remember them.
            val id = minOf((records().keys.minOrNull() ?: 0L) - 1, -now())
            OwnDownload(
                id, url, name.name, type, userAgent, referer, profile.takeUnless { private }, private, uri,
                expected = DownloadNames.known(mimeType), nameSource = name.source, uncertain = name.uncertain, resolved = false,
            ).also {
                records()[id] = it
                if (cookies != null) {
                    liveCookies[id] = cookies
                    if (private) privateCookies += id
                }
                // The app's own list is shorter: older finished entries are shown nowhere any more.
                records().values.filter { old -> old.status == DownloadStatus.DONE }.sortedByDescending { old -> old.id }.dropLast(MAX_DONE).forEach { old ->
                    records().remove(old.id)
                    jobs.remove(old.id)
                }
                save()
                onRecord(id)
                launch(id)
            }
        }
        onChanged()
        return record
    }

    fun pause(id: Long) {
        synchronized(lock) {
            pauses[id] = (pauses[id] ?: 0) + 1
            val record = records()[id] ?: return
            if (record.status != DownloadStatus.RUNNING && record.status != DownloadStatus.PENDING) return
            active.remove(id)?.let { it.stop(); unhold(it) }
            records()[id] = record.copy(status = DownloadStatus.PAUSED)
            save()
            // Before a resume can get in: on a finished file this would hide it again.
            runCatching { files.keep(record.uri) }
        }
        onChanged()
    }

    /** Goes on with a paused or failed download. */
    fun resume(id: Long) = resume(id, synchronized(lock) { pauses[id] ?: 0 })

    /** [seen]: the pauses counted when this was asked for. */
    private fun resume(id: Long, seen: Int) {
        val record = get(id) ?: return
        if (record.status != DownloadStatus.PAUSED && record.status != DownloadStatus.FAILED) return
        // The partial file may be gone (the system clears old ones, the user cleaned up): from the start again.
        val kept = record.uri.isNotEmpty() && files.exists(record.uri)
        val uri = if (kept) record.uri else files.create(record.name, record.mimeType) ?: return
        val started = synchronized(lock) {
            val current = records()[id]
            // Paused, cancelled or resumed by someone else while the file was looked at.
            if (current == null || (pauses[id] ?: 0) != seen || id in active || current.uri != record.uri ||
                (current.status != DownloadStatus.PAUSED && current.status != DownloadStatus.FAILED)
            ) return@synchronized false
            update(id) {
                if (kept) it.copy(status = DownloadStatus.PENDING)
                else it.copy(status = DownloadStatus.PENDING, uri = uri, done = 0, total = -1, etag = null, modified = null)
            }
            runCatching { files.keep(uri) }
            launch(id)
            true
        }
        if (started) onChanged() else if (!kept) runCatching { files.delete(uri) }
    }

    /** The private session has ended: its cookies are not asked for any more. */
    fun forgetPrivateCookies() {
        synchronized(lock) {
            privateCookies.forEach(liveCookies::remove)
            privateCookies.clear()
        }
    }

    /** Downloads the end of the last process cut off go on. True when there were any. */
    fun resumeInterrupted(): Boolean {
        val cut = synchronized(lock) {
            val ids = records().values.filter { (it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.PENDING) && it.id !in active }.map { it.id }
            ids.forEach { id -> records()[id] = records().getValue(id).copy(status = DownloadStatus.PAUSED) }
            ids.map { it to (pauses[it] ?: 0) }
        }
        cut.forEach { (id, seen) -> resume(id, seen) }
        return cut.isNotEmpty()
    }

    /** Stops it, deletes what came so far and forgets it. */
    fun cancel(id: Long) = drop(id, deleteDone = true)

    /** Leaves the list; a finished file stays, a partial one goes. */
    fun forget(id: Long) = drop(id, deleteDone = false)

    private fun drop(id: Long, deleteDone: Boolean) {
        val record = synchronized(lock) {
            active.remove(id)?.let { it.stop(); unhold(it) }
            liveCookies.remove(id)
            jobs.remove(id)
            records().remove(id)?.also { save() }
        } ?: return
        if (deleteDone || record.status != DownloadStatus.DONE) runCatching { files.delete(record.uri) }
        onChanged()
    }

    /** Under [lock]. */
    private fun launch(id: Long) {
        if (id in active) return
        val run = Run()
        active[id] = run
        val before = jobs[id]
        jobs[id] = scope.launch(Dispatchers.IO) {
            before?.join()
            runToEnd(id, run)
        }
    }

    private fun hold(run: Run) {
        synchronized(gate) {
            if (run.stopped) return
            if (!run.holding) {
                run.holding = true
                holders++
            } else if (now() - renewedAt < RENEW_MS) {
                return
            }
            renewedAt = now()
            transferLock.hold()
        }
    }

    private fun unhold(run: Run) {
        synchronized(gate) {
            if (!run.holding) return
            run.holding = false
            if (--holders == 0) transferLock.release()
        }
    }

    private suspend fun runToEnd(id: Long, run: Run) {
        try {
            val result = try {
                slots.withPermit { follow(id, run) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) { // the file cannot be opened, out of memory...
                DownloadStatus.FAILED
            }
            end(id, run, result)
        } finally {
            unhold(run)
        }
    }

    private fun end(id: Long, run: Run, result: DownloadStatus) {
        // A name still without an extension gets one from what is in the file.
        val whole = get(id)?.takeIf { result == DownloadStatus.DONE && !run.stopped }
        var name = whole?.name.orEmpty()
        var type = whole?.mimeType.orEmpty()
        if (whole != null && names.extensionOf(name) == null) {
            runCatching { FileMagic.extension(files.readHead(whole.uri, FileMagic.HEAD)) }.getOrNull()?.let {
                name = "$name.$it"
                type = names.typeFor(name, null)
            }
        }
        val ended = synchronized(lock) {
            if (run.stopped || active[id] !== run) return // paused or cancelled: that call has said so
            // Published and marked done in one step, so no pause gets in between.
            val published = whole?.let { runCatching { files.publish(it.uri, name, type) }.getOrNull() }
            val status = if (result == DownloadStatus.DONE && published == null) DownloadStatus.FAILED else result
            active.remove(id)
            // Kept after a failure for another try.
            if (status == DownloadStatus.DONE) liveCookies.remove(id)
            update(id) {
                if (published == null) it.copy(status = status) else it.copy(status = status, name = published, mimeType = type, uncertain = false)
            }
        } ?: return
        onChanged()
        if (ended.status != DownloadStatus.PAUSED) _finished.tryEmit(ended.toItem())
    }

    /** What the first answer says about the file: its name and type. */
    private fun settle(record: OwnDownload, head: HttpDownload.Head): OwnDownload {
        val answered = DownloadNames.concrete(head.contentType)
        val expected = record.expected?.takeUnless { it.endsWith("/*") } ?: answered ?: record.expected
        val current = DownloadName(record.name, record.nameSource, record.uncertain)
        val settled = names.settle(current, record.url, head.url, head.disposition, answered ?: record.expected)
        val type = if (settled.name == record.name) record.mimeType else names.typeFor(settled.name, answered ?: record.expected)
        return record.copy(
            name = settled.name, mimeType = type, nameSource = settled.source, uncertain = settled.uncertain, expected = expected,
            resolved = true,
        )
    }

    /** Tries until the file is there, the server says no, or there was no progress for [giveUpMs]. */
    private suspend fun follow(id: Long, run: Run): DownloadStatus {
        var attempt = 0
        var waited = 0L
        provideCookies(id, run)
        while (!run.stopped) {
            val record = update(id) { if (run.stopped) it else it.copy(status = DownloadStatus.RUNNING) } ?: return DownloadStatus.FAILED
            onChanged()
            val http = HttpDownload(record.url, record.userAgent, record.referer) { at -> cookieFor(id, at) }
            run.http = http
            if (run.stopped) break
            val before = record.done
            hold(run)
            val result = files.open(record.uri).use { sink ->
                // Only what is known to be on the disk counts (a crash can leave a longer, half-written file).
                if (sink.size > record.done) sink.truncate(record.done)
                http.run(sink, record.total, HttpResume.Validators(record.etag, record.modified), object : HttpDownload.Listener {
                    override fun onResponse(head: HttpDownload.Head): Boolean {
                        val current = get(id) ?: return true
                        if (HttpResume.isPageInstead(current.expected, current.name, head.status, head.contentType, head.disposition)) return false
                        update(id) { if (it.uri != record.uri || it.resolved) it else settle(it, head) }
                        return true
                    }
                    override fun onStart(total: Long, validators: HttpResume.Validators) {
                        update(id) { if (it.uri != record.uri) it else it.copy(total = total, etag = validators.etag, modified = validators.modified) }
                    }
                    override fun onProgress(done: Long) {
                        hold(run)
                        update(id, save = false) { if (it.uri != record.uri) it else it.copy(done = done) }
                    }
                    override fun onSaved(done: Long) { update(id) { if (it.uri != record.uri) it else it.copy(done = done) } }
                })
            }
            when (result) {
                HttpDownload.Result.Done -> {
                    update(id) { it.copy(total = it.done) }
                    return DownloadStatus.DONE
                }
                HttpDownload.Result.Stopped -> break
                is HttpDownload.Result.Failed -> {
                    if (!result.retry) return DownloadStatus.FAILED
                    if ((get(id) ?: break).done > before) { attempt = 0; waited = 0 }
                    attempt++
                    if (attempt >= maxAttempts && online()) return DownloadStatus.FAILED
                    update(id) { if (run.stopped) it else it.copy(status = DownloadStatus.PENDING) }
                    onChanged()
                    var left = retryDelay(attempt)
                    while (!run.stopped && (left > 0 || !online())) {
                        if (waited >= giveUpMs) return DownloadStatus.PAUSED
                        // Awake for the short wait before another try, not while there is no network.
                        if (online()) hold(run) else unhold(run)
                        val step = left.coerceIn(1L, WAIT_STEP_MS).let { if (left <= 0) WAIT_STEP_MS else it }
                        delay(step)
                        left -= step
                        waited += step
                    }
                }
            }
        }
        return DownloadStatus.PAUSED
    }

    /** After a restart (or for a tab that could not give any): the cookies of the profile the download began in. */
    private suspend fun provideCookies(id: Long, run: Run) {
        val record = synchronized(lock) { records()[id]?.takeIf { !it.private && id !in liveCookies } } ?: return
        val provider = try {
            profileCookies(record.profile ?: DEFAULT_PROFILE)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return
        synchronized(lock) { if (active[id] === run) liveCookies[id] = provider }
    }

    private fun cookieFor(id: Long, url: String): String? {
        val provider = synchronized(lock) { liveCookies[id] } ?: return null
        return runCatching { provider(url) }.getOrNull()
    }

    companion object {
        const val PARALLEL = 3
        /** The name of the WebView's default profile. */
        const val DEFAULT_PROFILE = "Default"
        private const val RENEW_MS = 60_000L
        private const val MAX_DONE = 300
        private const val MAX_ATTEMPTS = 8
        private const val WAIT_STEP_MS = 1_000L
    }
}
