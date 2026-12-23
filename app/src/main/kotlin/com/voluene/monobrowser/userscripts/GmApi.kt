package com.voluene.monobrowser.userscripts

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Names shared by the page side (see [UserscriptInjector]) and the app side (`UserscriptBridge`) of the GM functions that
 * need the app: stored values and cross-site requests. The two objects are taken by the wrappers and removed from
 * `window` before the page's first script runs; every call also carries the script's secret token, so a page that got hold
 * of an object (in a frame it made) still cannot use it.
 */
object GmApi {
    /** Synchronous object: `values(token, op, key, value)`. */
    const val VALUES = "__monoGmValues"

    /** Message object: requests go out, their results come back to the frame that asked. */
    const val NET = "__monoGmNet"

    /** Runs after the wrappers, before the page: the page never sees the objects. */
    const val HIDE_SCRIPT = "try{delete window.$VALUES;delete window.$NET;}catch(e){}"

    private val VALUE_GRANTS = setOf(
        "GM_getValue", "GM.getValue", "GM_setValue", "GM.setValue", "GM_deleteValue", "GM.deleteValue", "GM_listValues", "GM.listValues",
    )
    private val NET_GRANTS = setOf("GM_xmlhttpRequest", "GM.xmlHttpRequest")

    /** `@grant` values the browser has a function for. */
    val SUPPORTED_GRANTS: Set<String> =
        setOf("none", "GM_addStyle", "GM.addStyle", "GM_info", "GM.info", "GM_log", "GM.log", "unsafeWindow") + VALUE_GRANTS + NET_GRANTS

    fun usesValues(meta: UserscriptMeta): Boolean = meta.grants.any { it in VALUE_GRANTS }
    fun usesRequests(meta: UserscriptMeta): Boolean = meta.grants.any { it in NET_GRANTS }
}

/** Which hosts a script's `GM_xmlhttpRequest` may talk to. Pure, unit-tested. */
object GmConnect {
    /**
     * The page's own host always; otherwise the host (or a parent domain of it) must be named by `@connect` or by the user
     * ([allowed]). `*` covers every host except the phone itself and the local network, which must be named.
     */
    fun permits(host: String, pageHost: String?, connects: List<String>, allowed: Collection<String> = emptyList()): Boolean {
        val h = normalize(host) ?: return false
        if (pageHost != null && h == normalize(pageHost)) return true
        val named = (connects + allowed).mapNotNull { if (it.trim() == "*" || it.trim() == "self") null else normalize(it) }
        val literal = isIpLiteral(h)
        if (named.any { h == it || (!literal && !isIpLiteral(it) && h.endsWith(".$it")) }) return true
        return connects.any { it.trim() == "*" } && !isLocal(h)
    }

    /** A host from a host, `*.host` or a whole address; null when there is none. */
    internal fun normalize(value: String): String? {
        var v = value.trim().lowercase().substringAfter("://").removePrefix("*.")
        v = v.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        v = if (v.startsWith("[")) v.substringBefore(']') + "]" else v.substringBefore(':')
        return v.trimEnd('.').takeIf { it.isNotEmpty() && it.none { c -> c.isWhitespace() || c == '*' } }
    }

    private fun isIpLiteral(host: String): Boolean = host.startsWith("[") || host.all { it.isDigit() || it == '.' }

    /** The phone itself or its local network (names that only exist there, private and link-local addresses). */
    internal fun isLocal(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".internal")) return true
        if (host.startsWith("[")) {
            val v6 = host.trim('[', ']')
            return v6 == "::1" || v6 == "::" || v6.startsWith("fe8") || v6.startsWith("fe9") || v6.startsWith("fea") || v6.startsWith("feb") ||
                v6.startsWith("fc") || v6.startsWith("fd") || v6.startsWith("::ffff:")
        }
        // A name without a dot is a machine on the local network; a bare number is an IPv4 address written differently.
        if ('.' !in host) return true
        if (!isIpLiteral(host)) return false
        val parts = host.split('.').map { it.toIntOrNull() ?: return true }
        if (parts.size != 4) return true
        val (a, b) = parts
        return a == 0 || a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) || (a == 100 && b in 64..127)
    }
}

/** A request message of the page side (after its token line). */
@Serializable
data class GmRequest(
    /** `send` or `abort`. */
    val op: String,
    val id: String,
    val url: String = "",
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    /** The body: text, or [b64] = base64 of bytes. */
    val body: String? = null,
    val b64: Boolean = false,
    val timeout: Long = 0,
    /** The page side wants bytes (arraybuffer, blob) rather than text. */
    val binary: Boolean = false,
    /** Without cookies. */
    val anonymous: Boolean = false,
    /** Charset forced by `overrideMimeType`. */
    val charset: String? = null,
)

/** An answer to the page side; [type]: `progress`, `load`, `error`, `timeout`. */
@Serializable
data class GmReply(
    val id: String,
    val type: String,
    val status: Int = 0,
    val statusText: String = "",
    val finalUrl: String = "",
    val headers: String = "",
    val body: String = "",
    val b64: Boolean = false,
    val loaded: Long = 0,
    /** -1 = unknown. */
    val total: Long = -1,
    val error: String = "",
)

/** Reads and writes the messages of [GmApi.NET]. Pure. */
object GmMessages {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; coerceInputValues = true }

    /** `token\n{json}`; null when it is not one. */
    fun parse(message: String?): Pair<String, GmRequest>? {
        if (message == null) return null
        val end = message.indexOf('\n')
        if (end !in 1..100) return null
        val request = runCatching { json.decodeFromString(GmRequest.serializer(), message.substring(end + 1)) }.getOrNull() ?: return null
        return message.substring(0, end) to request
    }

    fun encode(reply: GmReply): String = json.encodeToString(GmReply.serializer(), reply)

    private val METHODS = setOf("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS")

    /** The method in capitals, or null for one that is not allowed. */
    fun method(value: String): String? = value.trim().uppercase().ifEmpty { "GET" }.takeIf { it in METHODS }

    /** Headers that can go into a request: real names, no line breaks; those the connection sets itself are left out. */
    fun headers(headers: Map<String, String>): Map<String, String> = headers.filter { (name, value) ->
        name.isNotEmpty() && name.all { it.code in 33..126 && it !in "()<>@,;:\\\"/[]?={}" } &&
            value.none { it == '\r' || it == '\n' || it.code == 0 } && name.lowercase() !in OWN_HEADERS
    }

    private val OWN_HEADERS = setOf("host", "content-length", "connection", "transfer-encoding", "accept-encoding", "upgrade", "te", "trailer")

    /** The charset of a `Content-Type` value, or UTF-8. */
    fun charset(contentType: String?): java.nio.charset.Charset {
        val name = contentType?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("charset=", ignoreCase = true) }
            ?.substring(8)?.trim('"', '\'', ' ')
        return runCatching { java.nio.charset.Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
    }
}
