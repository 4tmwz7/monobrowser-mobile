package com.voluene.monobrowser.handoff

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

/** Device identity helpers, the pairing offer (QR / typed code) and the one-time pairing secret. Twin of pairing.ts. */
object Pairing {
    const val PROTOCOL_VERSION = 1
    const val SERVICE_TYPE = "_monobrowser._tcp."
    const val PAIR_CODE_LENGTH = 12
    private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val PAIR_PSK_KEY = "MonoBrowser-Handoff-v1 pairing psk".toByteArray(Charsets.US_ASCII)
    private const val PROLOGUE_PREFIX = "MonoBrowser-Handoff-v1"
    private const val MAX_ADDRS = 4

    /** Device id = first 16 bytes of SHA-256(public key), lowercase hex (32 chars). Self-certifying. */
    fun deviceId(publicKey: ByteArray): String = HandoffCrypto.sha256(publicKey).copyOf(16).toHex()

    fun isDeviceId(value: String?): Boolean = value != null && value.length == 32 && value.all { it in '0'..'9' || it in 'a'..'f' }

    fun toBase64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun fromBase64Url(text: String, expectedLength: Int? = null): ByteArray? {
        if (!text.all { it.isLetterOrDigit() && it.code < 128 || it == '_' || it == '-' }) return null
        val bytes = try { Base64.getUrlDecoder().decode(text) } catch (e: IllegalArgumentException) { return null }
        return if (expectedLength != null && bytes.size != expectedLength) null else bytes
    }

    /** Random 60-bit pairing secret as 12 Crockford base32 characters. */
    fun generateCode(random: (Int) -> ByteArray = HandoffCrypto::randomBytes): String {
        val bytes = random(PAIR_CODE_LENGTH)
        return buildString { for (i in 0 until PAIR_CODE_LENGTH) append(CROCKFORD[bytes[i].toInt() and 31]) }
    }

    /** Upper-case, drops dashes/spaces, maps O->0 and I/L->1. Null when it is not a valid code. */
    fun normalizeCode(input: String): String? {
        val cleaned = input.uppercase().filter { !it.isWhitespace() && it != '-' }.replace('O', '0').replace('I', '1').replace('L', '1')
        if (cleaned.length != PAIR_CODE_LENGTH || !cleaned.all { it in CROCKFORD }) return null
        return cleaned
    }

    fun formatCode(code: String): String = code.chunked(4).joinToString("-")

    fun pairPsk(code: String): ByteArray = HandoffCrypto.hmacSha256(PAIR_PSK_KEY, code.toByteArray(Charsets.US_ASCII))

    private val CALLBACK_KEY = "monobrowser-pair-callback-v1".toByteArray(Charsets.US_ASCII)

    /**
     * Public tag of a pairing code (first 8 bytes of HMAC-SHA256, 16 lowercase hex): advertised as TXT `cb` by a device that
     * waits for the code's owner to dial it, without revealing the code. [code] must be normalized.
     */
    fun callbackTag(code: String): String = HandoffCrypto.hmacSha256(CALLBACK_KEY, code.toByteArray(Charsets.US_ASCII)).copyOf(8).toHex()

    const val MODE_SESSION = 1
    const val MODE_PAIR = 2

    fun prologue(mode: Int): ByteArray = PROLOGUE_PREFIX.toByteArray(Charsets.US_ASCII) + byteArrayOf(mode.toByte())

    /** 6-digit short authentication string both sides show after a pairing handshake ("123 456"). */
    fun shortAuthString(handshakeHash: ByteArray): String {
        val value = ((handshakeHash[0].toLong() and 0xff) shl 24 or ((handshakeHash[1].toLong() and 0xff) shl 16) or
            ((handshakeHash[2].toLong() and 0xff) shl 8) or (handshakeHash[3].toLong() and 0xff)) % 1_000_000
        val text = value.toString().padStart(6, '0')
        return "${text.substring(0, 3)} ${text.substring(3)}"
    }

    fun sanitizeName(value: String?, fallback: String = "Device"): String {
        if (value == null) return fallback
        val text = value.map { if (it.code < 32 || it.code == 127) ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim().take(48)
        return text.ifEmpty { fallback }
    }

    private val IPV4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    fun isUsableAddress(value: String): Boolean {
        val v4 = IPV4.matchEntire(value)
        if (v4 != null) {
            val parts = v4.groupValues.drop(1).map { it.toInt() }
            if (parts.any { it > 255 }) return false
            val first = parts[0]
            return !(first == 0 || first == 127 || first >= 224)
        }
        if (!value.contains(':') || !value.all { it.isLetterOrDigit() || it == ':' || it == '.' }) return false
        val lower = value.lowercase()
        return !(lower == "::" || lower == "::1" || lower.startsWith("fe80") || lower.startsWith("ff"))
    }
}

class PairingOffer(val id: String, val name: String, val key: ByteArray, val code: String, val port: Int, val addrs: List<String>) {
    /** `monobrowser://pair?v=1&id=..&n=..&k=..&s=..&p=..&a=a1,a2` - the text inside the QR code. */
    fun toUri(): String {
        fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        val addresses = addrs.filter(Pairing::isUsableAddress).take(4).joinToString(",")
        return "monobrowser://pair?v=${Pairing.PROTOCOL_VERSION}&id=${enc(id)}&n=${enc(Pairing.sanitizeName(name))}&k=${enc(Pairing.toBase64Url(key))}" +
            "&s=${enc(code)}&p=$port&a=${enc(addresses)}"
    }

    companion object {
        fun parse(text: String): PairingOffer? {
            val trimmed = text.trim()
            if (!trimmed.startsWith("monobrowser://pair?")) return null
            val query = try { URI(trimmed).rawQuery ?: return null } catch (e: Exception) { return null }
            val params = query.split('&').mapNotNull {
                val i = it.indexOf('=')
                if (i < 0) null else URLDecoder.decode(it.substring(0, i), "UTF-8") to URLDecoder.decode(it.substring(i + 1), "UTF-8")
            }.toMap()
            if (params["v"] != Pairing.PROTOCOL_VERSION.toString()) return null
            val key = Pairing.fromBase64Url(params["k"] ?: "", 32) ?: return null
            val code = Pairing.normalizeCode(params["s"] ?: "") ?: return null
            val id = params["id"] ?: ""
            val port = params["p"]?.toIntOrNull() ?: return null
            if (!Pairing.isDeviceId(id) || Pairing.deviceId(key) != id || port !in 1..65535) return null
            val addrs = (params["a"] ?: "").split(',').filter { it.isNotEmpty() && Pairing.isUsableAddress(it) }.take(4)
            return PairingOffer(id, Pairing.sanitizeName(params["n"]), key, code, port, addrs)
        }
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0)
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
