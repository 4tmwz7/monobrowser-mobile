package com.voluene.monobrowser.elementpicker

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** What the page reports about a tapped element. */
data class PickedElement(
    val chain: List<NodeInfo>,
    /** The chain ends just below `<body>` (it was not cut at [ElementSelector.MAX_CHAIN]): a path from `<body>` is exact. */
    val rooted: Boolean = true,
)

/** Messages between the app and the picker script ([PickerScript]). Pages post anything: every field is checked here. */
object PickerMessages {
    private const val MAX_MESSAGE = 200_000
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * A `{"t":"sel","k":"<token>","r":0|1,"c":[{tag,id,cl,a,n,s},...]}` message: the picked element and its ancestors. Null for anything
     * else, a wrong [token] (the page cannot know it), or an empty / oversized chain.
     */
    fun parseSelection(message: String?, token: String): PickedElement? {
        if (message == null || message.length > MAX_MESSAGE || token.isEmpty()) return null
        val obj = runCatching { json.parseToJsonElement(message).jsonObject }.getOrNull() ?: return null
        if (obj.str("t") != "sel" || obj.str("k") != token) return null
        val arr = obj["c"] as? JsonArray ?: return null
        if (arr.isEmpty() || arr.size > ElementSelector.MAX_CHAIN) return null
        val chain = arr.map { node(it as? JsonObject ?: return null) ?: return null }
        return PickedElement(chain, rooted = (obj["r"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull != 0)
    }

    private fun node(o: JsonObject): NodeInfo? {
        val tag = o.str("tag")?.lowercase()?.takeIf { it.isNotEmpty() && it.length <= 32 } ?: return null
        val classes = (o["cl"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }
            ?.filter { it.length <= 80 }?.take(12).orEmpty()
        val attrs = (o["a"] as? JsonObject)?.let { a ->
            ElementSelector.STABLE_ATTRS.mapNotNull { name -> a.str(name)?.takeIf { it.length <= 120 }?.let { name to it } }.toMap()
        }.orEmpty()
        return NodeInfo(
            tag = tag,
            id = o.str("id")?.takeIf { it.length <= 80 },
            classes = classes,
            attrs = attrs,
            nth = o.int("n")?.coerceIn(1, ElementSelector.MAX_NTH) ?: 1,
            sameTag = o.int("s")?.coerceIn(1, ElementSelector.MAX_NTH) ?: 1,
        )
    }

    /** The result of the script's `test(...)`: the index of the candidate that matches exactly the element, or -1 (also for a missing / malformed answer). */
    fun parseTest(raw: String?, candidates: Int): Int {
        val n = raw?.trim()?.trim('"')?.toIntOrNull() ?: return -1
        return if (n in 0 until candidates) n else -1
    }

    /** [text] as a JavaScript string literal ([JsonPrimitive] escapes quotes, backslashes and control characters). */
    fun jsString(text: String): String = JsonPrimitive(text).toString().replace("<", "\\u003c").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

    /** The candidates as one JS string literal holding a JSON array: the argument of `__monoPick.test(level, json)`. */
    fun candidatesArg(candidates: List<String>): String = jsString(JsonArray(candidates.map(::JsonPrimitive)).toString())

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
}
