package com.voluene.monobrowser.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.voluene.monobrowser.util.writeTextAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** One kind of synced data: read this device's collection, take the merged one back. */
interface SyncSource {
    val name: String

    /** Called on the IO dispatcher. Throws when the data cannot be read: missing keys would count as deleted. */
    suspend fun read(): Map<String, String>

    /**
     * Applies what changed from [seen] (what [read] returned) to [merged]; anything edited since [seen] stays. Returns the
     * keys left out because of that. Called on the IO dispatcher; switch to Main inside when the data lives in UI state.
     */
    suspend fun apply(seen: Map<String, String>, merged: Map<String, String>): Set<String>

    /**
     * Whether this device lost [key] to a damaged file: it then counts as never synced, so the sync brings it back
     * instead of deleting it everywhere. Asked after [read]; [recovered] follows once the sync is done.
     */
    fun lost(key: String): Boolean = false
    fun recovered() {}

    /** Where the other version of a value edited on two devices is kept (null: this device's version wins). */
    val conflictKey: ((key: String, value: String) -> String)? get() = null
}

data class SyncStatus(
    val running: Boolean = false,
    val lastSyncAt: Long = 0,
    /** Error to show (null = fine). */
    val error: SyncError? = null,
    /** Device that wrote the file last. */
    val lastWriter: String = "",
    /** With [SyncError.MASS_DELETION]: how many items would be deleted from the sync file. */
    val heldDeletions: Int = 0,
)

enum class SyncError { NO_ACCESS, NOT_A_SYNC_FILE, IO, MASS_DELETION }

/**
 * Sync through a file the user picked (Storage Access Framework): Google Drive, OneDrive, Nextcloud ... keep
 * it in their cloud, Drive for desktop makes it a local file the desktop app can use too. Each sync reads the file,
 * merges every [SyncSource] three-way with the state of the last sync (stored on the device), applies what came
 * in and writes the file back when something went out.
 */
