package com.voluene.monobrowser.cost

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a page (a tab, a site on a day) has used, in raw measured units. Everything the estimate needs is kept raw, so a
 * better [CostModel] can be applied to old numbers; sums of counters are plain field-wise sums.
 *
 * Short serial names: the per-site file holds up to 30 days x [SiteCostOps.MAX_HOSTS_PER_DAY] hosts of these.
 */
@Serializable
data class CostCounters(
    /** Bytes moved over the network, known ([bytes] - [estBytes]) plus estimated. */
    @SerialName("b") val bytes: Long = 0,
    /** The part of [bytes] that is a guess: cross-origin resources without Timing-Allow-Origin report no size (see [CostScript]). */
    @SerialName("e") val estBytes: Long = 0,
    /** The part of [bytes] fetched while the active network was cellular (costs the radio more than Wi-Fi). */
    @SerialName("c") val cellBytes: Long = 0,
    @SerialName("r") val requests: Long = 0,
    /** Main-thread time in long tasks (>= 50 ms) / long animation frames, ms. A lower bound of the page's CPU time. */
    @SerialName("t") val taskMs: Long = 0,
    /** Timer callbacks run (setTimeout / setInterval): each one is a wake-up. */
    @SerialName("w") val fires: Long = 0,
    /** requestAnimationFrame callbacks run (animation frames drawn by script). */
    @SerialName("f") val frames: Long = 0,
    /** Time a `<video>` was playing, ms. */
    @SerialName("v") val videoMs: Long = 0,
    /** Time sound was playing without video (an `<audio>` element, or the tab was audible), ms. */
    @SerialName("a") val audioMs: Long = 0,
    /** Time the page was alive and measured, ms (the denominator of "CPU busy %"). */
    @SerialName("m") val activeMs: Long = 0,
) {
    operator fun plus(o: CostCounters) = CostCounters(
        bytes + o.bytes, estBytes + o.estBytes, cellBytes + o.cellBytes, requests + o.requests, taskMs + o.taskMs,
        fires + o.fires, frames + o.frames, videoMs + o.videoMs, audioMs + o.audioMs, activeMs + o.activeMs,
    )

    val isEmpty: Boolean get() = this == EMPTY

    companion object {
        val EMPTY = CostCounters()
    }
}

/**
 * The estimate model: raw [CostCounters] -> CPU busy time -> battery charge (mAh). Every coefficient is a rough,
 * deliberately round number for a typical 2020s phone at 3.85 V (1 mAh = 13.86 J); the result is shown with "≈" and
 * never as a measurement. The display, the radio's idle tail on short transfers and the OS itself are not attributed.
 *
 * - CPU busy time = long-task time + [TIMER_WAKE_MS] per timer wake-up + [FRAME_MS] per script-driven animation frame.
 *   Long tasks only see work above 50 ms, so the two wake costs stand in for the many short tasks below it (and
 *   include the cost of leaving CPU idle states).
 * - Energy of CPU = busy seconds x [CPU_MAH_PER_SEC] (about 0.5 W: one big core at a mid frequency).
 * - Energy of network = MB x [WIFI_MAH_PER_MB] (about 0.2 J/MB) or [CELL_MAH_PER_MB] (about 2 J/MB incl. the radio tail).
 * - Energy of media = seconds x [VIDEO_MAH_PER_SEC] (decoder + compositing, about 0.17 W) or [AUDIO_MAH_PER_SEC].
 */
object CostModel {
    const val CPU_MAH_PER_SEC = 0.035
    const val TIMER_WAKE_MS = 0.5
    const val FRAME_MS = 2.0
    const val WIFI_MAH_PER_MB = 0.015
    const val CELL_MAH_PER_MB = 0.15
    const val VIDEO_MAH_PER_SEC = 0.012
    const val AUDIO_MAH_PER_SEC = 0.004

    /** Used while the real size of the battery is unknown (see [capacityMah]). */
    const val DEFAULT_CAPACITY_MAH = 4000.0

    private const val MB = 1024.0 * 1024.0
    private const val MS_PER_HOUR = 3_600_000.0

    /** Where the charge went, in mAh. */
    data class Energy(val cpu: Double, val network: Double, val media: Double) {
        val total: Double get() = cpu + network + media

        operator fun plus(o: Energy) = Energy(cpu + o.cpu, network + o.network, media + o.media)

        companion object {
            val ZERO = Energy(0.0, 0.0, 0.0)
        }
    }

    /** Estimated main-thread busy time, ms. */
    fun cpuBusyMs(c: CostCounters): Double = c.taskMs + c.fires * TIMER_WAKE_MS + c.frames * FRAME_MS

    /** Share of the time the main thread was busy (0..1; several frames of a page can add up above 1, so it is capped). */
    fun busyFraction(c: CostCounters): Double =
        if (c.activeMs <= 0) 0.0 else (cpuBusyMs(c) / c.activeMs).coerceIn(0.0, 1.0)

    fun energy(c: CostCounters): Energy {
        val cell = c.cellBytes.coerceIn(0, c.bytes)
        val network = (c.bytes - cell) / MB * WIFI_MAH_PER_MB + cell / MB * CELL_MAH_PER_MB
        return Energy(
            cpu = cpuBusyMs(c) / 1000.0 * CPU_MAH_PER_SEC,
            network = network,
            media = c.videoMs / 1000.0 * VIDEO_MAH_PER_SEC + c.audioMs / 1000.0 * AUDIO_MAH_PER_SEC,
        )
    }

    /** The same energy spread over [ms] of time, as mAh per hour (0 for no time). */
    fun perHour(mah: Double, ms: Long): Double = if (ms <= 0) 0.0 else mah / ms * MS_PER_HOUR

    /**
     * The battery's size from what Android shows without any permission: the charge counter (µAh left) and the level
     * (percent). Only a level of 10..100 % and a plausible result count; otherwise [DEFAULT_CAPACITY_MAH].
     */
    fun capacityMah(chargeCounterUah: Long, levelPercent: Int): Double {
        if (chargeCounterUah <= 0 || levelPercent !in 10..100) return DEFAULT_CAPACITY_MAH
        val mah = chargeCounterUah / 1000.0 / (levelPercent / 100.0)
        return if (mah in 1500.0..12000.0) mah else DEFAULT_CAPACITY_MAH
    }

    /** [mah] as a percentage of the battery. */
    fun batteryPercent(mah: Double, capacityMah: Double): Double =
        if (capacityMah <= 0.0) 0.0 else mah / capacityMah * 100.0

    /** Battery percent the page would use in [minutes] at [mahPerHour]. */
    fun percentOver(minutes: Double, mahPerHour: Double, capacityMah: Double): Double =
        batteryPercent(mahPerHour * minutes / 60.0, capacityMah)
}
