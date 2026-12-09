package com.voluene.monobrowser.ai.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** What the model said in one step: a tool call (one action) or something that is not an action. */
sealed interface ParsedAction {
    /** [tool] is normalized (lower case, `_`); [args] are the call's arguments; [note] is the model's own memo for later steps. */
    data class Call(val tool: String, val args: JsonObject, val note: String?) : ParsedAction

    data class Invalid(val reason: String) : ParsedAction
}

/**
 * Reads the model's reply into one [ParsedAction]. Small models wrap the JSON in prose or code fences, use single or
 * curly quotes, leave keys unquoted, add trailing commas, forget closing brackets: [LenientJson] reads all of that. Only
 * the first object counts (one action per step). It never throws and never executes anything: unknown tools are rejected
 * later, where the tools are known. Pure, unit-tested.
 */
object AgentParser {
    private const val MAX_INPUT = 24_000
    private val NAME_KEYS = listOf("tool", "action", "name", "function", "command", "tool_name")
    private val ARG_KEYS = listOf("args", "arguments", "parameters", "params", "input")

    fun parse(raw: String): ParsedAction {
        val text = raw.take(MAX_INPUT)
        var from = text.indexOf('{')
        if (from < 0) return ParsedAction.Invalid("no JSON object")
        var firstObject: JsonObject? = null
        while (from >= 0) {
            val obj = LenientJson(text).objectAt(from)
            if (obj != null) {
                if (nameOf(obj) != null) return toCall(obj)
                if (firstObject == null) firstObject = obj
            }
            from = text.indexOf('{', from + 1)
        }
        return if (firstObject != null) ParsedAction.Invalid("no \"tool\" in the object") else ParsedAction.Invalid("not valid JSON")
    }

    private fun nameOf(obj: JsonObject): String? {
        for (key in NAME_KEYS) {
            when (val v = obj[key]) {
                is JsonPrimitive -> v.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
                is JsonObject -> nameOf(v)?.let { return it }
                else -> Unit
            }
        }
        return null
    }

    private fun toCall(obj: JsonObject): ParsedAction {
        // {"action":{"tool":"x",...}}: the inner object is the call.
        val inner = NAME_KEYS.firstNotNullOfOrNull { (obj[it] as? JsonObject)?.takeIf { o -> nameOf(o) != null } }
        if (inner != null) return toCall(inner)
        val name = normalizeTool(nameOf(obj) ?: return ParsedAction.Invalid("no tool"))
        val merged = LinkedHashMap<String, JsonElement>()
        for ((key, value) in obj) if (key !in NAME_KEYS && key != "note") merged[key] = value
        for (key in ARG_KEYS) (obj[key] as? JsonObject)?.let { merged.remove(key); merged.putAll(it) }
        val note = (obj["note"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return ParsedAction.Call(name, JsonObject(merged), note)
    }

    /** `Read-Tab`, `read tab()` and `read_tab` are one tool. */
    fun normalizeTool(name: String): String =
        name.trim().lowercase().removeSuffix("()").replace(Regex("[\\s-]+"), "_").trim('_')
}

/**
 * A forgiving JSON reader for model output: double, single and curly quotes, unquoted keys, bare words, trailing and
 * missing commas, raw line breaks in strings, a quote inside a string that was not escaped, and an object, array or
 * string cut off at the end. Always terminates; nesting is limited.
 */
internal class LenientJson(private val s: String) {
    private var i = 0
    private var depth = 0

    /** The object starting at the `{` at [start], or null when what is there does not read as one. */
    fun objectAt(start: Int): JsonObject? {
        i = start
        depth = 0
        return runCatching { value() as? JsonObject }.getOrNull()
    }

    private fun ws() {
        while (i < s.length && (s[i].isWhitespace() || s[i] == ' ')) i++
    }

    private fun value(): JsonElement {
        ws()
        if (i >= s.length) return JsonNull
        return when (val c = s[i]) {
            '{' -> obj()
            '[' -> arr()
            in QUOTES -> JsonPrimitive(string(c))
            else -> bare()
        }
    }

    private fun obj(): JsonObject {
        i++ // {
        if (++depth > MAX_DEPTH) throw IllegalStateException("deep")
        val map = LinkedHashMap<String, JsonElement>()
        while (true) {
            ws()
            if (i >= s.length) break
            val c = s[i]
            if (c == '}') { i++; break }
            if (c == ',' || c == ';') { i++; continue }
            val key = if (c in QUOTES) string(c) else bareKey()
            if (key.isEmpty() && (i >= s.length || s[i] !in ":=")) { i++; continue }
            ws()
            if (i < s.length && (s[i] == ':' || s[i] == '=')) i++ else { map[key] = JsonNull; continue }
            map[key] = value()
        }
        depth--
        return JsonObject(map)
    }

    private fun arr(): JsonArray {
        i++ // [
        if (++depth > MAX_DEPTH) throw IllegalStateException("deep")
        val list = ArrayList<JsonElement>()
        while (true) {
            ws()
            if (i >= s.length) break
            val c = s[i]
            if (c == ']') { i++; break }
            if (c == ',') { i++; continue }
            if (c == '}') break // a stray closing brace: the enclosing object ends here
            list.add(value())
        }
        depth--
        return JsonArray(list)
    }

    private fun bareKey(): String {
        val start = i
        while (i < s.length && s[i] != ':' && s[i] != '=' && s[i] != ',' && s[i] != '}' && !s[i].isWhitespace()) i++
        return s.substring(start, i)
    }

    /** `true`, `42`, `null` or a word: read up to the next separator. */
    private fun bare(): JsonElement {
        val start = i
        while (i < s.length && s[i] != ',' && s[i] != '}' && s[i] != ']' && s[i] != '\n') i++
        val word = s.substring(start, i).trim()
        if (word.isEmpty()) { i++; return JsonNull }
        return when {
            word == "null" -> JsonNull
            word == "true" -> JsonPrimitive(true)
            word == "false" -> JsonPrimitive(false)
            NUMBER.matches(word) -> JsonPrimitive(word.toLongOrNull() ?: word.toDoubleOrNull() ?: 0)
            else -> JsonPrimitive(word)
        }
    }

    private fun string(open: Char): String {
        i++ // opening quote
        val out = StringBuilder()
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                i++
                when (val e = s[i]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> Unit
                    'b', 'f' -> Unit
                    'u' -> {
                        val hex = s.substring(i + 1, minOf(i + 5, s.length))
                        val code = hex.takeIf { it.length == 4 }?.toIntOrNull(16)
                        if (code != null) { out.append(code.toChar()); i += 4 } else out.append('u')
                    }
                    else -> out.append(e)
                }
                i++
                continue
            }
            if (closes(open, c) && endsHere()) { i++; return out.toString() }
            out.append(c)
            i++
        }
        return out.toString() // cut off: what there is
    }

