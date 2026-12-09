package com.voluene.monobrowser.handoff

import com.google.crypto.tink.subtle.X25519
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Noise_XX_25519_AESGCM_SHA256 and Noise_XXpsk3_25519_AESGCM_SHA256 (Noise framework rev. 34).
 * Twin of src/main/handoff/noise.ts in the desktop app; both are tested against docs/handoff-test-vectors.json.
 * X25519 comes from Tink (the platform provider only has it from API 33), everything else from javax.crypto.
 */
object HandoffCrypto {
    const val DH_LEN = 32
    const val TAG_LEN = 16
    private val random = SecureRandom()

    fun sha256(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        for (part in parts) digest.update(part)
        return digest.digest()
    }

    fun hmacSha256(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, "HmacSHA256"))
        // HMAC with an empty key equals HMAC with a zero-filled block key; SecretKeySpec rejects empty keys.
        for (part in parts) mac.update(part)
        return mac.doFinal()
    }

    /** Noise HKDF: two or three 32-byte outputs. */
    fun noiseHkdf(chainingKey: ByteArray, input: ByteArray, outputs: Int): List<ByteArray> {
        val temp = hmacSha256(chainingKey, input)
        val out1 = hmacSha256(temp, byteArrayOf(1))
        val out2 = hmacSha256(temp, out1, byteArrayOf(2))
        if (outputs == 2) return listOf(out1, out2)
        return listOf(out1, out2, hmacSha256(temp, out2, byteArrayOf(3)))
    }

    fun generatePrivateKey(): ByteArray = X25519.generatePrivateKey()

    fun publicKey(privateKey: ByteArray): ByteArray = X25519.publicFromPrivate(privateKey)

    fun dh(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        require(publicKey.size == DH_LEN) { "bad public key length" }
        val shared = X25519.computeSharedSecret(privateKey, publicKey)
        // A low-order peer key yields the all-zero secret; never accept it.
        require(shared.any { it.toInt() != 0 }) { "degenerate DH output" }
        return shared
    }

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

    fun aesGcmEncrypt(key: ByteArray, nonce: ByteArray, ad: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LEN * 8, nonce))
        cipher.updateAAD(ad)
        return cipher.doFinal(plaintext)
    }

    /** Throws (AEADBadTagException) when authentication fails. */
    fun aesGcmDecrypt(key: ByteArray, nonce: ByteArray, ad: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LEN * 8, nonce))
        cipher.updateAAD(ad)
        return cipher.doFinal(ciphertext)
    }
}

class HandshakeException(message: String) : Exception(message)

/** Noise CipherState (AESGCM: nonce = 4 zero bytes || 64-bit big-endian counter). */
class CipherState(private var key: ByteArray? = null) {
    private var n = 0L

    fun hasKey(): Boolean = key != null

    fun setKey(newKey: ByteArray) {
        key = newKey
        n = 0
    }

    private fun nonce(): ByteArray {
        val nonce = ByteArray(12)
        for (i in 0 until 8) nonce[4 + i] = (n ushr (56 - 8 * i)).toByte()
        return nonce
    }

    fun encryptWithAd(ad: ByteArray, plaintext: ByteArray): ByteArray {
        val k = key ?: return plaintext.copyOf()
        val out = HandoffCrypto.aesGcmEncrypt(k, nonce(), ad, plaintext)
        n += 1
        return out
    }

    /** Throws [HandshakeException] when authentication fails; the counter only advances on success. */
    fun decryptWithAd(ad: ByteArray, ciphertext: ByteArray): ByteArray {
        val k = key ?: return ciphertext.copyOf()
        if (ciphertext.size < HandoffCrypto.TAG_LEN) throw HandshakeException("ciphertext too short")
        val out = try {
            HandoffCrypto.aesGcmDecrypt(k, nonce(), ad, ciphertext)
        } catch (e: java.security.GeneralSecurityException) {
            throw HandshakeException("authentication failed")
        }
        n += 1
        return out
    }
}

class SplitResult(val send: CipherState, val receive: CipherState, val handshakeHash: ByteArray)

