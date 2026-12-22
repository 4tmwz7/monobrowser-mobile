package com.voluene.monobrowser.adblock

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Snapshot for the settings screen. */
enum class ListsState { IDLE, LOADING, READY, ERROR, WAITING_NETWORK, WAITING_WIFI }

data class ListsStatus(
    val state: ListsState = ListsState.IDLE,
    /** Epoch ms of the last complete engine build (0 = never). */
    val lastUpdateMs: Long = 0,
    val listsOnDisk: Int = 0,
    val listsTotal: Int = 0,
    val error: String? = null,
    val failures: Int = 0,
    /** Custom list URLs whose last download failed (shown next to the list in the settings). */
    val customFailed: Set<String> = emptySet(),
) {
    val updating: Boolean get() = state == ListsState.LOADING
}

/**
 * Keeps the filter engine up to date, off the main thread:
 *  1. loads the serialized engine cache (fast, no list parsing),
 *  2. downloads the lists when there is no cache or it is older than [RefreshPolicy.REFRESH_INTERVAL_MS],
 *  3. rebuilds the engine, writes the cache and publishes it through [onEngine].
 * Until the first engine is published the app runs with a no-op blocker (non-blocking start).
 *
 * Network robustness (first launches used to fail while the radio/Wi-Fi was not ready yet):
 *  - no download is attempted without an internet-capable network; the manager waits for a connectivity
 *    callback ([NetworkGate.watch]) and re-checks every minute as a fallback,
 *  - failed rounds retry with exponential backoff ([RetryBackoff]) and only fetch the lists that are missing,
 *  - short timeouts, bounded round duration, every list logs its outcome (tag [NativeAdblock.TAG]),
 *  - "Wi-Fi only" refuses metered connections ([wifiOnly]); an explicit [updateNow] ignores that switch.
 *
 * Files under [dir]: `lists/<id>.txt` (raw lists, custom ones `custom-<hash>.txt`), `user-rules.txt` (the user's own
 * rules) and `engine-v<N>[-<set>].bin` (serialized engine, its mtime is the "last built" timestamp, like on desktop;
 * `<set>` = hash of the custom lists and rules, see [FilterLists.setKey]). Custom lists follow the same download,
 * backoff and Wi-Fi-only rules, except that a failing custom list is not retried with the backoff (only on the next
 * full round, "Update now" or a change of the set) and never keeps the cache from being written.
 */
