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

    @Volatile private var sourceMap: Map<String, String> = emptyMap()

    /** Loaded from disk (until then there is nothing to inject). */
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        io.launch {
            val index = runCatching { json.decodeFromString(ListSerializer(Userscript.serializer()), File(dir, INDEX).readText()) }.getOrDefault(emptyList())
            val sources = index.mapNotNull { s -> runCatching { s.id to File(dir, "${s.id}.user.js").readText() }.getOrNull() }.toMap()
            sourceMap = sources
            _scripts.value = index.filter { it.id in sources }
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
        val existing = _scripts.value.firstOrNull { it.meta.name == meta.name && it.meta.namespace == meta.namespace }
        val script = Userscript(existing?.id ?: UUID.randomUUID().toString(), meta, existing?.enabled ?: true, existing?.addedAt ?: now)
        sourceMap = sourceMap + (script.id to source)
        _scripts.value = if (existing != null) _scripts.value.map { if (it.id == script.id) script else it } else _scripts.value + script
        val list = _scripts.value
        io.launch {
            dir.mkdirs()
            runCatching { writeTextAtomically(File(dir, "${script.id}.user.js"), source) }
            saveIndex(list)
        }
        return script
    }

    fun setEnabled(id: String, enabled: Boolean) {
        _scripts.value = _scripts.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        val list = _scripts.value
        io.launch { saveIndex(list) }
    }

    fun remove(id: String) {
        _scripts.value = _scripts.value.filterNot { it.id == id }
        sourceMap = sourceMap - id
        val list = _scripts.value
        io.launch {
            File(dir, "$id.user.js").delete()
            saveIndex(list)
        }
    }

    /** For a backup: every script with its source. */
    fun export(): List<Pair<Userscript, String>> = _scripts.value.mapNotNull { s -> sourceMap[s.id]?.let { s to it } }

    /** Backup restore: adds / replaces each script (keeps its switch). [replace] removes the others first. */
    fun import(items: List<Pair<Boolean, String>>, replace: Boolean, now: Long = System.currentTimeMillis()) {
        // Parsed by the caller's thread (a backup import runs on IO); one state change and one batch of writes.
        val before = _scripts.value
        var list = if (replace) emptyList() else before
        var sources = if (replace) emptyMap() else sourceMap
        val written = LinkedHashMap<String, String>()
        items.forEach { (enabled, source) ->
            val meta = UserscriptParser.parse(source) ?: return@forEach
            val existing = list.firstOrNull { it.meta.name == meta.name && it.meta.namespace == meta.namespace }
            val script = Userscript(existing?.id ?: UUID.randomUUID().toString(), meta, (existing?.enabled ?: true) && enabled, existing?.addedAt ?: now)
            sources = sources + (script.id to source)
            written[script.id] = source
            list = if (existing != null) list.map { if (it.id == script.id) script else it } else list + script
        }
        val gone = before.map { it.id }.filter { it !in sources }
        sourceMap = sources
        _scripts.value = list
        io.launch {
            dir.mkdirs()
            gone.forEach { File(dir, "$it.user.js").delete() }
            written.forEach { (id, source) -> runCatching { writeTextAtomically(File(dir, "$id.user.js"), source) } }
            saveIndex(list)
        }
    }

    private fun saveIndex(list: List<Userscript>) {
        dir.mkdirs()
        runCatching { writeTextAtomically(File(dir, INDEX), json.encodeToString(ListSerializer(Userscript.serializer()), list)) }
    }

    private companion object {
        const val INDEX = "index.json"
    }
}