class NoiseHandshake(
    private val initiator: Boolean,
    prologue: ByteArray,
    staticPrivate: ByteArray,
    psk: ByteArray? = null,
    /** Test hook only: fixed ephemeral private key. */
    private val fixedEphemeral: ByteArray? = null,
) {
    private val psk: ByteArray? = psk?.copyOf()
    private var h: ByteArray
    private var ck: ByteArray
    private val cipher = CipherState()
    private val sPrivate: ByteArray = staticPrivate.copyOf()
    private val sPublic: ByteArray = HandoffCrypto.publicKey(sPrivate)
    private var ePrivate: ByteArray? = null
    private var re: ByteArray? = null
    var remoteStatic: ByteArray? = null
        private set
    private var step = 0

    init {
        require(psk == null || psk.size == 32) { "psk must be 32 bytes" }
        val name = (if (psk != null) "Noise_XXpsk3_25519_AESGCM_SHA256" else "Noise_XX_25519_AESGCM_SHA256").toByteArray(Charsets.US_ASCII)
        h = if (name.size <= 32) name.copyOf(32) else HandoffCrypto.sha256(name)
        ck = h
        mixHash(prologue)
    }

    val finished: Boolean get() = step == 3

    private fun mixHash(data: ByteArray) { h = HandoffCrypto.sha256(h, data) }

    private fun mixKey(input: ByteArray) {
        val (newCk, k) = HandoffCrypto.noiseHkdf(ck, input, 2)
        ck = newCk
        cipher.setKey(k)
    }

    private fun mixKeyAndHash(input: ByteArray) {
        val out = HandoffCrypto.noiseHkdf(ck, input, 3)
        ck = out[0]
        mixHash(out[1])
        cipher.setKey(out[2])
    }

    private fun encryptAndHash(plaintext: ByteArray): ByteArray {
        val out = cipher.encryptWithAd(h, plaintext)
        mixHash(out)
        return out
    }

    private fun decryptAndHash(ciphertext: ByteArray): ByteArray {
        val out = cipher.decryptWithAd(h, ciphertext)
        mixHash(ciphertext)
        return out
    }

    private fun writeE(): ByteArray {
        val priv = fixedEphemeral?.copyOf() ?: HandoffCrypto.generatePrivateKey()
        ePrivate = priv
        val pub = HandoffCrypto.publicKey(priv)
        mixHash(pub)
        if (psk != null) mixKey(pub)
        return pub
    }

    private fun readE(message: ByteArray, offset: Int): Int {
        if (message.size < offset + HandoffCrypto.DH_LEN) throw HandshakeException("handshake message too short")
        val key = message.copyOfRange(offset, offset + HandoffCrypto.DH_LEN)
        re = key
        mixHash(key)
        if (psk != null) mixKey(key)
        return offset + HandoffCrypto.DH_LEN
    }

    private fun readS(message: ByteArray, offset: Int): Int {
        val length = HandoffCrypto.DH_LEN + HandoffCrypto.TAG_LEN
        if (message.size < offset + length) throw HandshakeException("handshake message too short")
        remoteStatic = decryptAndHash(message.copyOfRange(offset, offset + length))
        return offset + length
    }

    private fun dh(privateKey: ByteArray, publicKey: ByteArray): ByteArray = try {
        HandoffCrypto.dh(privateKey, publicKey)
    } catch (e: IllegalArgumentException) {
        throw HandshakeException(e.message ?: "bad key")
    } catch (e: java.security.GeneralSecurityException) {
        throw HandshakeException("bad key")
    }

    fun writeMessage(payload: ByteArray = ByteArray(0)): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        when {
            step == 0 && initiator -> out.write(writeE())
            step == 1 && !initiator -> {
                out.write(writeE())
                mixKey(dh(ePrivate!!, re!!)) // ee
                out.write(encryptAndHash(sPublic))
                mixKey(dh(sPrivate, re!!)) // es (responder: s, re)
            }
            step == 2 && initiator -> {
                out.write(encryptAndHash(sPublic))
                mixKey(dh(sPrivate, re!!)) // se (initiator: s, re)
                if (psk != null) mixKeyAndHash(psk)
            }
            else -> throw HandshakeException("not this side's turn to write")
        }
        out.write(encryptAndHash(payload))
        step += 1
        return out.toByteArray()
    }

    fun readMessage(message: ByteArray): ByteArray {
        var offset = 0
        when {
            step == 0 && !initiator -> offset = readE(message, 0)
            step == 1 && initiator -> {
                offset = readE(message, 0)
                mixKey(dh(ePrivate!!, re!!)) // ee
                offset = readS(message, offset)
                mixKey(dh(ePrivate!!, remoteStatic!!)) // es (initiator: e, rs)
            }
            step == 2 && !initiator -> {
                offset = readS(message, 0)
                mixKey(dh(ePrivate!!, remoteStatic!!)) // se (responder: e, rs)
                if (psk != null) mixKeyAndHash(psk)
            }
            else -> throw HandshakeException("not this side's turn to read")
        }
        val payload = decryptAndHash(message.copyOfRange(offset, message.size))
        step += 1
        return payload
    }

    fun split(): SplitResult {
        if (!finished) throw HandshakeException("handshake not finished")
        val (k1, k2) = HandoffCrypto.noiseHkdf(ck, ByteArray(0), 2)
        val first = CipherState(k1)
        val second = CipherState(k2)
        return if (initiator) SplitResult(first, second, h) else SplitResult(second, first, h)
    }
}
