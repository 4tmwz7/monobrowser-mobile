package com.voluene.monobrowser.adblock

import com.voluene.monobrowser.util.writeBytesAtomically
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** What is persisted (`block-stats.json`): counters of the local day [day] ("yyyy-MM-dd") and of all time. */
@Serializable
data class BlockSnapshot(
    val day: String = "",
    val today: Long = 0,
    val total: Long = 0,
    val bytesToday: Long = 0,
    val bytesTotal: Long = 0,
) {
    /** The counters as they stand on [dayKey]: the day's own numbers start again from 0 on another day, the totals stay. */
    fun onDay(dayKey: String): BlockSnapshot = if (day == dayKey) this else copy(day = dayKey, today = 0, bytesToday = 0)

    /** Estimated time saved ([BlockSavings.MS_PER_REQUEST] per blocked request). */
    val timeTodayMs: Long get() = BlockSavings.timeMs(today)
    val timeTotalMs: Long get() = BlockSavings.timeMs(total)
}

/**
 * Estimates of what blocking a request saved. They are rough on purpose (the request never happened, so its real size
 * and time are unknown) and always shown with "≈".
 *
 * Bytes per blocked request, by resource type, in the lower-middle of the typical transfer sizes (HTTP Archive Web
 * Almanac medians for compressed transfers of third-party scripts, images, fonts and stylesheets; ad iframes and
 * creatives are usually heavier, tracking pixels and beacons far lighter). Conservative: a figure that is too low
 * is better than one that flatters the blocker. Media is one segment / preview, not a whole video.
 */
object BlockSavings {
    private const val KB = 1024L

    private val BYTES = mapOf(
        ResourceType.SCRIPT to 28 * KB,
        ResourceType.IMAGE to 35 * KB,
        ResourceType.XHR to 2 * KB, // beacons, pings, small JSON
        ResourceType.SUBDOCUMENT to 30 * KB,
        ResourceType.STYLESHEET to 15 * KB,
        ResourceType.MEDIA to 250 * KB,
        ResourceType.FONT to 25 * KB,
        ResourceType.DOCUMENT to 10 * KB,
        ResourceType.OTHER to 5 * KB,
    )

    /** Time per blocked request: a stand-in for the connection set-up plus the download (the 50 ms rule of thumb of blocker statistics). */
    const val MS_PER_REQUEST = 50L

    fun bytesFor(type: ResourceType): Long = BYTES.getValue(type)

    fun timeMs(blocked: Long): Long = blocked * MS_PER_REQUEST
}

/** Local-calendar-day arithmetic of the counters (pure, time zone passed in). */
object BlockDays {
    fun key(millis: Long, zone: ZoneId): String = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toString()