class SyncManager(
    context: Context,
    private val scope: CoroutineScope,
    private val sources: List<SyncSource>,
    private val uri: () -> String,
) {
    private val app = context.applicationContext
    private val baseFile = File(app.filesDir, "sync_base.json")
    /** What is being written to the sync file right now: the storage access framework has no atomic write (see [SyncCodec.decode]). */
    private val outFile = File(app.filesDir, "sync_out.json")
    private val mutex = Mutex()
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()
    @Volatile private var localDirty = false

    val enabled: Boolean get() = uri().isNotBlank()

    /** Marks local synced data as edited so the next background transition pushes without waiting for `minGapMs`. */
    fun markLocalDirty() {
        localDirty = true
    }

    /** On foreground: pull (rate-limited). On background: push immediately only when local synced data actually changed. */
    fun onAppVisible(visible: Boolean) {
        if (visible) sync(force = false)
        else if (localDirty) sync(force = true)
    }

    /** Syncs unless one ran in the last [minGapMs] (app start / leave), or now when [force]. */
    fun sync(force: Boolean = false, minGapMs: Long = 30_000) {
        if (!enabled) return
        if (!force && System.currentTimeMillis() - _status.value.lastSyncAt < minGapMs) return
        scope.launch { syncNow() }
    }

    /** What to do with many deletions at once: not decided (stop and ask), send them, or take the items back from the file. */
    enum class MassDeletion { ASK, DELETE, RESTORE }

    /** The user's answer to [SyncError.MASS_DELETION]. */
    fun resolveMassDeletion(delete: Boolean) {
        if (!enabled) return
        scope.launch { syncNow(if (delete) MassDeletion.DELETE else MassDeletion.RESTORE) }
    }

    suspend fun syncNow(massDeletion: MassDeletion = MassDeletion.ASK) = mutex.withLock {
        val target = uri().takeIf { it.isNotBlank() }?.let(Uri::parse) ?: return@withLock
        _status.value = _status.value.copy(running = true)
        localDirty = false // an edit made from here on is for the next sync
        val result = withContext(Dispatchers.IO) { runCatching { syncOnce(target, massDeletion) } }
        result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        if (result.isFailure) localDirty = true
        _status.value = result.fold(
            onSuccess = { writer -> SyncStatus(lastSyncAt = System.currentTimeMillis(), lastWriter = writer) },
            onFailure = { e ->
                val error = when (e) {
                    is SecurityException -> SyncError.NO_ACCESS
                    is NotSyncFile -> SyncError.NOT_A_SYNC_FILE
                    is MassDeletionHeld -> SyncError.MASS_DELETION
                    else -> SyncError.IO
                }
                _status.value.copy(running = false, error = error, heldDeletions = (e as? MassDeletionHeld)?.count ?: 0)
            },
        )
    }

    private class NotSyncFile : Exception()

    private class MassDeletionHeld(val count: Int) : Exception()

    private class Merged(val source: SyncSource, val seen: Map<String, String>, val result: SyncMerge.Result)

    private fun readText(target: Uri): String =
        // No stream is an error, not an empty file: an empty one would look like a reset.
        app.contentResolver.openInputStream(target)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: throw java.io.IOException("cannot read")

    /** Returns who wrote the file last (this device when it wrote). */
    private suspend fun syncOnce(target: Uri, massDeletion: MassDeletion): String {
        val storedBase = if (baseFile.isFile) SyncCodec.decodeBase(baseFile.readText()) else emptyMap()
        var text = readText(target)
        repeat(MAX_ATTEMPTS) { attempt ->
            // The last write may have been cut short (the process ended while the file was being replaced).
            val unfinished = if (outFile.isFile) runCatching { outFile.readText() }.getOrNull() else null
            val remote = SyncCodec.decode(text, unfinished) ?: throw NotSyncFile()
            val now = System.currentTimeMillis()
            val merges = sources.map { source ->
                val seen = source.read()
                val entries = remote.collections[source.name].orEmpty()
                var base = storedBase[source.name].orEmpty().filterKeys { it in seen || !source.lost(it) }
                if (massDeletion == MassDeletion.RESTORE) base = base.filterKeys { it in seen }
                val result = SyncMerge.merge(base, seen, entries, now, conflictKey = source.conflictKey)
                if (massDeletion == MassDeletion.ASK && SyncMerge.isMassDeletion(result.deletions, base.size)) throw MassDeletionHeld(result.deletions)
                Merged(source, seen, result)
            }
            val write = unfinished != null || merges.any { it.result.remoteChanged }
            var writer = remote.updatedBy
            if (write) {
                // Another device may have written meanwhile: its changes must not be overwritten unseen.
                val latest = readText(target)
                if (latest != text && attempt < MAX_ATTEMPTS - 1) {
                    text = latest
                    return@repeat
                }
                writer = deviceName()
                val collections = remote.collections + merges.associate { it.source.name to it.result.remote }
                writeRemote(target, SyncCodec.encode(SyncFile(updatedAt = now, updatedBy = writer, collections = collections)))
            }
            val newBase = HashMap(storedBase)
            for (m in merges) {
                val skipped = if (m.result.localChanged) m.source.apply(m.seen, m.result.local) else emptySet()
                // A key that was edited here meanwhile keeps its old base: the next sync then sees both changes.
                val old = storedBase[m.source.name].orEmpty()
                newBase[m.source.name] = m.result.local - skipped + old.filterKeys { it in skipped }
            }
            if (!baseFile.isFile || newBase != storedBase) writeTextAtomically(baseFile, SyncCodec.encodeBase(newBase))
            sources.forEach { it.recovered() }
            return writer
        }
        throw java.io.IOException("the sync file keeps changing")
    }

    private fun writeRemote(target: Uri, text: String) {
        val resolver = app.contentResolver
        writeTextAtomically(outFile, text)
        // "wt" truncates; some providers only know "w" (which they truncate as well).
        val stream = runCatching { resolver.openOutputStream(target, "wt") }.getOrNull() ?: resolver.openOutputStream(target, "w")
        stream?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: throw java.io.IOException("cannot write")
        outFile.delete()
    }

    /** Takes the picked file: keeps the permission across restarts. Returns false when the provider refuses. */
    fun adopt(picked: Uri): Boolean = runCatching {
        app.contentResolver.takePersistableUriPermission(picked, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        baseFile.delete() // a different file: the first sync unites both sides
        outFile.delete()
        _status.value = SyncStatus()
    }.isSuccess

    /** Stops syncing (the file and this device's data stay as they are). */
    fun release(current: String) {
        runCatching {
            app.contentResolver.releasePersistableUriPermission(
                Uri.parse(current), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        baseFile.delete()
        outFile.delete()
        _status.value = SyncStatus()
    }

    /** "monobrowser-sync.json" and where it lives ("Google Drive", "OneDrive" ...) for the settings row. */
    fun describe(value: String): Pair<String, String> {
        val target = runCatching { Uri.parse(value) }.getOrNull() ?: return "" to ""
        val name = runCatching {
            app.contentResolver.query(target, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull().orEmpty()
        return name to SyncProviders.label(target.authority.orEmpty())
    }

    private fun deviceName(): String = listOf(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL)
        .distinct().joinToString(" ").take(60)

    private companion object {
        /** How often a sync starts over because another device wrote the file meanwhile. */
        const val MAX_ATTEMPTS = 3
    }
}

/** Friendly names of common document providers. Pure. */
object SyncProviders {
    fun label(authority: String): String = when {
        authority.startsWith("com.google.android.apps.docs") -> "Google Drive"
        authority.startsWith("com.microsoft.skydrive") -> "OneDrive"
        authority.startsWith("com.dropbox") -> "Dropbox"
        authority.startsWith("com.nextcloud") || authority.startsWith("org.nextcloud") -> "Nextcloud"
        authority.startsWith("com.android.externalstorage") -> "Device storage"
        else -> ""
    }
}
