package com.voluene.monobrowser.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import com.voluene.monobrowser.util.writeBytesAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** Pure rules of the thumbnail files: names, what to load after a restart and what to delete. Unit-tested. */
object ThumbnailFiles {
    private const val SUFFIX = ".webp"

    class Entry(val name: String, val lastModified: Long)

    /** [load]: tab ids, the oldest file first (so the newest end up newest in the cache). [delete]: file names. */
    data class Plan(val load: List<Long>, val delete: List<String>)

    fun fileName(id: Long): String = "$id$SUFFIX"

    /** The tab id of a thumbnail file, null for anything else (a leftover temp file, a foreign file). */
    fun idOf(name: String): Long? =
        name.takeIf { it.endsWith(SUFFIX) }?.removeSuffix(SUFFIX)?.toLongOrNull()?.takeIf { it > 0 && fileName(it) == name }

    /** Files of tabs not in [keep] (and unknown files) go, and the oldest beyond [max]. */
    fun plan(files: List<Entry>, keep: Set<Long>, max: Int): Plan {
        val (own, orphans) = files.partition { idOf(it.name)?.let { id -> id in keep } == true }
        val oldestFirst = own.sortedBy { it.lastModified }
        val excess = (oldestFirst.size - max).coerceAtLeast(0)
        return Plan(
            load = oldestFirst.drop(excess).mapNotNull { idOf(it.name) },
            delete = orphans.map { it.name } + oldestFirst.take(excess).map { it.name },
        )
    }

    /**
     * May this capture of a tab's page be written to disk? Never a private tab's, and never one that could show a private
     * page: a private video floating over it, a private Glance over it, a private neighbour sliding in, or a private tab
     * that was on screen a moment ago (its last frames may still be up).
     */
    fun mayPersist(
        tabPrivate: Boolean,
        privateFloating: Boolean,
        privateGlance: Boolean,
        privateNeighbour: Boolean,
        sincePrivateLeftMs: Long,
    ): Boolean = !tabPrivate && !privateFloating && !privateGlance && !privateNeighbour && sincePrivateLeftMs >= PRIVATE_SETTLE_MS

    const val PRIVATE_SETTLE_MS = 600L
}

/**
 * The tab grid / sidebar thumbnails on disk (`no_backup/thumbs/<tabId>.webp`), so they are there after a restart. All
 * file work runs on [lane] (serial, outlives the ViewModel and is drained before an Exit ends the process), so writes,
 * deletes and the start-up prune happen in the order they were asked for. Never given a private tab's bitmap.
 */
internal class ThumbnailStore(
    private val dir: File,
    private val lane: CoroutineScope,
    private val maxFiles: Int,
) {
    /** Thumbnails taken and not yet written (guarded by itself). */
    private val pending = LinkedHashMap<Long, Bitmap>()
    private var writeScheduled = false

    /** Bumped by [clear]: a capture (or load) that started before it must not bring anything back. */
    @Volatile var generation = 0
        private set

    /** Queues [bitmap] as the thumbnail of [id]; written a moment later, a burst of captures of one tab as one write. */
    fun save(id: Long, bitmap: Bitmap, takenIn: Int) {
        synchronized(pending) {
            if (takenIn != generation) return
            pending[id] = bitmap
            if (writeScheduled) return
            writeScheduled = true
        }
        lane.launch {
            delay(WRITE_DELAY_MS) // suspends: the lane stays free meanwhile
            writePending()
        }
    }

    /** Writes what is queued now (the app goes to the background and may be killed). */
    fun flush() {
        lane.launch { writePending() }
    }

    /** The tab is closed for good: its file goes. */
    fun delete(id: Long) {
        synchronized(pending) { pending.remove(id) }
        lane.launch { File(dir, ThumbnailFiles.fileName(id)).delete() }
    }

    /** "Clear data": every thumbnail file goes, also the ones queued or being captured. */
    fun clear() {
        synchronized(pending) {
            generation++
            pending.clear()
        }
        lane.launch { dir.listFiles()?.forEach { it.delete() } }
    }

    /**
     * Drops the files of tabs not in [keep] and then decodes the others, oldest first, off the lane; [publish] gets them
     * on the main thread together with the [generation] they belong to. [room] tells whether the heap can take one more.
     */
    fun load(keep: Set<Long>, room: (bytes: Long) -> Boolean, publish: (Map<Long, Bitmap>, Int) -> Unit) {
        val startedIn = generation
        lane.launch {
            val files = dir.listFiles().orEmpty().map { ThumbnailFiles.Entry(it.name, it.lastModified()) }
            val plan = ThumbnailFiles.plan(files, keep, maxFiles)
            plan.delete.forEach { File(dir, it).delete() }
            if (plan.load.isEmpty()) return@launch
            val decoded = withContext(Dispatchers.IO) { decode(plan.load, room) }
            withContext(Dispatchers.Main) { publish(decoded, startedIn) }
        }
    }

    /** Newest first (they matter most when the heap runs out), returned oldest first. */
    private fun decode(ids: List<Long>, room: (Long) -> Boolean): Map<Long, Bitmap> {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        val newestFirst = ArrayList<Pair<Long, Bitmap>>()
        for (id in ids.asReversed()) {
            if (!room(EXPECTED_BYTES)) break
            val bitmap = runCatching { BitmapFactory.decodeFile(File(dir, ThumbnailFiles.fileName(id)).path, options) }.getOrNull()
            if (bitmap != null) newestFirst += id to bitmap
        }
        return newestFirst.asReversed().toMap(LinkedHashMap())
    }

    /** Lane only. */
    private fun writePending() {
        val batch: List<Pair<Long, Bitmap>>
        val takenIn: Int
        synchronized(pending) {
            writeScheduled = false
            batch = pending.map { it.key to it.value }
            takenIn = generation
            pending.clear()
        }
        if (batch.isEmpty()) return
        batch.forEach { (id, bitmap) ->
            if (takenIn != generation) return
            runCatching {
                val bytes = ByteArrayOutputStream()
                @Suppress("DEPRECATION") // WEBP below Android 11 is lossy at this quality too
                val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                if (bitmap.compress(format, QUALITY, bytes)) {
                    writeBytesAtomically(File(dir, ThumbnailFiles.fileName(id)), bytes.toByteArray(), sync = false)
                }
            }
        }
        val files = dir.listFiles().orEmpty()
        if (files.size > maxFiles) {
            // Over the cap: the oldest go (the files of closed tabs are deleted right away, so all here are open tabs').
            val keep = files.mapNotNull { ThumbnailFiles.idOf(it.name) }.toSet()
            ThumbnailFiles.plan(files.map { ThumbnailFiles.Entry(it.name, it.lastModified()) }, keep, maxFiles)
                .delete.forEach { File(dir, it).delete() }
        }
    }

    companion object {
        private const val WRITE_DELAY_MS = 1_500L
        private const val QUALITY = 75
        /** A decoded thumbnail at most (300 x 480, RGB_565), for the heap headroom check. */
        private const val EXPECTED_BYTES = 300L * 480 * 2

        fun directory(context: Context): File = File(context.noBackupFilesDir, "thumbs")
    }
}
