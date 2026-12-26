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
    /** How a host may be reached: not at all, because it is the page's own or named, or only because of `@connect *`. */
    enum class Access { NONE, NAMED, ANY }

    /**
     * The page's own host always; otherwise the host (or a parent domain of it) must be named by `@connect` or by the user
     * ([allowed]). `*` covers every host except the phone itself and the local network, which must be named.
     */
    fun access(host: String, pageHost: String?, connects: List<String>, allowed: Collection<String> = emptyList()): Access {
        val h = normalize(host) ?: return Access.NONE
        if (pageHost != null && h == normalize(pageHost)) return Access.NAMED
        val named = (connects + allowed).mapNotNull { if (it.trim() == "*" || it.trim() == "self") null else normalize(it) }
        val literal = isIpLiteral(h)
        if (named.any { h == it || (!literal && !isIpLiteral(it) && h.endsWith(".$it")) }) return Access.NAMED
        return if (connects.any { it.trim() == "*" } && !isLocal(h)) Access.ANY else Access.NONE
    }

    fun permits(host: String, pageHost: String?, connects: List<String>, allowed: Collection<String> = emptyList()): Boolean =
        access(host, pageHost, connects, allowed) != Access.NONE

    /** A host from a host, `*.host` or a whole address; null when there is none. */
    internal fun normalize(value: String): String? {
        var v = value.trim().lowercase().substringAfter("://").removePrefix("*.")
        v = v.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        v = if (v.startsWith("[")) v.substringBefore(']') + "]" else v.substringBefore(':')
        return v.trimEnd('.').takeIf { it.isNotEmpty() && it.none { c -> c.isWhitespace() || c == '*' } }
    }

    private fun isIpLiteral(host: String): Boolean = host.startsWith("[") || host.all { it.isDigit() || it == '.' }

    /**
     * The phone itself or its local network (names that only exist there, private and link-local addresses), judged by the
     * text alone: what a name resolves to is checked when connecting. Anything written unusually counts as local.
     */
    internal fun isLocal(host: String): Boolean {
        if (host.startsWith("[")) return parseIpv6(host.removePrefix("[").removeSuffix("]"))?.let(::isLocalAddress) ?: true
        // The connection maps other scripts' look-alikes (full-width digits...) to ASCII, so that is what is judged.
        val name = if (host.all { it.code < 128 }) host else runCatching { java.net.IDN.toASCII(host).lowercase() }.getOrNull()?.trimEnd('.') ?: return true
        if (name.any { !(it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' || it == '_') }) return true
        if (name == "localhost" || LOCAL_SUFFIXES.any(name::endsWith)) return true
        // A name without a dot is a machine on the local network; a bare number is an IPv4 address written differently.
        if ('.' !in name) return true
        if (!NUMBER.matches(name.substringAfterLast('.'))) return false
        return parseIpv4(name)?.let(::isLocalAddress) ?: true
    }

    /** An IPv4 address (4 bytes) or an IPv6 one (16). */
    internal fun isLocalAddress(address: ByteArray): Boolean {
        val b = IntArray(address.size) { address[it].toInt() and 0xFF }
        fun v4(at: Int): Boolean {
            val first = b[at]
            val second = b[at + 1]
            return first == 0 || first == 10 || first == 127 || first >= 224 || (first == 172 && second in 16..31) ||
                (first == 192 && second == 168) || (first == 169 && second == 254) || (first == 100 && second in 64..127)
        }
        if (b.size == 4) return v4(0)
        if (b.size != 16) return true
        // IPv4-mapped and IPv4-compatible (with :: and ::1, which fall into 0.0.0.0/8), and NAT64: the IPv4 address decides.
        if ((0 until 10).all { b[it] == 0 } && ((b[10] == 0 && b[11] == 0) || (b[10] == 0xFF && b[11] == 0xFF))) return v4(12)
        if (b[0] == 0 && b[1] == 0x64 && b[2] == 0xFF && b[3] == 0x9B) {
            if ((4 until 12).all { b[it] == 0 }) return v4(12)
            if (b[4] == 0 && b[5] == 1) return true // 64:ff9b:1::/48, translation inside a network
        }
        // Unique local, multicast, link-local and site-local.
        return b[0] and 0xFE == 0xFC || b[0] == 0xFF || (b[0] == 0xFE && b[1] and 0x80 != 0)
    }

    /** The usual four decimal numbers only: octal, hexadecimal and shorter forms are null. */
    private fun parseIpv4(text: String): ByteArray? {
        val parts = text.split('.')
        if (parts.size != 4 || !parts.all { IPV4_PART.matches(it) && it.toInt() <= 255 }) return null
        return ByteArray(4) { parts[it].toInt().toByte() }
    }

    /** The 16 bytes of an IPv6 address without brackets; null when it is not one or names a zone. */
    internal fun parseIpv6(text: String): ByteArray? {
        val halves = text.split("::")
        if (halves.size > 2) return null
        fun groups(part: String, atEnd: Boolean): List<Int>? {
            if (part.isEmpty()) return emptyList()
            val pieces = part.split(':')
            val out = ArrayList<Int>()
            for ((i, piece) in pieces.withIndex()) {
                if (atEnd && i == pieces.lastIndex && '.' in piece) {
                    val v4 = parseIpv4(piece) ?: return null
                    for (at in 0..2 step 2) out += (v4[at].toInt() and 0xFF shl 8) or (v4[at + 1].toInt() and 0xFF)
                } else {
                    if (!IPV6_GROUP.matches(piece)) return null
                    out += piece.toInt(16)
                }
            }
            return out
        }
        val head = groups(halves[0], halves.size == 1) ?: return null
        val tail = if (halves.size == 2) groups(halves[1], true) ?: return null else emptyList()
        val missing = 8 - head.size - tail.size
        if (if (halves.size == 2) missing < 1 else missing != 0) return null
        val all = head + List(missing) { 0 } + tail
        return ByteArray(16) { (all[it / 2] shr if (it % 2 == 0) 8 else 0).toByte() }
    }

    private val LOCAL_SUFFIXES = listOf(".localhost", ".local", ".lan", ".internal")
    private val NUMBER = Regex("0x[0-9a-f]*|[0-9]+")
    private val IPV4_PART = Regex("0|[1-9][0-9]{0,2}")
    private val IPV6_GROUP = Regex("[0-9a-fA-F]{1,4}")
}

/**
 * Which hosts the user was asked about and, for private tabs, allowed. What private tabs did goes with the private session,
 * and their questions are apart from those of normal tabs. Main thread only. Pure.
 */
class GmConsent {
    private val asked = HashSet<String>()
    private val askedPrivate = HashSet<String>()
    private val allowedPrivate = HashSet<String>()

    /** Changes when a private session ends: a question left on screen then allows nothing any more. */
    var session = 0
        private set

    fun privateHosts(scriptId: String): List<String> = allowedPrivate.filter { it.startsWith("$scriptId|") }.map { it.substringAfter('|') }

    /** True the first time the user is to be asked about [host] for this script. */
    fun ask(scriptId: String, host: String, isPrivate: Boolean, session: Int = this.session): Boolean =
        if (!isPrivate) asked.add("$scriptId|$host") else session == this.session && askedPrivate.add("$scriptId|$host")

    fun allowPrivate(scriptId: String, host: String, session: Int) {
        if (session == this.session) allowedPrivate.add("$scriptId|$host")
    }

    fun clearPrivate() {
        askedPrivate.clear()
        allowedPrivate.clear()
        session++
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