    /** Start of the local day containing [millis] (what "today" means for the history query too). */
    fun startOfDay(millis: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    /** The first instant of the next local day (a 23 or 25 hour day around a clock change is handled by the zone). */
    fun nextMidnight(millis: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

/**
 * Counts the network requests the ad blocker stopped: today (resets at local midnight) and in total, plus the bytes
 * they would have cost. Only normal tabs are counted (the caller passes none for private ones: nothing from private
 * browsing is persisted). Process-wide ([com.voluene.monobrowser.MonoApp]), not part of backup or sync.
 *
 * Hot path ([record], called from WebView's IO threads for every blocked request): four atomic adds and a flag; the
 * disk is never touched there. Saving is debounced: the first change after a save schedules one on [scope] (a serial
 * lane, so the Exit drain waits for it) after [SAVE_DELAY_MS], and [flush] (Activity stopped / ViewModel cleared)
 * queues a save of unsaved counts at once. The file is read on [scope] too, and merged with whatever was counted before
 * it arrived.
 */
class BlockStats(
    private val file: File,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val today = AtomicLong()
    private val total = AtomicLong()
    private val bytesToday = AtomicLong()
    private val bytesTotal = AtomicLong()
    private val dirty = AtomicBoolean(false)
    private val saveQueued = AtomicBoolean(false)
    @Volatile private var day = ""
    @Volatile private var dayEnd = 0L
    /** Guards rollover, load, reset and [snapshot]; never taken by [record]. */
    private val lock = Any()
    /** [reset] ran: a load that has not merged yet must not bring the old numbers back (guarded by [lock]). */
    private var resetDone = false
    private val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch { load() }
    }

    /** Completes once the saved numbers were merged (or there was nothing / nothing readable to merge). */
    suspend fun awaitLoaded() = loaded.await()

    /**
     * One blocked request of [type] in a normal tab. Lock-free: a clock read, four atomic adds, a flag. A request that
     * races a midnight rollover or a [reset] may land on either side of it (at most a count or two off, and today's and
     * the total's numbers of that one request may disagree by it): not worth a lock on WebView's IO threads.
     */
    fun record(type: ResourceType) {
        if (clock() >= dayEnd) rollover()
        today.incrementAndGet()
        total.incrementAndGet()
        val bytes = BlockSavings.bytesFor(type)
        bytesToday.addAndGet(bytes)
        bytesTotal.addAndGet(bytes)
        dirty.set(true)
        if (saveQueued.compareAndSet(false, true)) {
            scope.launch {
                delay(SAVE_DELAY_MS)
                saveQueued.set(false)
                save()
            }
        }
    }

    /** The counters now (a new day shows 0 for today without waiting for a request); day and counters are read together. */
    fun snapshot(): BlockSnapshot = synchronized(lock) {
        if (clock() >= dayEnd) rollover()
        BlockSnapshot(day, today.get(), total.get(), bytesToday.get(), bytesTotal.get())
    }

    /** Queues a save of counts not on disk yet (never blocks the caller). */
    fun flush() {
        if (dirty.get()) scope.launch { save() }
    }

    /** "Reset statistics": all counters to 0, saved right away on [scope]. */
    fun reset() {
        synchronized(lock) {
            resetDone = true
            today.set(0); total.set(0); bytesToday.set(0); bytesTotal.set(0)
        }
        dirty.set(true)
        scope.launch { save() }
    }

    /**
     * A new local day: today's numbers are zeroed and [day] set first, [dayEnd] published last (it is what [record]
     * checks, so a thread that sees the new end sees the zeroed counters). Only an earlier day makes the file stale.
     */
    private fun rollover() = synchronized(lock) {
        val now = clock()
        if (now < dayEnd) return@synchronized
        val z = zone()
        val hadDay = day.isNotEmpty()
        today.set(0)
        bytesToday.set(0)
        day = BlockDays.key(now, z)
        if (hadDay) dirty.set(true)
        dayEnd = BlockDays.nextMidnight(now, z)
    }

    private fun save() {
        // Not before the saved numbers were merged (a save of the still-empty counters would erase them), not when
        // nothing changed.
        if (!loaded.isCompleted || !dirty.getAndSet(false)) return
        val s = snapshot()
        runCatching { writeBytesAtomically(file, JSON.encodeToString(BlockSnapshot.serializer(), s).toByteArray(), sync = false) }
            .onFailure { dirty.set(true) }
    }

    private fun load() {
        try {
            val stored = runCatching { JSON.decodeFromString(BlockSnapshot.serializer(), file.readText()) }.getOrNull() ?: return
            synchronized(lock) {
                if (clock() >= dayEnd) rollover()
                // Requests counted before the file arrived are kept: the stored numbers are added to them, unless the
                // user reset the statistics meanwhile.
                if (resetDone) return
                val s = stored.onDay(day)
                total.addAndGet(s.total.coerceAtLeast(0))
                bytesTotal.addAndGet(s.bytesTotal.coerceAtLeast(0))
                today.addAndGet(s.today.coerceAtLeast(0))
                bytesToday.addAndGet(s.bytesToday.coerceAtLeast(0))
            }
        } finally {
            loaded.complete(Unit)
        }
    }

    companion object {
        /** At most one save per this long while counts change. */
        const val SAVE_DELAY_MS = 30_000L
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
