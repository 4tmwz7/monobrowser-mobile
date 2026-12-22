package com.voluene.monobrowser.notes

import com.voluene.monobrowser.util.writeTextAtomically
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A note in the list. [modified] is the file's last-modified time (ms). */
data class NoteMeta(
    val id: String,
    val title: String,
    val preview: String,
    val modified: Long,
    /** `#tags` in the text (lower case, see [NoteText.tags]). */
    val tags: List<String> = emptyList(),
    /** The whole text folded for search (lower case, no accents; see [NoteText.searchKey]). */
    val searchKey: String = "",
    /** True when the note's text is whitespace-only (lets [NotesRepository.discardIfBlank] skip disk reads). */
    val blank: Boolean = false,
) {
    companion object {
        fun of(id: String, text: String, modified: Long) =
            NoteMeta(id, NoteText.title(text), NoteText.preview(text), modified, NoteText.tags(text), NoteText.searchKey(text), text.isBlank())
    }
}

/**
 * Notes as plain Markdown files: `<dir>/<id>.md`, UTF-8, contents exactly what the user typed. This is the same
 * format as the desktop `notes.md`, so a note can be copied between devices by copying the file (the file name
 * only has to stay a valid [id]). Writes are atomic.
 */
class NotesStore(private val dir: File) {
    fun isValidId(id: String) = ID_PATTERN.matches(id)

    fun list(): List<NoteMeta> =
        dir.listFiles { file -> file.isFile && file.name.endsWith(EXTENSION) }.orEmpty()
            .mapNotNull { file ->
                val id = file.name.removeSuffix(EXTENSION)
                if (!isValidId(id)) return@mapNotNull null
                val text = runCatching { file.readText() }.getOrNull() ?: return@mapNotNull null
                NoteMeta.of(id, text, file.lastModified())
            }
            .sortedByDescending { it.modified }

    /** Every note with text. [strict]: throws when a file cannot be read instead of leaving it out. */
    fun readAllNonBlank(strict: Boolean = false): Map<String, String> {
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(EXTENSION) }
        if (files == null && strict && dir.exists()) throw java.io.IOException("cannot list ${dir.name}")
        return files.orEmpty()
            .mapNotNull { file ->
                val id = file.name.removeSuffix(EXTENSION)
                if (!isValidId(id)) return@mapNotNull null
                val read = runCatching { file.readText() }
                val text = (if (strict) read.getOrThrow() else read.getOrNull())?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                id to text
            }
            .toMap()
    }

    fun read(id: String): String? =
        if (!isValidId(id)) null else runCatching { File(dir, id + EXTENSION).readText() }.getOrNull()

    fun write(id: String, text: String): Boolean {
        if (!isValidId(id)) return false
        return runCatching { writeTextAtomically(File(dir, id + EXTENSION), text) }.isSuccess
    }

    fun delete(id: String) {
        if (isValidId(id)) File(dir, id + EXTENSION).delete()
    }

    /** The list preferences file (pinned notes, sort order): next to the notes, never mistaken for one (not `.md`). */
    fun readPrefs(): NotesPrefs = NotesPrefs.decode(runCatching { File(dir, PREFS_FILE).readText() }.getOrNull())

    fun writePrefs(prefs: NotesPrefs): Boolean =
        runCatching { dir.mkdirs(); writeTextAtomically(File(dir, PREFS_FILE), prefs.encode()) }.isSuccess

    fun newId(random: () -> Long = { kotlin.random.Random.nextLong(0, Long.MAX_VALUE) }): String {
        repeat(20) {
            val id = "n-" + System.currentTimeMillis().toString(36) + "-" + (random() % 46656).toString(36)
            if (!File(dir, id + EXTENSION).exists()) return id
        }
        return "n-" + System.nanoTime().toString(36)
    }

    companion object {
        const val EXTENSION = ".md"
        const val PREFS_FILE = "notes-prefs.json"
        private val ID_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")
    }
}

