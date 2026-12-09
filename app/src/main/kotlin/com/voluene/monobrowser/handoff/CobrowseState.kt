package com.voluene.monobrowser.handoff

/**
 * Co-browsing shared tab list: a small state-based CRDT (last-writer-wins registers per tab). Twin of cobrowse.ts;
 * both pass the merge vectors in docs/handoff-test-vectors.json.
 *
 * A shared tab has three independent registers with stamps {ts, by}: nav (url + title), pos (fractional order key)
 * and del (tombstone, only ever false -> true). Stamps compare by ts, then device id, so all devices pick the same winner.
 */
fun compareStamp(a: Stamp, b: Stamp): Int = when {
    a.ts != b.ts -> if (a.ts < b.ts) -1 else 1
    a.by == b.by -> 0
    else -> if (a.by < b.by) -1 else 1
}

/** Per-register max; `a` wins exact ties. */
fun mergeRecords(a: TabRecord, b: TabRecord): TabRecord {
    val nav = if (compareStamp(b.nav, a.nav) > 0) b else a
    val pos = if (compareStamp(b.posStamp, a.posStamp) > 0) b else a
    val del = if (compareStamp(b.delStamp, a.delStamp) > 0) b else a
    return TabRecord(a.gid, nav.url, nav.title, nav.nav, pos.pos, pos.posStamp, del.del, del.delStamp)
}

fun sameRecord(a: TabRecord, b: TabRecord): Boolean =
    a.url == b.url && a.title == b.title && a.pos == b.pos && a.del == b.del &&
        compareStamp(a.nav, b.nav) == 0 && compareStamp(a.posStamp, b.posStamp) == 0 && compareStamp(a.delStamp, b.delStamp) == 0

sealed class RemoteChange {
    data class Open(val record: TabRecord) : RemoteChange()
    data class Navigate(val record: TabRecord) : RemoteChange()
    data class Retitle(val record: TabRecord) : RemoteChange()
    data class Close(val record: TabRecord) : RemoteChange()
    data object Reorder : RemoteChange()

    /** Same notation as the vectors: "open:<gid>" or "reorder". */
    fun label(): String = when (this) {
        is Open -> "open:${record.gid}"
        is Navigate -> "navigate:${record.gid}"
        is Retitle -> "retitle:${record.gid}"
        is Close -> "close:${record.gid}"
        Reorder -> "reorder"
    }
}

class CobrowseState(
    private val deviceId: String,
    private val now: () -> Long = System::currentTimeMillis,
    private val newGid: () -> String = { HandoffCrypto.randomBytes(8).toHex() },
) {
    private val records = LinkedHashMap<String, TabRecord>()
    private var last = 0L

    private fun tick(): Stamp {
        last = maxOf(now(), last + 1)
        return Stamp(last, deviceId)
    }

    private fun observe(stamp: Stamp) {
        if (stamp.ts > last) last = stamp.ts
    }

    fun get(gid: String): TabRecord? = records[gid]

    /** Live (not deleted) tabs in display order. */
    fun ordered(): List<TabRecord> = records.values.filter { !it.del }.sortedWith { x, y ->
        val byPos = x.pos.compareTo(y.pos)
        if (byPos != 0) byPos else x.gid.compareTo(y.gid)
    }

    /** Every record including tombstones (sent as the full state on connect). */
    fun snapshot(): List<TabRecord> = records.values.toList()

    /** Merges peer records and reports what changed, so the host can open/navigate/close/reorder real tabs. */
    fun applyRemote(incoming: List<TabRecord>): List<RemoteChange> {
        val changes = mutableListOf<RemoteChange>()
        var reordered = false
        for (remote in incoming) {
            observe(remote.nav); observe(remote.posStamp); observe(remote.delStamp)
            val before = records[remote.gid]
            if (before == null) {
                records[remote.gid] = remote
                if (!remote.del) changes += RemoteChange.Open(remote)
                continue
            }
            val after = mergeRecords(before, remote)
            if (sameRecord(before, after)) continue
            records[remote.gid] = after
            if (after.del && !before.del) { changes += RemoteChange.Close(after); continue }
            if (after.del) continue
            if (after.url != before.url) changes += RemoteChange.Navigate(after)
            else if (after.title != before.title) changes += RemoteChange.Retitle(after)
            if (after.pos != before.pos) reordered = true
        }
        if (reordered) changes += RemoteChange.Reorder
        return changes
    }

    fun localOpen(url: String, title: String, gid: String = newGid()): TabRecord {
        val stamp = tick()
        val live = ordered()
        val pos = if (live.isEmpty()) 1.0 else live.last().pos + 1
        val record = TabRecord(gid, url, title, stamp, pos, stamp, false, stamp)
        records[gid] = record
        return record
    }

    /** The record to broadcast, or null when nothing changed. */
    fun localNavigate(gid: String, url: String, title: String): TabRecord? {
        val record = records[gid] ?: return null
        if (record.del || (record.url == url && record.title == title)) return null
        val updated = record.copy(url = url, title = title, nav = tick())
        records[gid] = updated
        return updated
    }

    fun localClose(gid: String): TabRecord? {
        val record = records[gid] ?: return null
        if (record.del) return null
        val updated = record.copy(del = true, delStamp = tick())
        records[gid] = updated
        return updated
    }

    /** Moves a live tab to [toIndex] of the live order. Returns every record that changed (several when positions get renumbered). */
    fun localMove(gid: String, toIndex: Int): List<TabRecord> {
        val live = ordered()
        val from = live.indexOfFirst { it.gid == gid }
        if (from < 0) return emptyList()
        val others = live.filter { it.gid != gid }
        val index = toIndex.coerceIn(0, others.size)
        if (index == from) return emptyList()
        val before = others.getOrNull(index - 1)?.pos
        val after = others.getOrNull(index)?.pos
        val pos = when {
            before == null -> if (after == null) 1.0 else after - 1
            after == null -> before + 1
            else -> (before + after) / 2
        }
        val tooTight = before != null && after != null && after - before < GAP_LIMIT * 4
        if (!tooTight) {
            val updated = records[gid]!!.copy(pos = pos, posStamp = tick())
            records[gid] = updated
            return listOf(updated)
        }
        // Positions are too close for a midpoint: renumber the whole list with fresh stamps.
        val reordered = others.take(index) + live[from] + others.drop(index)
        val out = mutableListOf<TabRecord>()
        reordered.forEachIndexed { i, record ->
            val next = (i + 1).toDouble()
            if (record.pos == next && record.gid != gid) return@forEachIndexed
            val updated = record.copy(pos = next, posStamp = tick())
            records[record.gid] = updated
            out += updated
        }
        return out
    }

    private companion object {
        const val GAP_LIMIT = 1e-9
    }
}
