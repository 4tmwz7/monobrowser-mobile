package com.voluene.monobrowser.cost

import com.voluene.monobrowser.util.writeBytesAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The persisted per-site aggregates (`cost/site-cost.json`): local day ("yyyy-MM-dd") -> host -> counters. */
@Serializable
data class SiteCostFile(val v: Int = 1, val days: Map<String, Map<String, CostCounters>> = emptyMap())

/** One site's counters over a period. */
data class SiteTotal(val host: String, val counters: CostCounters) {
    val mah: Double get() = CostModel.energy(counters).total
}

/** Pure operations on the per-site aggregates. */
object SiteCostOps {
    const val KEEP_DAYS = 30
    /** A day keeps its most expensive hosts only: the file stays small however much is browsed. */
    const val MAX_HOSTS_PER_DAY = 150
    const val MAX_HOST_LENGTH = 100

    fun add(days: Map<String, Map<String, CostCounters>>, day: String, host: String, delta: CostCounters): Map<String, Map<String, CostCounters>> {
        if (delta.isEmpty || host.isEmpty() || host.length > MAX_HOST_LENGTH) return days
        val hosts = days[day].orEmpty()
        return days + (day to capHosts(hosts + (host to (hosts[host] ?: CostCounters.EMPTY) + delta)))
    }

    /** Merges [other] into [days] (used when the saved file arrives after counting began). */
    fun merge(days: Map<String, Map<String, CostCounters>>, other: Map<String, Map<String, CostCounters>>): Map<String, Map<String, CostCounters>> {
        var result = days
        for ((day, hosts) in other) {
            val mine = result[day].orEmpty()
            val merged = (mine.keys + hosts.keys).associateWith { (mine[it] ?: CostCounters.EMPTY) + (hosts[it] ?: CostCounters.EMPTY) }
            result = result + (day to capHosts(merged))
        }
        return result
    }

    /** Days older than [KEEP_DAYS] (and unreadable day keys) go. */
    fun prune(days: Map<String, Map<String, CostCounters>>, today: LocalDate): Map<String, Map<String, CostCounters>> {
        val oldest = today.minusDays(KEEP_DAYS - 1L)
        return days.filter { (day, hosts) ->
            val date = runCatching { LocalDate.parse(day) }.getOrNull()
            date != null && !date.isBefore(oldest) && !date.isAfter(today.plusDays(1)) && hosts.isNotEmpty()
        }
    }

    /** What loading accepts: pruned, host names bounded, counters never negative. */
    fun sanitize(file: SiteCostFile, today: LocalDate): Map<String, Map<String, CostCounters>> =
        prune(
            file.days.mapValues { (_, hosts) ->
                capHosts(hosts.filter { (h, c) -> h.isNotEmpty() && h.length <= MAX_HOST_LENGTH && !c.isEmpty }.mapValues { (_, c) -> nonNegative(c) })
            },
            today,
        )

    private fun nonNegative(c: CostCounters) = CostCounters(
        c.bytes.coerceAtLeast(0), c.estBytes.coerceAtLeast(0), c.cellBytes.coerceAtLeast(0), c.requests.coerceAtLeast(0),
        c.taskMs.coerceAtLeast(0), c.fires.coerceAtLeast(0), c.frames.coerceAtLeast(0), c.videoMs.coerceAtLeast(0),
        c.audioMs.coerceAtLeast(0), c.activeMs.coerceAtLeast(0),
    )

    private fun capHosts(hosts: Map<String, CostCounters>): Map<String, CostCounters> =
        if (hosts.size <= MAX_HOSTS_PER_DAY) hosts
        else hosts.entries.sortedByDescending { CostModel.energy(it.value).total }.take(MAX_HOSTS_PER_DAY).associate { it.key to it.value }

    /** The sites of the last [spanDays] days (1 = today) with their summed counters, most expensive first. */
    fun top(days: Map<String, Map<String, CostCounters>>, today: LocalDate, spanDays: Int, limit: Int): List<SiteTotal> {
        val first = today.minusDays(spanDays - 1L)
        val sums = HashMap<String, CostCounters>()
        for ((day, hosts) in days) {
            val date = runCatching { LocalDate.parse(day) }.getOrNull() ?: continue
            if (date.isBefore(first) || date.isAfter(today)) continue
            for ((host, c) in hosts) sums[host] = (sums[host] ?: CostCounters.EMPTY) + c
        }
        return sums.map { SiteTotal(it.key, it.value) }.sortedWith(compareByDescending<SiteTotal> { it.mah }.thenBy { it.host }).take(limit)
    }

    /** Counters of one [host] over the last [spanDays] days. */
    fun siteTotal(days: Map<String, Map<String, CostCounters>>, today: LocalDate, spanDays: Int, host: String): CostCounters =
        top(days, today, spanDays, Int.MAX_VALUE).firstOrNull { it.host == host }?.counters ?: CostCounters.EMPTY
}

/**
 * Per-site aggregates of normal tabs only (the caller never passes a private tab's numbers: nothing from private
 * browsing is persisted), kept for [SiteCostOps.KEEP_DAYS] days in a small file. Saved at most once per [SAVE_DELAY_MS]
 * while counts change (and by [flush]) on [scope], a serial lane; read there too, and merged with what was counted
 * before it arrived. Thread-safe. Not part of backup or sync: it is a device's own measurements.
 */
class SiteCostStore(
    private val file: File,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val lock = Any()
    private var days: Map<String, Map<String, CostCounters>> = emptyMap()
    private var dirty = false
    private var saveQueued = false
    private var resetDone = false

    init {
        scope.launch { load() }
    }

    private fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()

    fun add(host: String, delta: CostCounters) {
        if (delta.isEmpty) return
        val queue = synchronized(lock) {
            val today = today()
            days = SiteCostOps.add(SiteCostOps.prune(days, today), today.toString(), host, delta)
            dirty = true
            (!saveQueued).also { saveQueued = true }
        }
        if (queue) scope.launch {
            delay(SAVE_DELAY_MS)
            save()
        }
    }

    /** The busiest sites of the last [spanDays] days. */
    fun top(spanDays: Int, limit: Int): List<SiteTotal> = synchronized(lock) { SiteCostOps.top(days, today(), spanDays, limit) }

    fun siteTotal(host: String, spanDays: Int): CostCounters = synchronized(lock) { SiteCostOps.siteTotal(days, today(), spanDays, host) }

    /** Queues a save of unsaved counts (never blocks the caller). */
    fun flush() {
        if (synchronized(lock) { dirty }) scope.launch { save() }
    }

    /** "Reset" / clearing browsing data: everything goes, the file too. */
    fun reset() {
        synchronized(lock) {
            resetDone = true
            days = emptyMap()
            dirty = false
        }
        scope.launch { runCatching { file.delete() } }
    }

    private fun save() {
        val text = synchronized(lock) {
            saveQueued = false
            if (!dirty) return
            dirty = false
            JSON.encodeToString(SiteCostFile.serializer(), SiteCostFile(days = SiteCostOps.prune(days, today())))
        }
        runCatching { writeBytesAtomically(file, text.toByteArray(), sync = false) }.onFailure { synchronized(lock) { dirty = true } }
    }

    private fun load() {
        val stored = runCatching { JSON.decodeFromString(SiteCostFile.serializer(), file.readText()) }.getOrNull() ?: return
        synchronized(lock) {
            if (resetDone) return
            days = SiteCostOps.merge(SiteCostOps.sanitize(stored, today()), days)
        }
    }

    companion object {
        const val SAVE_DELAY_MS = 30_000L
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
