package com.voluene.monobrowser.cost

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.exp
import kotlin.math.max

/**
 * One report of one document (the page or a frame of it) from [CostScript]: cumulative counters since the document
 * began, so the receiver works out the change itself and a lost report loses nothing.
 */
@Serializable
data class PageReport(
    @SerialName("d") val doc: String = "",
    /** performance.now() of the document, ms. */
    @SerialName("t") val uptimeMs: Long = 0,
    @SerialName("top") val top: Int = 0,
    /** location.hostname of the document. */
    @SerialName("h") val host: String = "",
    @SerialName("hid") val hidden: Int = 0,
    /** The document is going away (pagehide). */
    @SerialName("end") val end: Int = 0,
    @SerialName("k") val knownBytes: Long = 0,
    @SerialName("e") val estBytes: Long = 0,
    @SerialName("n") val requests: Long = 0,
    @SerialName("lt") val longTaskMs: Long = 0,
    @SerialName("lo") val loafMs: Long = 0,
    @SerialName("f") val fires: Long = 0,
    @SerialName("fr") val frames: Long = 0,
    @SerialName("v") val videoMs: Long = 0,
    @SerialName("a") val audioMs: Long = 0,
    /** Intervals alive right now (a gauge, not cumulative). */
    @SerialName("iv") val intervals: Int = 0,
) {
    companion object {
        /** A page can post anything: reports are small, and every number is clamped. */
        const val MAX_JSON_CHARS = 1500
        private const val MAX_VALUE = 1_000_000_000_000L
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** The report in [text], or null when it is not one (too long, not JSON, no document id). Numbers are clamped to sane ranges. */
        fun parse(text: String): PageReport? {
            if (text.length > MAX_JSON_CHARS) return null
            val r = runCatching { json.decodeFromString(serializer(), text) }.getOrNull() ?: return null
            if (r.doc.isEmpty() || r.doc.length > 40) return null
            fun c(v: Long) = v.coerceIn(0, MAX_VALUE)
            return r.copy(
                uptimeMs = c(r.uptimeMs), host = r.host.take(253).lowercase(), knownBytes = c(r.knownBytes), estBytes = c(r.estBytes),
                requests = c(r.requests), longTaskMs = c(r.longTaskMs), loafMs = c(r.loafMs), fires = c(r.fires), frames = c(r.frames),
                videoMs = c(r.videoMs), audioMs = c(r.audioMs), intervals = r.intervals.coerceIn(0, 100_000),
            )
        }
    }

    /** Time on the main thread in long tasks; long animation frames (where supported) include rendering, so the larger of the two. */
    val taskMs: Long get() = max(longTaskMs, loafMs)
}

/** What a tab's meter reports to the screens (see [TabMeter.view]). */
data class TabCostView(
    val totals: CostCounters,
    val energy: CostModel.Energy,
    /** Recent share of time the main thread was busy (0..1). */
    val busyFraction: Double,
    /** Recent rate of battery use, mAh per hour. */
    val mahPerHour: Double,
    /** Intervals alive in the page (a hint of a busy loop). */
    val intervals: Int,
    /** The tab is being slowed down (see [ThrottlePolicy]). */
    val slowed: Boolean,
) {
    val totalMah: Double get() = energy.total
    val hasData: Boolean get() = !totals.isEmpty
}

/** Time-weighted exponential moving average with window [tauMs]; unbiased from the first sample (no slow warm-up from 0). */
class Ema(private val tauMs: Double) {
    private var sum = 0.0
    private var weight = 0.0

    val value: Double get() = if (weight <= 0.0) 0.0 else sum / weight

    fun add(x: Double, dtMs: Long) {
        val decay = exp(-dtMs.toDouble() / tauMs)
        sum = sum * decay + x * dtMs
        weight = weight * decay + dtMs
    }

    fun clear() {
        sum = 0.0
        weight = 0.0
    }
}

/**
 * The cost of one tab: turns the cumulative reports of its documents into changes ([ingest]), keeps the totals since
 * the tab was opened and moving averages of the recent rate (time constant [TAU_MS]), separately for the time the tab was
 * hidden (what [ThrottlePolicy] looks at). Pure: time and the connection are passed in. Main thread only.
 */
class TabMeter(val isPrivate: Boolean) {
    private class Last(var counters: CostCounters, var uptime: Long, var intervals: Int, var seenAt: Long)

    private val docs = LinkedHashMap<String, Last>()

    @Volatile
    var totals = CostCounters.EMPTY
        private set
    /** The page's own host (from its main frame) for attributing frames; null until it reported. */
    var topHost: String? = null
        private set

    private val busyEma = Ema(TAU_MS)
    private val rateEma = Ema(TAU_MS)

    /** How long the tab has been measured while hidden without being shown in between. */
    var hiddenObservedMs = 0L
        private set
    /** Recent busy share and wake-ups per second while hidden (0 until measured). */
    private val hiddenBusyEma = Ema(TAU_MS)
    private val hiddenWakesEma = Ema(TAU_MS)
    val hiddenBusy: Double get() = hiddenBusyEma.value
    val hiddenWakesPerSec: Double get() = hiddenWakesEma.value

    private var mediaAt = Long.MIN_VALUE

    /** Some document of the tab reported media playing within the last [MEDIA_HOLD_MS] (a hidden page reports rarely). */
    fun mediaPlaying(nowMs: Long): Boolean = mediaAt != Long.MIN_VALUE && nowMs - mediaAt < MEDIA_HOLD_MS

