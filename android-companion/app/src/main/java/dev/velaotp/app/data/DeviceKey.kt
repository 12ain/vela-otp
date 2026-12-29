package dev.velaotp.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Device-bound wrapping key held in the Android Keystore (non-exportable). Used only when no app
 * PIN is set, so the local database is still encrypted at rest without a user secret.
 * Blob format: "d1:" + base64(12-byte nonce || ciphertext+tag).
 */
object DeviceKey {
    private const val ALIAS = "velaotp_device_wrap_v1"
    private const val NONCE_LEN = 12
    private const val TAG_BITS = 128

    private fun key(): SecretKey? = try {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(ALIAS, null) as? SecretKey
        existing ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    } catch (_: Throwable) {
        null
    }

    fun wrap(plain: ByteArray): String? {
        val k = key() ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, k)
            val nonce = cipher.iv
            val ct = cipher.doFinal(plain)
            val out = ByteArray(nonce.size + ct.size)
            System.arraycopy(nonce, 0, out, 0, nonce.size)
            System.arraycopy(ct, 0, out, nonce.size, ct.size)
            "d1:" + CryptoBox.b64(out)
        } catch (_: Throwable) {
            null
        }
    }

    fun unwrap(blob: String): ByteArray? {
        val k = key() ?: return null
        return try {
            if (!blob.startsWith("d1:")) null
            else {
                val raw = CryptoBox.unb64(blob.substring(3)) ?: return null
                if (raw.size <= NONCE_LEN) null
                else {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, raw, 0, NONCE_LEN))
                    cipher.doFinal(raw, NONCE_LEN, raw.size - NONCE_LEN)
                }
            }
        } catch (_: Throwable) {
            null
        }
    }
}
