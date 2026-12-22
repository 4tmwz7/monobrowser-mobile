package com.voluene.monobrowser.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One synced value; [v] == null is a deletion (tombstone), [t] when it was last changed (epoch ms). */
@Serializable
data class SyncEntry(val v: String? = null, val t: Long = 0)

/**
 * The sync file (`monobrowser-sync.json`, kept wherever the user put it: Google Drive, OneDrive, Nextcloud ...):
 * named collections of key -> entry. Readable JSON so other MonoBrowser builds (desktop) can share it.
 */
@Serializable
data class SyncFile(
    val format: String = FORMAT,
    val version: Int = 1,
    val updatedAt: Long = 0,
    /** Device that wrote it last (shown in settings). */
    val updatedBy: String = "",
    val collections: Map<String, Map<String, SyncEntry>> = emptyMap(),
) {
    companion object {
        const val FORMAT = "monobrowser-sync"
    }
}

object SyncCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

    fun encode(file: SyncFile): String = json.encodeToString(SyncFile.serializer(), file)

    /** An empty (new) file is an empty sync; anything that is not a MonoBrowser sync file is an error (null). */
    fun decode(text: String): SyncFile? {
        if (text.isBlank()) return SyncFile()
        val file = runCatching { json.decodeFromString(SyncFile.serializer(), text) }.getOrNull() ?: return null
        return file.takeIf { it.format == SyncFile.FORMAT }
    }

    /**
     * The sync file's content, given what this device was writing when it was last interrupted ([unfinished], null = every
     * write was finished): a file left empty or cut short by that write is read from the kept copy instead. Null = not a
     * sync file.
     */
    fun decode(text: String, unfinished: String?): SyncFile? {
        val own = decode(text)
        if (unfinished == null) return own
        return if (own == null || text.isBlank()) decode(unfinished) ?: own else own
    }

    @Serializable
    private data class Base(val collections: Map<String, Map<String, String>> = emptyMap())

    /** The state after the last sync (stored on the device), per collection. */
    fun encodeBase(base: Map<String, Map<String, String>>): String = json.encodeToString(Base.serializer(), Base(base))
    fun decodeBase(text: String): Map<String, Map<String, String>> =
        runCatching { json.decodeFromString(Base.serializer(), text).collections }.getOrDefault(emptyMap())
}

/**
 * Three-way merge of one collection: [base] = what both sides agreed on at the last sync, [local] = this device
 * now, [remote] = the file now. A key changed here since the last sync goes out (stamped [now]); otherwise the
 * file's value comes in (a tombstone deletes it here). An edit made elsewhere beats a deletion here. Nothing is lost when
 * the file is new or was reset: what this device has and the file lacks is written back. Tombstones older than
 * [tombstoneTtlMs] are dropped. Pure.
 */
object SyncMerge {
    /** Long: a device that comes back after its deletions were dropped would write the deleted items back. */
    const val TOMBSTONE_TTL_MS = 365L * 24 * 60 * 60 * 1000

    /** From this many deletions on, and only when they are at least half of what was synced, a sync asks first. */
    const val MASS_DELETION_MIN = 10

    data class Result(
        /** The merged collection for this device (also the next base). */
        val local: Map<String, String>,
        val remote: Map<String, SyncEntry>,
        val localChanged: Boolean,
        val remoteChanged: Boolean,
        /** Keys this device deletes from the file (values other devices still have). */
        val deletions: Int = 0,
    )

    /**
     * [conflictKey]: where the other device's text goes when both sides changed the same key (null = this device's
     * version simply wins). It must give the same key for the same text, so two devices do not make two copies.
     */
    fun merge(
        base: Map<String, String>,
        local: Map<String, String>,
        remote: Map<String, SyncEntry>,
        now: Long,
        tombstoneTtlMs: Long = TOMBSTONE_TTL_MS,
        conflictKey: ((key: String, value: String) -> String)? = null,
    ): Result {
        val outLocal = LinkedHashMap<String, String>()
        val outRemote = LinkedHashMap<String, SyncEntry>()
        val copies = LinkedHashMap<String, String>()
        var deletions = 0
        val keys = LinkedHashSet<String>().apply { addAll(local.keys); addAll(remote.keys); addAll(base.keys) }
        for (key in keys) {
            val b = base[key]
            val l = local[key]
            val r = remote[key]
            when {
                // Both sides already say the same (also: written by a sync that did not finish here).
                r != null && l == r.v -> {
                    if (l != null) outLocal[key] = l
                    outRemote[key] = r
                }
                // Deleted here, edited elsewhere since the last sync: the edit stays.
                l == null && b != null && r?.v != null && r.v != b -> {
                    outLocal[key] = r.v
                    outRemote[key] = r
                }
                // Changed on this device since the last sync (added, edited or deleted): this device's version goes out.
                l != b -> {
                    if (l != null) outLocal[key] = l
                    outRemote[key] = SyncEntry(l, now)
                    if (l == null && r?.v != null) deletions++
                    if (conflictKey != null && l != null && r?.v != null && r.v != b) copies[conflictKey(key, r.v)] = r.v
                }
                // Unchanged here and the file knows the key: the file's version wins (it may be newer or a deletion).
                r != null -> {
                    if (r.v != null) outLocal[key] = r.v
                    outRemote[key] = r
                }
                // Unchanged here, unknown to the file (new or reset file): keep it and write it back.
                l != null -> {
                    outLocal[key] = l
                    outRemote[key] = SyncEntry(l, now)
                }
            }
        }
        copies.forEach { (key, value) ->
            if (key !in keys) {
                outLocal[key] = value
                outRemote[key] = SyncEntry(value, now)
            }
        }
        // Old deletions have reached every device by now.
        outRemote.entries.removeAll { (_, e) -> e.v == null && now - e.t > tombstoneTtlMs }
        return Result(outLocal, outRemote, localChanged = outLocal != local, remoteChanged = outRemote != remote, deletions = deletions)
    }

    /** Deleting this many of [synced] keys at once is more likely lost data than a decision: ask before it spreads. */
    fun isMassDeletion(deletions: Int, synced: Int): Boolean = deletions >= MASS_DELETION_MIN && deletions * 2 >= synced

    data class Rebased(
        val values: Map<String, String>,
        /** Keys edited here while the sync ran whose incoming change was left out: the next sync decides about them. */
        val skipped: Set<String>,
    )

    /** Applies what the merge changed ([seen] -> [merged]) to [current], leaving alone every key edited since [seen]. Pure. */
    fun rebase(seen: Map<String, String>, merged: Map<String, String>, current: Map<String, String>): Rebased {
        if (current == seen) return Rebased(merged, emptySet())
        val out = LinkedHashMap<String, String>()
        val skipped = HashSet<String>()
        for (key in LinkedHashSet<String>().apply { addAll(current.keys); addAll(merged.keys); addAll(seen.keys) }) {
            val now = current[key]
            val wanted = merged[key]
            val value = if (now == seen[key]) wanted else {
                if (wanted != seen[key] && wanted != now) skipped.add(key)
                now
            }
            if (value != null) out[key] = value
        }
        return Rebased(out, skipped)
    }
}