/** Observable note list on top of [NotesStore]; edits are written after a short debounce (and by [flush]). */
class NotesRepository(
    private val store: NotesStore,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val debounceMs: Long = 500,
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * Read the note files on [dispatcher] instead of in the constructor (app start: every note is a file read). The list
     * starts empty; notes created, edited or deleted before the read finishes win over what it finds.
     */
    loadInBackground: Boolean = false,
) {
    private val _notes = MutableStateFlow(if (loadInBackground) emptyList() else store.list())
    val notes: StateFlow<List<NoteMeta>> = _notes.asStateFlow()

    private val _prefs = MutableStateFlow(NotesPrefs())

    /** Pinned notes and the sort order of the list. */
    val prefs: StateFlow<NotesPrefs> = _prefs.asStateFlow()

    /** Edits not on disk yet (guarded by [lock]); an entry leaves only once its file is written. */
    private val pending = HashMap<String, String>()
    /** Small LRU of recently read/written note bodies (guarded by [lock]) to avoid repeated main-thread reads. */
    private val cache = object : LinkedHashMap<String, String>(CACHE_CAP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > CACHE_CAP
    }
    private val lock = Any()

    /**
     * Held while files are written: every writer of this repository goes through it, so two never share a temp file and an
     * older text never lands after a newer one. Never take it on the main thread (an fsync may be running under it).
     */
    private val writeLock = Any()
    private val writtenVersion = HashMap<String, Long>()
    private var writeJob: Job? = null
    private var prefsDirty = false
    private var prefsLoaded = false
    private val pendingPrefsOps = ArrayList<(NotesPrefs) -> NotesPrefs>()
    private var nextGen = 0L
    /** Per-note generation for currently in-flight writes/deletes (pruned once settled; guarded by [lock]). */
    private val versions = HashMap<String, Long>()
    /** Ids whose initial `create()` write coroutine has not finished yet (keeps [writtenVersion] until it finishes). */
    private val pendingInitial = HashSet<String>()

    /**
     * Deleted notes (until saved or restored again): a write already running must not leave their file behind, and the
     * background read must not bring them back.
     */
    private val deleted = HashSet<String>()
    /** Deletes queued for disk execution (id -> generation at delete time; guarded by [lock]). */
    private val pendingDeletes = HashMap<String, Long>()

    /** The note files have been read into [notes] (at once without [loadInBackground]). */
    @Volatile private var loaded = !loadInBackground

    init {
        // After every field above: the read may run on another thread before the constructor returns.
        if (!loadInBackground) loadPrefs()
        if (loadInBackground) scope.launch(dispatcher) {
            loadPrefs()
            val loaded = store.list()
            _notes.update { current ->
                val known = current.mapTo(HashSet()) { it.id }
                val gone = synchronized(lock) { HashSet(deleted) }
                (current + loaded.filter { it.id !in known && it.id !in gone }).sortedByDescending { it.modified }
            }
            this@NotesRepository.loaded = true
            if (synchronized(lock) { prefsDirty }) {
                synchronized(writeLock) { writePrefsIfDirty() }
            }
        }
    }


    private fun loadPrefs() {
        if (synchronized(lock) { prefsLoaded }) return
        val disk = store.readPrefs()
        synchronized(lock) {
            if (prefsLoaded) return
            var merged = disk
            if (pendingPrefsOps.isNotEmpty()) {
                pendingPrefsOps.forEach { merged = it(merged) }
                pendingPrefsOps.clear()
                if (merged != disk) prefsDirty = true
            }
            _prefs.value = merged
            prefsLoaded = true
        }
    }

    /** Generates a valid id without touching the filesystem on the caller's thread. */
    private fun allocateId(): String {
        val known = _notes.value.mapTo(HashSet()) { it.id }
        synchronized(lock) {
            known.addAll(pending.keys)
            known.addAll(deleted)
        }
        repeat(20) {
            val id = "n-" + System.currentTimeMillis().toString(36) + "-" + kotlin.random.Random.nextInt(46656).toString(36)
            if (id !in known && store.isValidId(id)) return id
        }
        return "n-" + System.nanoTime().toString(36)
    }

    /** Creates a note (updates memory immediately; writes the file on [dispatcher]) and returns its id. */
    fun create(initial: String = ""): String {
        val id = allocateId()
        val gen = synchronized(lock) {
            deleted.remove(id)
            pendingDeletes.remove(id)
            pending[id] = initial
            cache[id] = initial
            pendingInitial.add(id)
            (++nextGen).also { versions[id] = it }
        }
        _notes.update { listOf(metaFor(id, initial)) + it }
        scope.launch(dispatcher) { writeInitial(id, initial, gen) }
        return id
    }

    private fun writeInitial(id: String, text: String, gen: Long) {
        synchronized(writeLock) {
            try {
                val already = writtenVersion[id] ?: 0L
                if (gen <= already) return
                if (synchronized(lock) { id in deleted }) return
                if (!store.write(id, text)) return
                writtenVersion[id] = gen
                finishWrite(id, text, gen)
            } finally {
                synchronized(lock) {
                    pendingInitial.remove(id)
                    pruneIfSettled(id)
                }
            }
        }
    }

    /**
     * The id of a new note that does not exist yet: the first [save] creates its file and list entry, so a note that is
     * opened and left empty leaves nothing behind.
     */
    fun draftId(): String = allocateId()

    /** In-memory note text when already pending or cached; null on a cache miss (never touches disk). */
    fun readCached(id: String): String? = synchronized(lock) {
        if (id in deleted) "" else pending[id] ?: cache[id]
    }

    /** Reads [id] without blocking the caller when a disk hit is needed. */
    suspend fun readAsync(id: String): String = readCached(id) ?: withContext(dispatcher) { read(id) }

    fun read(id: String): String {
        val genBefore = synchronized(lock) {
            if (id in deleted) return ""
            pending[id]?.let { return it }
            cache[id]?.let { return it }
            nextGen
        }
        val text = store.read(id) ?: return ""
        synchronized(lock) {
            if (id !in deleted && id !in pending && nextGen == genBefore) cache[id] = text
        }
        return text
    }

    /** Updates the list immediately; the file follows after the debounce. */
    fun save(id: String, text: String) {
        synchronized(lock) {
            pending[id] = text
            cache[id] = text
            deleted.remove(id)
            pendingDeletes.remove(id)
            versions[id] = ++nextGen
            writeJob?.cancel()
            writeJob = scope.launch(dispatcher) {
                delay(debounceMs)
                flush()
            }
        }
        // Per keystroke only the cheap parts (title, preview); tags and the search key of a long note are worked out
        // with the debounced write, off the main thread (see [refreshDerived]).
        val modified = clock()
        _notes.update { list ->
            val old = list.firstOrNull { it.id == id }
            listOf(
                NoteMeta(id, NoteText.title(text), NoteText.preview(text), modified, old?.tags.orEmpty(), old?.searchKey.orEmpty(), text.isBlank()),
            ) + list.filterNot { it.id == id }
        }
    }

    /** The last edit of [id] is on disk. */
    fun isSaved(id: String): Boolean = synchronized(lock) { id !in pending }

    /** Writes every pending edit, delete and changed preference now (blocking: not for the main thread). */
    fun flush() {
        val written = synchronized(writeLock) {
            applyPendingDeletes()
            writePrefsIfDirty()
            writePending()
        }
        if (written.isNotEmpty()) scope.launch(dispatcher) { refreshDerived(written) }
    }

    /**
     * The same without blocking the caller: on [targetScope] (e.g. `MonoApp.persistScope`, which outlives this
     * repository's owner), else on this repository's [dispatcher].
     */
    fun flushAsync(targetScope: CoroutineScope? = null) {
        if (synchronized(lock) { pending.isEmpty() && pendingDeletes.isEmpty() && !prefsDirty && pendingPrefsOps.isEmpty() }) return
        val block: suspend CoroutineScope.() -> Unit = {
            val written = synchronized(writeLock) {
                applyPendingDeletes()
                writePrefsIfDirty()
                writePending()
            }
            if (written.isNotEmpty()) refreshDerived(written)
        }
        if (targetScope != null) targetScope.launch(block = block) else scope.launch(dispatcher, block = block)
    }

    /** Call with [writeLock] held. Executes any queued file deletes whose note has not been restored since. */
    private fun applyPendingDeletes() {
        val batch = synchronized(lock) {
            if (pendingDeletes.isEmpty()) return
            HashMap(pendingDeletes)
        }
        batch.forEach { (id, gen) -> executeDelete(id, gen) }
    }

    /** Call with both [writeLock] and [lock] held. Drops version tracking once no write/delete for [id] is in flight. */
    private fun pruneIfSettled(id: String) {
        if (id !in pending && id !in pendingDeletes && id !in pendingInitial) {
            versions.remove(id)
            writtenVersion.remove(id)
        }
    }

    /** Call with [writeLock] held. Deletes [id] if [gen] is still the latest state, then prunes in-flight tracking. */
    private fun executeDelete(id: String, gen: Long) {
        val stillDeleted = synchronized(lock) { id in deleted && versions[id] == gen }
        if (stillDeleted) {
            store.delete(id)
            writtenVersion[id] = maxOf(writtenVersion[id] ?: 0L, gen)
        }
        synchronized(lock) {
            if (pendingDeletes[id] == gen) pendingDeletes.remove(id)
            if (versions[id] == gen) pruneIfSettled(id)
        }
    }

    /** Call with [writeLock] held. Clears settled in-flight state and deletes [id] if deleted while the write ran. */
    private fun finishWrite(id: String, text: String, gen: Long) {
        val deleteGen = synchronized(lock) {
            if (pending[id] === text && versions[id] == gen) {
                pending.remove(id)
                pruneIfSettled(id)
            }
            if (id in deleted) versions[id] else null
        }
        if (deleteGen != null) {
            store.delete(id)
            writtenVersion[id] = maxOf(writtenVersion[id] ?: 0L, deleteGen)
            synchronized(lock) {
                if (pendingDeletes[id] == deleteGen) pendingDeletes.remove(id)
                if (versions[id] == deleteGen) pruneIfSettled(id)
            }
        }
    }

    /** Call with [writeLock] held. Returns what was written; a failed write stays pending for the next try. */
    private fun writePending(): Map<String, String> {
        val batch = synchronized(lock) {
            pending.entries.map { (id, text) -> Triple(id, text, versions[id] ?: 0L) }
        }
        val written = HashMap<String, String>()
        batch.forEach { (id, text, gen) ->
            val already = writtenVersion[id] ?: 0L
            if (gen > 0L && gen <= already) {
                synchronized(lock) {
                    if (pending[id] === text && versions[id] == gen) {
                        pending.remove(id)
                        pruneIfSettled(id)
                    }
                }
                return@forEach
            }
            // Deleted or superseded since the copy was taken: that newer state wins.
            if (synchronized(lock) { pending[id] !== text || versions[id] != gen }) return@forEach
            if (!store.write(id, text)) return@forEach
            if (gen > 0L) writtenVersion[id] = gen
            finishWrite(id, text, gen)
            written[id] = text
        }
        return written
    }

    /** Call with [writeLock] held. */
    private fun writePrefsIfDirty() {
        if (synchronized(lock) { !prefsLoaded && (prefsDirty || pendingPrefsOps.isNotEmpty()) }) {
            loadPrefs()
        }
        val next = synchronized(lock) {
            if (!prefsLoaded || !prefsDirty) return
            prefsDirty = false
            _prefs.value
        }
        if (!store.writePrefs(next)) synchronized(lock) { prefsDirty = true }
    }

    /** Tags and search keys of the written texts (unless the note changed again meanwhile: its next write does it). */
    private fun refreshDerived(texts: Map<String, String>) {
        val derived = texts.mapValues { (_, text) -> NoteText.tags(text) to NoteText.searchKey(text) }
        _notes.update { list ->
            list.map { meta ->
                val d = derived[meta.id]
                if (d == null || synchronized(lock) { meta.id in pending }) meta else meta.copy(tags = d.first, searchKey = d.second)
            }
        }
    }

    fun delete(id: String) {
        val gen = synchronized(lock) {
            pending.remove(id)
            cache.remove(id)
            deleted.add(id)
            (++nextGen).also {
                versions[id] = it
                pendingDeletes[id] = it
            }
        }
        _notes.update { list -> list.filterNot { it.id == id } }
        updatePrefs { it.withPinned(id, false) }
        scope.launch(dispatcher) {
            synchronized(writeLock) { executeDelete(id, gen) }
        }
    }

    /**
     * Reads [id]'s text (for Undo) and deletes the note on the repository's [scope], so leaving the UI while an
     * uncached note is being read from disk never cancels the delete.
     */
    fun deleteForUndo(id: String): Deferred<String> {
        val cached = readCached(id)
        if (cached != null) {
            delete(id)
            return CompletableDeferred(cached)
        }
        return scope.async(dispatcher) {
            val text = read(id)
            delete(id)
            text
        }
    }

    /**
     * Brings a deleted note back with its text (the "Undo" of a delete); [modified] keeps its place in the list. The file
     * is written on [dispatcher].
     */
    fun restore(id: String, text: String, modified: Long = clock(), pinned: Boolean = false) {
        if (!store.isValidId(id)) return
        synchronized(lock) {
            deleted.remove(id)
            pendingDeletes.remove(id)
            pending[id] = text
            cache[id] = text
            versions[id] = ++nextGen
        }
        _notes.update { list -> (list.filterNot { it.id == id } + NoteMeta.of(id, text, modified)).sortedByDescending { it.modified } }
        if (pinned) updatePrefs { it.withPinned(id, true) }
        flushAsync()
    }

    fun setPinned(id: String, pinned: Boolean) = updatePrefs { it.withPinned(id, pinned) }

    fun setSort(sort: NoteSort) = updatePrefs { it.withSort(sort) }

    private fun updatePrefs(change: (NotesPrefs) -> NotesPrefs) {
        var needsLoad = false
        synchronized(lock) {
            if (!prefsLoaded) {
                // Keep UI responsive without blocking on disk; the op will be replayed onto disk prefs on [dispatcher].
                pendingPrefsOps.add(change)
                _prefs.value = change(_prefs.value)
                needsLoad = true
            } else {
                val next = change(_prefs.value)
                if (next == _prefs.value) return
                _prefs.value = next
                prefsDirty = true
            }
        }
        scope.launch(dispatcher) {
            if (needsLoad) loadPrefs()
            synchronized(writeLock) { writePrefsIfDirty() }
        }
    }

    /** Creates a note for each of [texts] (import); returns the new ids. Blocking: file writes, call off the main thread. */
    fun importTexts(texts: List<String>): List<String> = texts.map { create(it) }

    /** Every non-blank note as (title, text), most recently edited first, pending edits included (blocking; export). */
    fun exportable(): List<Pair<String, String>> {
        flush()
        val texts = store.readAllNonBlank()
        return _notes.value.mapNotNull { meta -> texts[meta.id]?.let { meta.title to it } }
    }

    /** The text of every non-blank note (blocking; used to skip duplicates on import). */
    fun allTexts(): Collection<String> {
        flush()
        return store.readAllNonBlank().values
    }

    /** Deletes a note that was left blank (nobody wants an empty entry in the list). Never blocks on disk I/O. */
    fun discardIfBlank(id: String) {
        val pendingText = synchronized(lock) { pending[id] }
        if (pendingText != null) {
            if (pendingText.isBlank()) delete(id)
            return
        }
        val meta = _notes.value.firstOrNull { it.id == id }
        if (meta != null) {
            if (meta.blank) delete(id)
            return
        }
        if (loaded) return // unsaved draft that never existed
        scope.launch(dispatcher) {
            if (read(id).isBlank()) delete(id)
        }
    }

    /** Appends a page link to the most recently edited note (a new note when there is none). Returns the note id. */
    fun appendPage(pageTitle: String, url: String): String {
        // Before the background read has finished the list may still be empty: ask the files, not a new note.
        val id = _notes.value.firstOrNull()?.id ?: newestOnDiskBeforeLoad() ?: create()
        val current = read(id)
        val next = NoteText.appendPage(current, pageTitle, url)
        if (NoteText.fits(current, next)) save(id, next)
        return id
    }

    /** Off-main variant of [appendPage] for UI actions. */
    suspend fun appendPageAsync(pageTitle: String, url: String): String = withContext(dispatcher) { appendPage(pageTitle, url) }

    /** Appends selected text (a quote with its page) to the most recently edited note. Returns the note id. */
    fun appendQuote(quote: String, pageTitle: String, url: String): String {
        val id = _notes.value.firstOrNull()?.id ?: newestOnDiskBeforeLoad() ?: create()
        val current = read(id)
        val next = NoteText.appendQuote(current, quote, pageTitle, url)
        if (NoteText.fits(current, next)) save(id, next)
        return id
    }

    /** Off-main variant of [appendQuote] for UI actions. */
    suspend fun appendQuoteAsync(quote: String, pageTitle: String, url: String): String = withContext(dispatcher) { appendQuote(quote, pageTitle, url) }

    private fun newestOnDiskBeforeLoad(): String? {
        if (loaded) return null
        val gone = synchronized(lock) { HashSet(deleted) }
        return store.list().firstOrNull { it.id !in gone }?.id
    }

    private val _synced = MutableSharedFlow<Set<String>>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Ids of notes whose text a sync has just replaced (an open editor shows the new text). */
    val synced: SharedFlow<Set<String>> = _synced.asSharedFlow()

    /**
     * Sync: every non-blank note (id -> text), pending edits included (blocking; single file pass). Throws when a note
     * cannot be read or written: a note missing here would count as deleted.
     */
    fun snapshot(): Map<String, String> = synchronized(writeLock) {
        flush()
        store.readAllNonBlank(strict = true) + synchronized(lock) { pending.filterValues { it.isNotBlank() } }
    }

    /**
     * Sync: applies what changed from [seen] (a [snapshot]) to [merged] (blocking). A note edited, created or deleted here
     * since [seen] stays as it is; the ids whose incoming change was left out because of that are returned.
     */
    fun applySynced(seen: Map<String, String>, merged: Map<String, String>): Set<String> {
        val skipped = HashSet<String>()
        val written = HashMap<String, String>()
        val removed = HashSet<String>()
        synchronized(writeLock) {
            flush()
            for (id in seen.keys + merged.keys) {
                val wanted = merged[id]
                if (wanted == seen[id] || !store.isValidId(id)) continue
                val onDisk = store.read(id)
                // Decided under [lock]: an edit or a delete that comes later is written after this (it waits for [writeLock]).
                val apply = synchronized(lock) {
                    val current = (pending[id] ?: if (id in pendingDeletes) null else onDisk)?.takeIf { it.isNotBlank() }
                    if (current == wanted) return@synchronized false
                    if (current != seen[id] || id in pending) {
                        skipped.add(id)
                        return@synchronized false
                    }
                    cache.remove(id)
                    if (wanted == null) deleted.add(id) else deleted.remove(id)
                    true
                }
                if (!apply) continue
                if (wanted == null) {
                    store.delete(id)
                    removed.add(id)
                } else if (store.write(id, wanted)) {
                    written[id] = wanted
                } else {
                    skipped.add(id)
                }
            }
        }
        if (written.isEmpty() && removed.isEmpty()) return skipped
        val now = clock()
        val metas = written.map { (id, text) -> metaFor(id, text, now) }
        _notes.update { list ->
            // An edit or a delete made since is already in the list.
            val replaced = synchronized(lock) { (written.keys + removed).filterTo(HashSet()) { it !in pending && (it in removed || it !in deleted) } }
            (list.filterNot { it.id in replaced } + metas.filter { it.id in replaced }).sortedByDescending { it.modified }
        }
        _synced.tryEmit(written.keys + removed)
        return skipped
    }

    internal fun trackedVersionCount(): Int = synchronized(writeLock) {
        synchronized(lock) { versions.size + writtenVersion.size + pendingInitial.size }
    }

    fun titleOf(id: String): String = _notes.value.firstOrNull { it.id == id }?.title.orEmpty()

    private fun metaFor(id: String, text: String, modified: Long = clock()) =
        NoteMeta.of(id, text, modified)

    private companion object {
        const val CACHE_CAP = 32
    }
}