    /** CPU time of frame reports waiting for the next main-frame report to be spread over its time. */
    private var pendingFrameCpu = CostCounters.EMPTY

    /** The change a report brought (what to add to the site's totals) and where it belongs. */
    data class Change(val delta: CostCounters, val host: String?)

    /**
     * A document's report. [cellular]: the network was cellular; [audible]: the tab played sound;
     * [background]: native ground-truth hidden state (when non-null, overrides JS `document.hidden`).
     * Returns null for a duplicate / too early report.
     */
    @Synchronized
    fun ingest(r: PageReport, nowMs: Long, cellular: Boolean, audible: Boolean, background: Boolean? = null): Change? {
        var last = docs[r.doc]
        if (last != null && r.end == 0 && nowMs - last.seenAt < MIN_GAP_MS) return null
        if (last == null) {
            last = Last(CostCounters.EMPTY, 0, 0, nowMs)
            docs[r.doc] = last
            while (docs.size > MAX_DOCS) docs.remove(docs.keys.first())
        }
        val now = CostCounters(
            bytes = r.knownBytes + r.estBytes, estBytes = r.estBytes, requests = r.requests, taskMs = r.taskMs, fires = r.fires,
            frames = r.frames, videoMs = r.videoMs, audioMs = r.audioMs,
        )
        val p = last.counters
        fun d(a: Long, b: Long) = (a - b).coerceAtLeast(0)
        val dt = d(r.uptimeMs, last.uptime).coerceAtMost(MAX_DT_MS)
        var delta = CostCounters(
            bytes = d(now.bytes, p.bytes), estBytes = d(now.estBytes, p.estBytes), requests = d(now.requests, p.requests),
            taskMs = d(now.taskMs, p.taskMs), fires = d(now.fires, p.fires), frames = d(now.frames, p.frames),
            videoMs = d(now.videoMs, p.videoMs), audioMs = d(now.audioMs, p.audioMs),
        )
        // A tab that was audible (Web Audio, `new Audio()`) without the page's own media elements showing it.
        if (audible && r.top == 1 && delta.videoMs == 0L && delta.audioMs == 0L) delta = delta.copy(audioMs = dt)
        if (cellular) delta = delta.copy(cellBytes = delta.bytes)
        if (r.top == 1) delta = delta.copy(activeMs = dt)
        if (delta.videoMs > 0 || delta.audioMs > 0) mediaAt = nowMs
        last.counters = now
        last.uptime = r.uptimeMs
        last.intervals = r.intervals
        last.seenAt = nowMs
        if (r.end == 1) docs.remove(r.doc)
        if (r.top == 1 && r.host.isNotEmpty()) topHost = r.host
        totals += delta
        val host = if (r.top == 1) r.host.ifEmpty { topHost } else topHost
        if (r.top == 1 && dt > 0) {
            // The frames' work happened in the same stretch of time: it counts toward this page's rate.
            val whole = delta + pendingFrameCpu
            pendingFrameCpu = CostCounters.EMPTY
            average(whole, dt, hidden = background ?: (r.hidden == 1))
        } else if (r.top != 1) {
            pendingFrameCpu += delta
        }
        return Change(delta, host)
    }

    private fun average(c: CostCounters, dtMs: Long, hidden: Boolean) {
        val busy = (CostModel.cpuBusyMs(c) / dtMs).coerceIn(0.0, 1.0)
        busyEma.add(busy, dtMs)
        rateEma.add(CostModel.perHour(CostModel.energy(c).total, dtMs), dtMs)
        if (hidden) {
            hiddenObservedMs += dtMs
            hiddenBusyEma.add(busy, dtMs)
            hiddenWakesEma.add((c.fires + c.frames) * 1000.0 / dtMs, dtMs)
        } else {
            shown()
        }
    }

    /** The WebView of the tab is gone (sleep, rebuild): its documents are over; the totals stay. */
    @Synchronized
    fun released() {
        docs.clear()
        pendingFrameCpu = CostCounters.EMPTY
        busyEma.clear()
        rateEma.clear()
        shown()
        mediaAt = Long.MIN_VALUE
    }

    /** "Reset": the totals start again (the baselines of the live documents stay, so nothing is counted twice). */
    @Synchronized
    fun resetTotals() {
        totals = CostCounters.EMPTY
        busyEma.clear()
        rateEma.clear()
    }

    /** The tab is on screen: what was learned about it while hidden no longer applies. */
    @Synchronized
    fun shown() {
        hiddenObservedMs = 0
        hiddenBusyEma.clear()
        hiddenWakesEma.clear()
    }

    @Synchronized
    fun view(slowed: Boolean): TabCostView = TabCostView(
        totals = totals, energy = CostModel.energy(totals), busyFraction = busyEma.value, mahPerHour = rateEma.value,
        intervals = docs.values.sumOf { it.intervals }, slowed = slowed,
    )

    companion object {
        /** Moving average window of the recent rate. */
        const val TAU_MS = 60_000.0
        /** A document reports at most this often (a page cannot flood the receiver). */
        const val MIN_GAP_MS = 1_000L
        /** A gap longer than this between reports is not counted as busy time (the app was in the background and paused timers). */
        const val MAX_DT_MS = 60_000L
        const val MAX_DOCS = 64
        const val MEDIA_HOLD_MS = 45_000L
    }
}
