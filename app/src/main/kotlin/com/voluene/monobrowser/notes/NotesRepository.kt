package com.voluene.monobrowser.notes

import com.voluene.monobrowser.util.writeTextAtomically
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
) {
    companion object {
        fun of(id: String, text: String, modified: Long) =
            NoteMeta(id, NoteText.title(text), NoteText.preview(text), modified, NoteText.tags(text), NoteText.searchKey(text))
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

    fun readAllNonBlank(): Map<String, String> =
        dir.listFiles { file -> file.isFile && file.name.endsWith(EXTENSION) }.orEmpty()
            .mapNotNull { file ->
                val id = file.name.removeSuffix(EXTENSION)
                if (!isValidId(id)) return@mapNotNull null
                val text = runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                id to text
            }
            .toMap()

    fun read(id: String): String? =
        if (!isValidId(id)) null else runCatching { File(dir, id + EXTENSION).readText() }.getOrNull()

    fun write(id: String, text: String): Boolean {
        if (!isValidId(id)) return false
        return runCatching { writeTextAtomically(File(dir, id + EXTENSION), NoteText.clamp(text)) }.isSuccess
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

    private val pending = HashMap<String, String>()
    private val lock = Any()
    private var writeJob: Job? = null

    /** Notes deleted while the background read may still be running (it must not bring them back). */
    private val deletedEarly = HashSet<String>()

    /** The note files have been read into [notes] (at once without [loadInBackground]). */
    @Volatile private var loaded = !loadInBackground

    init {
        // After every field above: the read may run on another thread before the constructor returns.
        if (!loadInBackground) _prefs.value = store.readPrefs()
        if (loadInBackground) scope.launch(dispatcher) {
            _prefs.update { current -> if (current == NotesPrefs()) store.readPrefs() else current }
            val loaded = store.list()
            _notes.update { current ->
                val known = current.mapTo(HashSet()) { it.id }
                val gone = synchronized(lock) { HashSet(deletedEarly) }
                (current + loaded.filter { it.id !in known && it.id !in gone }).sortedByDescending { it.modified }
            }
            this@NotesRepository.loaded = true
        }
    }


    /** Creates an empty note (the file is written right away so it survives a crash) and returns its id. */
    fun create(initial: String = ""): String {
        val id = store.newId()
        store.write(id, initial)
        _notes.update { listOf(metaFor(id, initial)) + it }
        return id
    }

    fun read(id: String): String = synchronized(lock) { pending[id] } ?: store.read(id).orEmpty()

    /** Updates the list immediately; the file follows after the debounce. */
    fun save(id: String, text: String) {
        val clamped = NoteText.clamp(text)
        synchronized(lock) { pending[id] = clamped }
        // Per keystroke only the cheap parts (title, preview); tags and the search key of a long note are worked out
        // with the debounced write, off the main thread (see [refreshDerived]).
        val modified = clock()
        _notes.update { list ->
            val old = list.firstOrNull { it.id == id }
            listOf(
                NoteMeta(id, NoteText.title(clamped), NoteText.preview(clamped), modified, old?.tags.orEmpty(), old?.searchKey.orEmpty()),
            ) + list.filterNot { it.id == id }
        }
        writeJob?.cancel()
        writeJob = scope.launch(dispatcher) {
            delay(debounceMs)
            flush()
        }
    }

    /** Writes every pending edit now (blocking; called from background sync/debounce and tests). */
    fun flush() {
        val batch = synchronized(lock) { HashMap(pending).also { pending.clear() } }
        batch.forEach { (id, text) -> store.write(id, text) }
        if (batch.isNotEmpty()) scope.launch(dispatcher) { refreshDerived(batch) }
    }

    /** Drains pending edits without blocking the caller and writes them on [targetScope] (e.g. `MonoApp.persistScope`). */
    fun flushAsync(targetScope: CoroutineScope = scope) {
        val batch = synchronized(lock) {
            if (pending.isEmpty()) return
            HashMap(pending).also { pending.clear() }
        }
        targetScope.launch {
            batch.forEach { (id, text) -> store.write(id, text) }
            refreshDerived(batch)
        }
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
        synchronized(lock) {
            pending.remove(id)
            deletedEarly.add(id)
        }
        store.delete(id)
        _notes.update { list -> list.filterNot { it.id == id } }
        if (_prefs.value.isPinned(id)) setPrefs(_prefs.value.withPinned(id, false))
    }

    /** Brings a deleted note back with its text (the "Undo" of a delete); [modified] keeps its place in the list. */
    fun restore(id: String, text: String, modified: Long = clock(), pinned: Boolean = false) {
        if (!store.isValidId(id)) return
        synchronized(lock) { deletedEarly.remove(id); pending.remove(id) }
        store.write(id, text)
        val clamped = NoteText.clamp(text)
        _notes.update { list -> (list.filterNot { it.id == id } + NoteMeta.of(id, clamped, modified)).sortedByDescending { it.modified } }
        if (pinned) setPrefs(_prefs.value.withPinned(id, true))
    }

    fun setPinned(id: String, pinned: Boolean) = setPrefs(_prefs.value.withPinned(id, pinned))

    fun setSort(sort: NoteSort) = setPrefs(_prefs.value.withSort(sort))

    private fun setPrefs(next: NotesPrefs) {
        if (next == _prefs.value) return
        _prefs.value = next
        scope.launch(dispatcher) { store.writePrefs(next) }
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

    /** Deletes a note that was left blank (nobody wants an empty entry in the list). */
    fun discardIfBlank(id: String) {
        if (read(id).isBlank()) delete(id)
    }

    /** Appends a page link to the most recently edited note (a new note when there is none). Returns the note id. */
    fun appendPage(pageTitle: String, url: String): String {
        // Before the background read has finished the list may still be empty: ask the files, not a new note.
        val id = _notes.value.firstOrNull()?.id ?: newestOnDiskBeforeLoad() ?: create()
        save(id, NoteText.appendPage(read(id), pageTitle, url))
        return id
    }

    /** Appends selected text (a quote with its page) to the most recently edited note. Returns the note id. */
    fun appendQuote(quote: String, pageTitle: String, url: String): String {
        val id = _notes.value.firstOrNull()?.id ?: newestOnDiskBeforeLoad() ?: create()
        save(id, NoteText.appendQuote(read(id), quote, pageTitle, url))
        return id
    }

    private fun newestOnDiskBeforeLoad(): String? {
        if (loaded) return null
        val gone = synchronized(lock) { HashSet(deletedEarly) }
        return store.list().firstOrNull { it.id !in gone }?.id
    }

    /** Sync: every non-blank note (id -> text), pending edits included (blocking; single file pass). */
    fun snapshot(): Map<String, String> {
        flush()
        return store.readAllNonBlank()
    }

    /** Sync: makes the notes match [notes] (blocking). A blank note being written right now is never removed. */
    fun applySynced(notes: Map<String, String>) {
        flush()
        notes.forEach { (id, text) -> if (store.isValidId(id) && store.read(id) != text) store.write(id, text) }
        store.list().forEach { meta -> if (meta.id !in notes && !store.read(meta.id).isNullOrBlank()) store.delete(meta.id) }
        _notes.value = store.list()
    }

    fun titleOf(id: String): String = _notes.value.firstOrNull { it.id == id }?.title.orEmpty()

    private fun metaFor(id: String, text: String) =
        NoteMeta.of(id, text, clock())
}
