package dev.velaotp.app.data

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM envelope helpers. Pure JVM so everything is unit-tested on the host.
 * Blob format: "v1:" + base64(12-byte nonce || ciphertext+tag).
 */
object CryptoBox {
    const val PBKDF2_ROUNDS = 120_000
    private const val NONCE_LEN = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    fun deriveKey(secret: String, salt: ByteArray, rounds: Int = PBKDF2_ROUNDS): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, rounds, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun encrypt(key: ByteArray, plaintext: ByteArray): String {
        val nonce = randomBytes(NONCE_LEN)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val ct = cipher.doFinal(plaintext)
        val out = ByteArray(NONCE_LEN + ct.size)
        System.arraycopy(nonce, 0, out, 0, NONCE_LEN)
        System.arraycopy(ct, 0, out, NONCE_LEN, ct.size)
        return "v1:" + java.util.Base64.getEncoder().encodeToString(out)
    }

    /** Returns null on wrong key, tampering or malformed input. */
    fun decrypt(key: ByteArray, blob: String): ByteArray? = try {
        if (!blob.startsWith("v1:")) null
        else {
            val raw = java.util.Base64.getDecoder().decode(blob.substring(3))
            if (raw.size <= NONCE_LEN) null
            else {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, raw, 0, NONCE_LEN))
                cipher.doFinal(raw, NONCE_LEN, raw.size - NONCE_LEN)
            }
        }
    } catch (_: Exception) {
        null
    }

    fun b64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)
    fun unb64(text: String): ByteArray? = try {
        java.util.Base64.getDecoder().decode(text)
    } catch (_: Exception) {
        null
    }
}