internal class FilterListManager(
    private val dir: File,
    private val builtIn: List<FilterList> = FilterLists.ALL,
    customUrls: List<String> = emptyList(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val gate: NetworkGate,
    private val onEngine: (NativeEngine) -> Unit,
) {
    @Volatile var state: ListsState = ListsState.IDLE
        private set

    @Volatile var lastError: String? = null
        private set

    /** Refuse metered networks for automatic updates (set from the settings). */
    @Volatile var wifiOnly: Boolean = false

    /** Built-in lists plus the user's own ([FilterLists.custom]); replaced on the list thread only. */
    @Volatile private var lists: List<FilterList> = builtIn + FilterLists.custom(customUrls)

    /** Custom lists whose download failed: retried on a full round, [updateNow] or a change of the set (not with backoff). */
    private val customFailed = LinkedHashSet<String>()

    /** The set of lists or the user rules changed: rebuild the engine from what is on disk (list thread). */
    private var rebuildNext = false

    /** Called once the engine reflects the set and the user rules on disk (list thread), see [afterRebuild]. */
    private val rebuildWaiters = ArrayList<() -> Unit>()

    /** Hash of the custom list ids and the user rules: part of the cache file name (list thread). */
    private var setKey: String? = null

    private val _status = MutableStateFlow(ListsStatus(listsTotal = lists.size))
    val status: StateFlow<ListsStatus> = _status.asStateFlow()

    @Volatile private var hasEngine = false
    private var cacheLoaded = false
    private var failures = 0
    private var lastRoundStart = 0L
    /** Lists that still have to be (re)downloaded after a partially failed round. */
    private val pending = LinkedHashSet<String>()
    private var nextRun: ScheduledFuture<*>? = null
    private var stopWatching: (() -> Unit)? = null
    private val started = AtomicBoolean(false)
    private val queued = AtomicBoolean(false)
    @Volatile private var forceNext = false

    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        // Starts at NORM_PRIORITY so cold-start library load + cache deserialize finish quickly;
        // lowered to MIN_PRIORITY once the cached engine is live before any network/rebuild work.
        Thread(r, "adblock-lists").apply { isDaemon = true; priority = Thread.NORM_PRIORITY }
    }
    /** Without custom lists and rules the name stays `engine-v<N>.bin` (the cache of earlier versions stays valid). */
    private val cacheFile get() = cacheFileFor(key())

    private fun cacheFileFor(key: String) =
        File(dir, if (key == "base") "engine-v${FilterLists.SET_VERSION}.bin" else "engine-v${FilterLists.SET_VERSION}-$key.bin")
    private val listsDir get() = File(dir, "lists")

    /** The user's own rules (Settings → Ad blocking → My rules), compiled together with the lists. */
    val userRulesFile get() = File(dir, USER_RULES_FILE)

    private fun key(): String = setKey ?: FilterLists.setKey(lists, userRulesFile.takeIf { it.isFile }?.readText().orEmpty()).also { setKey = it }

    private fun isCustom(list: FilterList) = list.id.startsWith(FilterLists.CUSTOM_PREFIX)

    /** Files the engine is built from: every list on disk plus the user rules. */
    private fun engineFiles(): List<File> =
        lists.map { File(listsDir, "${it.id}.txt") }.filter { it.isFile && it.length() > 0 } +
            listOfNotNull(userRulesFile.takeIf { it.isFile && it.length() > 0 })

    /** All built-in lists are on disk (custom ones are optional: a broken URL never blocks the cache or causes retries). */
    private fun builtInComplete(): Boolean = builtIn.all { File(listsDir, "${it.id}.txt").let { f -> f.isFile && f.length() > 0 } }

    /** Settings changed the custom lists: new ones are downloaded, removed ones deleted, then the engine is rebuilt. */
    fun setCustomLists(urls: List<String>) {
        scheduler.execute {
            val next = builtIn + FilterLists.custom(urls)
            if (next == lists) return@execute
            val removed = lists.filter { isCustom(it) && it !in next }
            lists = next
            removed.forEach {
                File(listsDir, "${it.id}.txt").delete()
                File(listsDir, "${it.id}.txt.tmp").delete()
                File(listsDir, "${it.id}.meta").delete()
            }
            customFailed.clear() // a change of the set retries the broken ones too
            next.filter { isCustom(it) && !File(listsDir, "${it.id}.txt").isFile }.forEach { pending.add(it.id) }
            changedSet()
        }
    }

    /** The user rules file was rewritten (see [userRulesFile]): rebuild the engine. */
    fun userRulesChanged() = scheduler.execute { changedSet() }

    /**
     * [done] runs (on the list thread) once the engine includes what [userRulesChanged] was last told about, at once
     * when nothing waits to be built or there is no engine to build.
     */
    fun afterRebuild(done: () -> Unit) = scheduler.execute {
        rebuildWaiters.add(done)
        if (rebuildNext) requestRun(force = false) else notifyRebuilt()
    }

    private fun notifyRebuilt() {
        val waiting = rebuildWaiters.toList()
        rebuildWaiters.clear()
        waiting.forEach { runCatching(it) }
    }

    private fun changedSet() {
        val old = cacheFile
        setKey = null
        if (old.name != cacheFile.name) old.delete()
        rebuildNext = true
        publishStatus()
        requestRun(force = false)
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        // Loading the native library (a few MB, plus Rust init) happens here on the list thread, not on the main
        // thread at app start. Until an engine exists every request is allowed (RustAdBlocker.shouldBlock).
        scheduler.execute {
            if (!NativeAdblock.available) {
                nativeMissing()
                return@execute
            }
            Log.i(NativeAdblock.TAG, "native engine loaded, starting list manager")
            stopWatching = gate.watch { onConnectivityChanged() }
            requestRun(force = false)
        }
    }

    /** User pressed "update now": runs a full round as soon as possible (ignores staleness and Wi-Fi-only). */
    fun updateNow() {
        if (state == ListsState.LOADING) return
        requestRun(force = true)
    }

    /** The Wi-Fi-only switch changed: re-evaluate waiting state. */
    fun settingsChanged() = requestRun(force = false)

    private fun onConnectivityChanged() {
        val waiting = state == ListsState.WAITING_NETWORK || state == ListsState.WAITING_WIFI || state == ListsState.ERROR || failures > 0
        if (!waiting || state == ListsState.LOADING) return
        if (clock() - lastRoundStart < RetryBackoff.MIN_CALLBACK_GAP_MS) return
        Log.i(NativeAdblock.TAG, "connectivity changed while waiting (state=$state), retrying now")
        requestRun(force = false)
    }

    /**
     * No native engine on this device (library missing or failed to load): nothing to download or build, no retries.
     * The status says so for good; every entry point ([updateNow], [settingsChanged], connectivity) ends here.
     */
    private fun nativeMissing() {
        nextRun?.cancel(false)
        nextRun = null
        state = ListsState.ERROR
        lastError = NATIVE_MISSING
        publishStatus()
        notifyRebuilt()
    }

    private fun requestRun(force: Boolean) {
        // Known to be missing (never blocks: the library itself is only loaded on the list thread).
        if (NativeAdblock.failed) {
            if (state != ListsState.ERROR || lastError != NATIVE_MISSING) scheduler.execute { nativeMissing() }
            return
        }
        if (force) forceNext = true
        if (!queued.compareAndSet(false, true)) return
        scheduler.execute { runRound() }
    }

    private fun scheduleNext(delayMs: Long) {
        nextRun?.cancel(false)
        Log.d(NativeAdblock.TAG, "next list check in ${delayMs / 1000} s")
        nextRun = scheduler.schedule({ requestRun(force = false) }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun lastBuilt(): Long = cacheFile.lastModified()

    private fun runRound() {
        queued.set(false)
        val force = forceNext
        forceNext = false
        // Loads the library on first use (this thread); without it a round would download every list for nothing and
        // then fail in the JNI call, again and again with the backoff.
        if (!NativeAdblock.available) return nativeMissing()
        try {
            if (!cacheLoaded) {
                cacheLoaded = true
                loadCache()
                runCatching { Thread.currentThread().priority = Thread.MIN_PRIORITY }
            }
            // Only lists were removed or the user rules changed: no download needed. Lists still waiting for a download
            // bring their own rebuild, unless somebody waits for this one (it may be a long wait, or no network).
            if (rebuildNext && (pending.isEmpty() || rebuildWaiters.isNotEmpty())) {
                rebuildNext = false
                rebuildFromDisk()
            }
            if (!rebuildNext) notifyRebuilt()
            val aged = RefreshPolicy.isStale(lastBuilt(), clock())
            val wantFull = force || (pending.isEmpty() && (aged || !hasEngine))
            if (!wantFull && pending.isEmpty()) {
                state = if (hasEngine) ListsState.READY else ListsState.ERROR
                publishStatus()
                scheduleNext(RefreshPolicy.nextDelayMs(lastBuilt(), clock(), false))
                return
            }
            val net = gate.status(wifiOnly && !force)
            if (net != NetStatus.OK) {
                state = if (net == NetStatus.WIFI_REQUIRED) ListsState.WAITING_WIFI else ListsState.WAITING_NETWORK
                Log.i(NativeAdblock.TAG, "list update postponed: $net")
                publishStatus()
                scheduleNext(RetryBackoff.NETWORK_RECHECK_MS)
                return
            }
            lastRoundStart = clock()
            val ok = refresh(fullRound = wantFull)
            if (ok) {
                failures = 0
                scheduleNext(RefreshPolicy.nextDelayMs(lastBuilt(), clock(), false))
            } else {
                failures++
                val delay = RetryBackoff.delayMs(failures)
                Log.w(NativeAdblock.TAG, "list update incomplete (failure #$failures): $lastError")
                scheduleNext(delay)
            }
        } catch (t: Throwable) {
            Log.e(NativeAdblock.TAG, "list refresh crashed", t)
            lastError = t.message ?: t.javaClass.simpleName
            failures++
            scheduleNext(RetryBackoff.delayMs(failures))
        } finally {
            if (state == ListsState.LOADING) state = if (hasEngine) ListsState.READY else ListsState.ERROR
            publishStatus()
            notifyRebuilt() // also after a crashed round: nobody waits for ever
        }
    }

    private fun loadCache() {
        val f = cacheFile
        // Caches from older SET_VERSIONs are never read again.
        dir.listFiles { x -> x.name.startsWith("engine-v") && x.name.endsWith(".bin") && x.name != f.name }?.forEach { it.delete() }
        if (!f.exists()) return buildFromDisk()
        state = ListsState.LOADING
        publishStatus()
        val t0 = clock()
        val engine = NativeEngine.load(f.absolutePath)
        if (engine == null) {
            Log.w(NativeAdblock.TAG, "cache unreadable, will rebuild")
            f.delete()
            return buildFromDisk()
        }
        publish(engine)
        Log.i(NativeAdblock.TAG, "engine loaded from cache in ${clock() - t0} ms")
    }

    /**
     * No usable cache (first start of a new SET_VERSION, or a broken file): block right away with the lists already on
     * disk instead of waiting for the network. Not saved as the cache, so the lists still count as stale and the next
     * round downloads them and writes a fresh cache.
     */
    private fun rebuildFromDisk() {
        val files = engineFiles()
        if (files.isEmpty()) return
        state = ListsState.LOADING
        publishStatus()
        val engine = NativeEngine.fromFiles(files.map { it.absolutePath }) ?: return
        // Publish first so the previous native engine is freed before serializing the new cache (~3x -> ~2x peak RSS).
        publish(engine)
        // Saved only with every built-in list present, so a partial set still counts as stale.
        if (builtInComplete()) {
            if (!engine.save(cacheFile.absolutePath)) Log.w(NativeAdblock.TAG, "cache save failed")
        }
        Log.i(NativeAdblock.TAG, "engine rebuilt from ${files.size} files (set changed)")
    }

    private fun buildFromDisk() {
        val files = engineFiles()
        if (files.isEmpty()) return
        state = ListsState.LOADING
        publishStatus()
        val t0 = clock()
        val engine = NativeEngine.fromFiles(files.map { it.absolutePath }) ?: return
        publish(engine)
        Log.i(NativeAdblock.TAG, "engine built from ${files.size} lists on disk in ${clock() - t0} ms")
    }

    /** Downloads lists and rebuilds the engine. Returns true when every list is present and the engine is fresh. */
    private fun refresh(fullRound: Boolean): Boolean {
        state = ListsState.LOADING
        lastError = null
        publishStatus()
        val toFetch = if (fullRound) lists else lists.filter { it.id in pending }
        if (fullRound) customFailed.clear()
        Log.i(NativeAdblock.TAG, "refreshing ${toFetch.size}/${lists.size} lists (full=$fullRound, failures so far=$failures)")
        listsDir.mkdirs()
        val t0 = clock()
        val pool = Executors.newFixedThreadPool(6)
        val results = try {
            val futures = pool.invokeAll(
                toFetch.map { list -> Callable { download(list, File(listsDir, "${list.id}.txt")) } },
                ROUND_TIMEOUT_S, TimeUnit.SECONDS,
            )
            futures.map { f -> runCatching { f.get() }.getOrDefault(DownloadResult.FAILED) }
        } finally {
            pool.shutdownNow()
        }
        val failedIds = toFetch.filterIndexed { i, _ -> results[i] == DownloadResult.FAILED }.map { it.id }
        val changed = results.count { it == DownloadResult.UPDATED }
        val succeeded = results.count { it != DownloadResult.FAILED }
        pending.clear()
        // A custom list that fails is not retried with the backoff (a wrong URL would retry for ever).
        failedIds.forEach { id -> if (id.startsWith(FilterLists.CUSTOM_PREFIX)) customFailed.add(id) else pending.add(id) }
        val needRebuild = rebuildNext || changed > 0 || !hasEngine || !cacheFile.isFile
        // Until an engine is built from the new files: they come back as "not modified" in the next round.
        rebuildNext = needRebuild
        val files = engineFiles()
        Log.i(NativeAdblock.TAG, "lists: ok $succeeded/${toFetch.size} (changed=$changed) in ${clock() - t0} ms, failed=$failedIds, on disk ${files.size}")
        if (succeeded == 0 && toFetch.isNotEmpty() && (hasEngine || files.isEmpty())) {
            lastError = if (files.isEmpty()) "no lists available (network?)" else "offline"
            state = if (hasEngine) ListsState.READY else ListsState.ERROR
            return false
        }
        if (files.isEmpty()) {
            lastError = "no lists available"
            state = if (hasEngine) ListsState.READY else ListsState.ERROR
            return false
        }
        if (needRebuild) {
            val b0 = clock()
            val engine = NativeEngine.fromFiles(files.map { it.absolutePath })
            if (engine == null) {
                lastError = "engine build failed"
                return false
            }
            Log.i(NativeAdblock.TAG, "engine built from ${files.size} lists in ${clock() - b0} ms")
            // Publish first to release the previous native engine before allocating the serialization buffer.
            publish(engine)
            rebuildNext = false
            if (pending.isEmpty() && builtInComplete()) {
                if (!engine.save(cacheFile.absolutePath)) Log.w(NativeAdblock.TAG, "cache save failed")
            }
        } else if (pending.isEmpty() && builtInComplete()) {
            // All lists returned 304 Not Modified: refresh the cache timestamp so the next check waits the full interval.
            cacheFile.setLastModified(clock())
        }
        val complete = pending.isEmpty() && builtInComplete()
        if (!complete) lastError = "missing lists: ${pending.joinToString()}"
        else if (customFailed.isNotEmpty()) lastError = "custom lists failed: ${customFailed.size}"
        return complete
    }

    private fun publish(engine: NativeEngine) {
        onEngine(engine)
        hasEngine = true
        state = ListsState.READY
    }

    private fun publishStatus() {
        val current = lists
        val onDisk = current.count { File(listsDir, "${it.id}.txt").let { f -> f.isFile && f.length() > 0 } }
        val failedUrls = current.filter { it.id in customFailed }.map { it.url }.toSet()
        _status.value = ListsStatus(state, lastBuilt(), onDisk, current.size, lastError, failures, failedUrls)
    }

    private enum class DownloadResult { UPDATED, UNCHANGED, FAILED }

    private fun readValidators(metaFile: File): Pair<String?, String?> {
        if (!metaFile.isFile) return null to null
        val lines = runCatching { metaFile.readLines() }.getOrNull() ?: return null to null
        val etag = lines.getOrNull(0)?.takeIf { it.isNotBlank() }
        val lastMod = lines.getOrNull(1)?.takeIf { it.isNotBlank() }
        return etag to lastMod
    }

    private fun writeValidators(metaFile: File, etag: String?, lastMod: String?) {
        if (etag.isNullOrBlank() && lastMod.isNullOrBlank()) {
            metaFile.delete()
            return
        }
        runCatching { metaFile.writeText("${etag.orEmpty()}\n${lastMod.orEmpty()}") }
    }

    private fun download(list: FilterList, target: File): DownloadResult {
        val metaFile = File(target.parentFile, "${list.id}.meta")
        val hasLocal = target.isFile && target.length() > 0
        val (etag, lastMod) = if (hasLocal) readValidators(metaFile) else (null to null)
        repeat(MAX_ATTEMPTS) { attempt ->
            val t0 = clock()
            try {
                val conn = gate.open(list.url).apply {
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", "MonoBrowserMobile-adblock")
                    if (!etag.isNullOrBlank()) setRequestProperty("If-None-Match", etag)
                    if (!lastMod.isNullOrBlank()) setRequestProperty("If-Modified-Since", lastMod)
                }
                try {
                    val code = conn.responseCode
                    if (code == 304 && hasLocal) {
                        Log.d(NativeAdblock.TAG, "list ${list.id} unchanged (304) in ${clock() - t0} ms")
                        return DownloadResult.UNCHANGED
                    }
                    if (code != 200) throw IOException("HTTP $code")
                    val tmp = File(target.parentFile, target.name + ".tmp")
                    try {
                        conn.inputStream.use { input -> tmp.outputStream().use { copyCapped(input, it) } }
                        // Reject empty bodies and HTML error pages.
                        val head = tmp.inputStream().use { s -> ByteArray(16).let { b -> String(b, 0, s.read(b).coerceAtLeast(0)) } }
                        if (tmp.length() == 0L || head.trimStart().startsWith("<")) throw IOException("bad body")
                        if (!tmp.renameTo(target)) tmp.copyTo(target, overwrite = true)
                    } finally {
                        // A failed (too large, cut off, bad) download leaves nothing behind; after a rename it is gone already.
                        tmp.delete()
                    }
                    writeValidators(metaFile, conn.getHeaderField("ETag"), conn.getHeaderField("Last-Modified"))
                    Log.d(NativeAdblock.TAG, "list ${list.id} ok: ${target.length()} bytes in ${clock() - t0} ms")
                    return DownloadResult.UPDATED
                } finally {
                    conn.disconnect()
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return DownloadResult.FAILED
            } catch (e: Exception) {
                Log.w(NativeAdblock.TAG, "list ${list.id} failed (attempt ${attempt + 1}/$MAX_ATTEMPTS, ${clock() - t0} ms): $e")
                if (Thread.currentThread().isInterrupted) return DownloadResult.FAILED
                if (attempt < MAX_ATTEMPTS - 1) {
                    try { Thread.sleep(1_000L * (attempt + 1)) } catch (_: InterruptedException) { return DownloadResult.FAILED }
                }
            }
        }
        return DownloadResult.FAILED
    }

    /** Copies at most [MAX_LIST_BYTES] (a custom URL pointing at something huge must not fill the storage). */
    private fun copyCapped(input: java.io.InputStream, output: java.io.OutputStream) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return
            total += n
            if (total > MAX_LIST_BYTES) throw IOException("list larger than ${MAX_LIST_BYTES / 1_000_000} MB")
            output.write(buffer, 0, n)
        }
    }

    companion object {
        const val USER_RULES_FILE = "user-rules.txt"
        /** User rules are typed by hand; this is plenty and keeps the engine build fast. */
        const val MAX_USER_RULES_CHARS = 200_000
        private const val MAX_LIST_BYTES = 30_000_000L
        private const val MAX_ATTEMPTS = 3
        private const val NATIVE_MISSING = "native library missing"
        /** A whole round never blocks longer than this (the old code could hang ~100 s without any log line). */
        private const val ROUND_TIMEOUT_S = 120L
    }
}
