package com.voluene.monobrowser.userscripts

import com.voluene.monobrowser.util.writeTextAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * What scripts keep with `GM_setValue`: one `<script id>.values.json` (key -> JSON text) per script, read when first asked
 * for, written on [io]. A private tab reads the saved values but its changes stay in memory and are gone with the private
 * session ([clearPrivate]). Thread-safe (pages ask from the WebView's bridge thread).
 */
class UserscriptValues(private val dir: File, private val io: CoroutineScope) {
    private val lock = Any()
    private val saved = HashMap<String, Map<String, String>>()

    /** Changes of private tabs over [saved]: script -> key -> value (null = deleted). */
    private val private = HashMap<String, Map<String, String?>>()

    fun get(id: String, key: String, isPrivate: Boolean): String? = synchronized(lock) {
        val over = private[id]?.takeIf { isPrivate }
        if (over != null && key in over) over[key] else load(id)[key]
    }

    fun keys(id: String, isPrivate: Boolean): List<String> = synchronized(lock) { merged(id, isPrivate).keys.toList() }

    /** False when it does not fit any more ([MAX_CHARS] per script). */
    fun set(id: String, key: String, value: String, isPrivate: Boolean): Boolean {
        synchronized(lock) {
            val rest = merged(id, isPrivate) - key
            if (rest.entries.sumOf { it.key.length.toLong() + it.value.length } + key.length + value.length > MAX_CHARS) return false
            if (isPrivate) private[id] = private[id].orEmpty() + (key to value)
            else saved[id] = load(id) + (key to value)
        }
        if (!isPrivate) save(id)
        return true
    }

    fun delete(id: String, key: String, isPrivate: Boolean) {
        synchronized(lock) {
            if (isPrivate) {
                // A "deleted" mark only hides a saved value; a key of the private session alone is simply dropped.
                val over = private[id].orEmpty()
                private[id] = if (key in load(id)) over + (key to null) else over - key
            } else {
                if (key !in load(id)) return
                saved[id] = load(id) - key
            }
        }
        if (!isPrivate) save(id)
    }

    /** The script is gone: so is what it kept. */
    fun forget(id: String) {
        synchronized(lock) {
            saved[id] = emptyMap()
            private.remove(id)
        }
        save(id)
    }

    /** The private session ended. */
    fun clearPrivate() = synchronized(lock) { private.clear() }

    private fun merged(id: String, isPrivate: Boolean): Map<String, String> {
        val base = load(id)
        val over = private[id]?.takeIf { isPrivate } ?: return base
        val out = LinkedHashMap(base)
        for ((key, value) in over) if (value == null) out.remove(key) else out[key] = value
        return out
    }

    private fun load(id: String): Map<String, String> = saved.getOrPut(id) {
        val file = file(id) ?: return@getOrPut emptyMap()
        if (!file.isFile) emptyMap()
        else runCatching { Json.decodeFromString(SERIALIZER, file.readText()) }.getOrDefault(emptyMap())
    }

    /** Writes the newest state (several quick changes become one or two writes of the same file, never an older one last). */
    private fun save(id: String) {
        val file = file(id) ?: return
        synchronized(lock) { if (!pending.add(id)) return }
        io.launch {
            val values = synchronized(lock) {
                pending.remove(id)
                saved[id].orEmpty()
            }
            if (values.isEmpty()) file.delete()
            else runCatching {
                dir.mkdirs()
                writeTextAtomically(file, Json.encodeToString(SERIALIZER, values))
            }
        }
    }

    private val pending = HashSet<String>()

    /** Ids are UUIDs made here; anything else never becomes a file name. */
    private fun file(id: String): File? = id.takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '-' } }?.let { File(dir, "$it.values.json") }

    companion object {
        /** Characters (keys and values together) one script may keep. */
        const val MAX_CHARS = 5_000_000L
        private val SERIALIZER = MapSerializer(String.serializer(), String.serializer())
    }
}
