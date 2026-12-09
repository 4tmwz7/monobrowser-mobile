package com.voluene.monobrowser.handoff

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * [SecretBox] with an AES-256-GCM key that lives in the Android Keystore (alias [ALIAS]; the key material never leaves
 * secure hardware / the keystore daemon). Sealed form: 12-byte IV followed by the ciphertext with its tag.
 */
class KeystoreSecretBox private constructor(private val key: SecretKey) : SecretBox {
    override val kind: String get() = "keystore"

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray? {
        if (sealed.size <= IV_BYTES + TAG_BYTES) return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, sealed, 0, IV_BYTES))
            cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        const val ALIAS = "monobrowser_handoff_identity"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16

        /** The box, or null where the Keystore is not usable (the store then falls back to [PlainSecretBox]). */
        fun create(): KeystoreSecretBox? = try {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = (store.getKey(ALIAS, null) as? SecretKey)
            val key = existing ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
                generateKey()
            }
            // A key that cannot encrypt (a broken keystore) is no use: prove it once.
            KeystoreSecretBox(key).takeIf { box -> box.open(box.seal(ByteArray(16))) != null }
        } catch (e: Exception) {
            null
        }
    }
}