    private fun closes(open: Char, c: Char): Boolean = when (open) {
        '"', '“', '”', '„' -> c == '"' || c == '”' || c == '“'
        '\'', '‘', '’' -> c == '\'' || c == '’' || c == '‘'
        else -> c == open
    }

    /** A quote closes the string only when what follows could follow a string; otherwise it is part of the text. */
    private fun endsHere(): Boolean {
        var j = i + 1
        var newline = false
        while (j < s.length && (s[j] == ' ' || s[j] == '\t' || s[j] == '\n' || s[j] == '\r')) { if (s[j] == '\n') newline = true; j++ }
        // A new line that starts with a quote is the next key (a comma was forgotten).
        return j >= s.length || s[j] in ",}]:;=" || (newline && s[j] in QUOTES)
    }

    private companion object {
        const val MAX_DEPTH = 24
        const val QUOTES = "\"'“”„‘’"
        val NUMBER = Regex("-?\\d+(\\.\\d+)?")
    }
}

// --- Lenient reading of a call's arguments (the model sends "3" for 3, a single id for a list ...) ---

internal fun JsonObject.str(vararg keys: String): String? {
    for (key in keys) {
        val v = this[key] as? JsonPrimitive ?: continue
        if (v is JsonNull) continue
        v.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    }
    return null
}

internal fun JsonObject.long(vararg keys: String): Long? {
    for (key in keys) {
        val v = this[key] as? JsonPrimitive ?: continue
        v.longOrNull?.let { return it }
        v.contentOrNull?.trim()?.removePrefix("#")?.toLongOrNull()?.let { return it }
        v.contentOrNull?.trim()?.toDoubleOrNull()?.let { return it.toLong() }
    }
    return null
}

internal fun JsonObject.bool(key: String): Boolean? {
    val v = this[key] as? JsonPrimitive ?: return null
    return v.booleanOrNull ?: when (v.contentOrNull?.trim()?.lowercase()) {
        "true", "yes", "1", "all" -> true
        "false", "no", "0" -> false
        else -> null
    }
}

/** A list of ids: `[1,2]`, `["1","2"]`, `"1, 2"` or `3`. */
internal fun JsonObject.longs(vararg keys: String): List<Long> {
    for (key in keys) {
        val v = this[key] ?: continue
        val out = when (v) {
            is JsonArray -> v.mapNotNull { e -> (e as? JsonPrimitive)?.let { p -> p.longOrNull ?: p.contentOrNull?.trim()?.removePrefix("#")?.toLongOrNull() } }
            is JsonPrimitive -> v.contentOrNull.orEmpty().split(Regex("[,;\\s]+")).mapNotNull { it.removePrefix("#").toLongOrNull() }
            else -> emptyList()
        }
        if (out.isNotEmpty()) return out.distinct()
    }
    return emptyList()
}
