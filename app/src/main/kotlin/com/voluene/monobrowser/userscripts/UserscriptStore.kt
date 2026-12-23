package com.voluene.monobrowser.userscripts

import com.voluene.monobrowser.util.writeTextAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Userscripts on disk: `files/userscripts/index.json` (metadata + switches, in order) and `<id>.user.js` (the source).
 * Loaded once on [io]; every change rewrites the index atomically on [io]. [scripts] and [sources] are read on the
 * main thread (sources are kept in memory: scripts are small and injected into every page).
 */
class UserscriptStore(private val dir: File, private val io: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _scripts = MutableStateFlow<List<Userscript>>(emptyList())
    val scripts: StateFlow<List<Userscript>> = _scripts.asStateFlow()

    /** What the scripts keep themselves (`GM_setValue`). */
    val values = UserscriptValues(dir, io)

    @Volatile private var sourceMap: Map<String, String> = emptyMap()

    /** Guards changes of [scripts] and [sourceMap]: the start-up load arrives on another thread than the user's changes. */
    private val lock = Any()
    /** A restore that replaces everything came before the stored scripts were loaded. */
    private var dropStored = false

    /** Loaded from disk (until then there is nothing to inject). */
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        io.launch {
            val stored = runCatching { json.decodeFromString(ListSerializer(Userscript.serializer()), File(dir, INDEX).readText()) }.getOrDefault(emptyList())
            val sources = stored.mapNotNull { s -> runCatching { s.id to File(dir, "${s.id}.user.js").readText() }.getOrNull() }.toMap()
            // The metadata is read from the source again: the index may be from a version that knew less of it.
            val index = stored.map { s -> sources[s.id]?.let(UserscriptParser::parse)?.let { s.copy(meta = it) } ?: s }
            synchronized(lock) {
                // Scripts added before this finished win over what was stored under the same name.
                val added = _scripts.value
                val names = added.map { it.meta.name to it.meta.namespace }.toSet()
                val (kept, replaced) = index.filter { it.id in sources }.partition { !dropStored && (it.meta.name to it.meta.namespace) !in names }
                sourceMap = sources - replaced.map { it.id }.toSet() + sourceMap
                _scripts.value = kept + added
                replaced.forEach { File(dir, "${it.id}.user.js").delete() }
            }
            _loaded.value = true
        }
    }

    fun source(id: String): String? = sourceMap[id]

    /** Enabled scripts with their sources, in order. */
    fun enabled(): List<Pair<Userscript, String>> = _scripts.value.filter { it.enabled }.mapNotNull { s -> sourceMap[s.id]?.let { s to it } }

    /**
     * Adds (or, same @name + @namespace, replaces) a script from its source. Returns null when the source is not a
     * userscript (no metadata block, name, or match / include).
     */
    fun add(source: String, now: Long = System.currentTimeMillis()): Userscript? {
        val meta = UserscriptParser.parse(source) ?: return null
        val script = synchronized(lock) {
            val existing = _scripts.value.firstOrNull { it.meta.name == meta.name && it.meta.namespace == meta.namespace }
            val script = Userscript(existing?.id ?: UUID.randomUUID().toString(), meta, existing?.enabled ?: true, existing?.addedAt ?: now, existing?.allowedHosts.orEmpty())
            sourceMap = sourceMap + (script.id to source)
            _scripts.value = if (existing != null) _scripts.value.map { if (it.id == script.id) script else it } else _scripts.value + script
            script
        }
        io.launch {
            dir.mkdirs()
            runCatching { writeTextAtomically(File(dir, "${script.id}.user.js"), source) }
            saveIndex()
        }
        return script
    }

    fun setEnabled(id: String, enabled: Boolean) {
        synchronized(lock) { _scripts.value = _scripts.value.map { if (it.id == id) it.copy(enabled = enabled) else it } }
        io.launch { saveIndex() }
    }

    /** The user lets the script's requests go to [host]. */
    fun allowHost(id: String, host: String) {
        synchronized(lock) {
            _scripts.value = _scripts.value.map { if (it.id == id) it.copy(allowedHosts = (it.allowedHosts + host).distinct()) else it }
        }
        io.launch { saveIndex() }
    }

    fun remove(id: String) {
        values.forget(id)
        synchronized(lock) {
            _scripts.value = _scripts.value.filterNot { it.id == id }
            sourceMap = sourceMap - id
        }
        io.launch {
            File(dir, "$id.user.js").delete()
            saveIndex()
        }
    }

    /** For a backup: every script with its source. */
    fun export(): List<Pair<Userscript, String>> = _scripts.value.mapNotNull { s -> sourceMap[s.id]?.let { s to it } }

    /** Backup restore: adds / replaces each script (keeps its switch). [replace] removes the others first. */
    fun import(items: List<Pair<Boolean, String>>, replace: Boolean, now: Long = System.currentTimeMillis()) {
        // Parsed by the caller's thread (a backup import runs on IO); one state change and one batch of writes.
        val written = LinkedHashMap<String, String>()
        val gone = synchronized(lock) { importLocked(items, replace, now, written) }
        io.launch {
            dir.mkdirs()
            gone.forEach { File(dir, "$it.user.js").delete() }
            gone.forEach(values::forget)
            written.forEach { (id, source) -> runCatching { writeTextAtomically(File(dir, "$id.user.js"), source) } }
            saveIndex()
        }
    }

    /** Call with [lock] held. Fills [written] with the files to write; returns the ids of the scripts that go. */
    private fun importLocked(items: List<Pair<Boolean, String>>, replace: Boolean, now: Long, written: MutableMap<String, String>): List<String> {
        if (replace && !_loaded.value) dropStored = true
        val before = _scripts.value
        var list = if (replace) emptyList() else before
        var sources = if (replace) emptyMap() else sourceMap
        items.forEach { (enabled, source) ->
            val meta = UserscriptParser.parse(source) ?: return@forEach
            val existing = list.firstOrNull { it.meta.name == meta.name && it.meta.namespace == meta.namespace }
            // The same script as before a replacing restore keeps its id, and with it what it stored.
            val known = existing ?: before.firstOrNull { it.meta.name == meta.name && it.meta.namespace == meta.namespace }
            val script = Userscript(
                known?.id ?: UUID.randomUUID().toString(), meta, (existing?.enabled ?: true) && enabled, existing?.addedAt ?: now, known?.allowedHosts.orEmpty(),
            )
            sources = sources + (script.id to source)
            written[script.id] = source
            list = if (existing != null) list.map { if (it.id == script.id) script else it } else list + script
        }
        sourceMap = sources
        _scripts.value = list
        return before.map { it.id }.filter { it !in sources }
    }

    /** Writes the newest list; runs on [io], so never before the start-up load has put the stored scripts in it. */
    private fun saveIndex() {
        val list = _scripts.value
        dir.mkdirs()
        runCatching { writeTextAtomically(File(dir, INDEX), json.encodeToString(ListSerializer(Userscript.serializer()), list)) }
    }

    private companion object {
        const val INDEX = "index.json"
    }
}
