package com.voluene.monobrowser.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Small persisted value: an observable [state] mirrored to a JSON [file] with atomic writes (see
 * [writeTextAtomically]). Reads happen once at construction; writes go to [dispatcher] and always persist the
 * newest value, so rapid updates never leave an older snapshot on disk. [file] may be null (tests).
 *
 * A file that is there but cannot be read (damaged, or written by a newer version) counts as [lost]: [state] starts from
 * the initial value, and the first write moves the unreadable file to `<name>.damaged` instead of replacing it.
 */
class StateFile<T : Any>(
    private val file: File?,
    initial: T,
    private val decode: (String) -> T?,
    private val encode: (T) -> String,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Read the file on [dispatcher] instead of during construction (data the first frame does not need). [state]
     * starts at the initial value; [value] and [update] read the file right away if it has not been read yet.
     */
    loadInBackground: Boolean = false,
    /** Value already read from [file] earlier in this launch (avoids a duplicate disk read & JSON decode). */
    preloaded: Pair<T, Boolean>? = null,
    /** An ordered scope that outlives [scope] (e.g. `MonoApp.sessionScope`): a change made just before the screen goes is still written. */
    private val writeScope: CoroutineScope? = null,
) {
    /** True when the file existed and was readable at construction (used for "first launch" detection; always false with loadInBackground). */
    val existed: Boolean
    private val _state: MutableStateFlow<T>
    private val lock = Any()
    @Volatile private var loaded = false
    private val writeQueued = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The unreadable file is still in place: the next write moves it aside first. */
    @Volatile private var unreadable = false
    @Volatile private var wasUnreadable = false
    private val damagedFile: File? = file?.let { File(it.parentFile, it.name + ".damaged") }

    private fun read(): T? {
        val source = file?.takeIf { it.isFile } ?: return null
        val value = runCatching { decode(source.readText()) }.getOrNull()
        if (value == null) {
            unreadable = true
            wasUnreadable = true
        }
        return value
    }

    init {
        // A preload that found no usable value reads again here, to tell a missing file from an unreadable one.
        if (preloaded != null && (preloaded.second || file?.isFile != true)) {
            existed = preloaded.second
            _state = MutableStateFlow(preloaded.first)
            loaded = true
        } else if (loadInBackground && file != null) {
            existed = false
            _state = MutableStateFlow(initial)
            scope.launch(dispatcher) { ensureLoaded() }
        } else {
            val value = read()
            existed = value != null
            _state = MutableStateFlow(value ?: initial)
            loaded = true
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            read()?.let { _state.value = it }
            loaded = true
        }
    }

    val state: StateFlow<T> = _state.asStateFlow()
    val value: T get() { ensureLoaded(); return _state.value }

    /** The file was unreadable in this launch, so its data is not in [state] (reads the file if that has not happened yet). */
    val damagedNow: Boolean get() { ensureLoaded(); return wasUnreadable }

    /** Data of this file was lost, now or in an earlier launch, and nobody has made up for it yet (see [lossHandled]). */
    val lost: Boolean get() { ensureLoaded(); return unreadable || damagedFile?.exists() == true }

    /** The lost data was brought back from elsewhere (sync). The unreadable file stays, under another name. */
    fun lossHandled() = synchronized(lock) {
        val moved = damagedFile?.takeIf { it.exists() } ?: return@synchronized
        moved.renameTo(File(moved.parentFile, moved.name + ".old"))
        Unit
    }

    fun update(transform: (T) -> T) {
        ensureLoaded()
        var changed = false
        _state.update { before ->
            val after = transform(before)
            changed = after != before
            after
        }
        if (changed) persist()
    }

    private fun persist() {
        val target = file ?: return
        if (!writeQueued.compareAndSet(false, true)) return // the write already queued takes this value as well
        val write = {
            writeQueued.set(false)
            synchronized(lock) {
                if (unreadable && damagedFile != null) {
                    damagedFile.delete()
                    target.renameTo(damagedFile)
                    unreadable = false
                }
                runCatching { writeTextAtomically(target, encode(_state.value)) }
            }
            Unit
        }
        if (writeScope != null) writeScope.launch { write() } else scope.launch(dispatcher) { write() }
    }
}
