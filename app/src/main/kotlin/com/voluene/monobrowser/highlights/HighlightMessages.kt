package com.voluene.monobrowser.highlights

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** What the page's script answers to "highlight the selection" ([HighlightScript]); everything from the page is validated here. */
sealed interface HighlightCapture {
    data class Ok(val quote: String, val prefix: String, val suffix: String) : HighlightCapture
    data class Failed(val reason: Reason) : HighlightCapture
    enum class Reason { EMPTY, UNSUPPORTED, TOO_LONG, EDITABLE, UNKNOWN }
}

/** Messages between the app and the page's script. Pure, unit-tested; pages post anything, so every field is checked. */
object HighlightMessages {
    private const val MAX_MESSAGE = 8_000
    private val json = Json { ignoreUnknownKeys = true }
    private val WS = Regex("\\s+")

    /**
     * The result of `evaluateJavascript` for `__monoHl.fromSelection(id)`: `null` when the script is missing, otherwise a JS
     * string (JSON-quoted by the WebView) holding `{"ok":true,"q":..,"p":..,"s":..}` or `{"ok":false,"e":"reason"}`.
     */
    fun parseCapture(raw: String?): HighlightCapture {
        val unknown = HighlightCapture.Failed(HighlightCapture.Reason.UNKNOWN)
        if (raw == null || raw.length > MAX_MESSAGE * 4) return unknown
        val obj = runCatching {
            val first = json.parseToJsonElement(raw)
            val text = (first as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return unknown
            json.parseToJsonElement(text).jsonObject
        }.getOrNull() ?: return unknown
        if (obj.bool("ok") != true) {
            val reason = when (obj.str("e")) {
                "empty" -> HighlightCapture.Reason.EMPTY
                "unsupported" -> HighlightCapture.Reason.UNSUPPORTED
                "long" -> HighlightCapture.Reason.TOO_LONG
                "editable" -> HighlightCapture.Reason.EDITABLE
                else -> HighlightCapture.Reason.UNKNOWN
            }
            return HighlightCapture.Failed(reason)
        }
        val quote = HighlightOps.collapse(obj.str("q").orEmpty())
        if (quote.isEmpty()) return HighlightCapture.Failed(HighlightCapture.Reason.EMPTY)
        if (quote.length > HighlightOps.MAX_QUOTE) return HighlightCapture.Failed(HighlightCapture.Reason.TOO_LONG)
        return HighlightCapture.Ok(
            quote,
            obj.str("p").orEmpty().replace(WS, " ").takeLast(HighlightOps.MAX_CONTEXT),
            obj.str("s").orEmpty().replace(WS, " ").take(HighlightOps.MAX_CONTEXT),
        )
    }

    /** A tap on a highlight (`{"t":"tap","id":".."}`): the id, or null for anything else. */
    fun parseTap(message: String?): String? {
        if (message == null || message.length > MAX_MESSAGE) return null
        val obj = runCatching { json.parseToJsonElement(message).jsonObject }.getOrNull() ?: return null
        if (obj.str("t") != "tap") return null
        return obj.str("id")?.takeIf(HighlightIds::isValid)
    }

    /** [text] as a JavaScript string literal. */
    fun jsString(text: String): String = JsonPrimitive(text).toString()

    /** The call that makes the page show [highlights] (and nothing else): `__monoHl.apply("<json>")`. */
    fun applyCall(highlights: List<Highlight>): String {
        val list = highlights.joinToString(",", "[", "]") { h ->
            JsonObject(
                mapOf(
                    "i" to JsonPrimitive(h.id), "q" to JsonPrimitive(h.quote), "p" to JsonPrimitive(h.prefix), "s" to JsonPrimitive(h.suffix),
                    "n" to JsonPrimitive(h.note.isNotBlank()),
                ),
            ).toString()
        }
        return "window.__monoHl&&window.__monoHl.apply(${jsString(list)})"
    }

    /** A call on the script for a highlight id (ids are validated, so they cannot break out of the string). */
    fun call(function: String, id: String, vararg extra: String): String {
        require(HighlightIds.isValid(id))
        return "window.__monoHl&&window.__monoHl.$function(\"$id\"${extra.joinToString("") { ",$it" }})"
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
}
