package dev.velaotp.app.data

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Non-exportable Android Keystore AES key that unlocks the vault only after the user passes the
 * system biometric / device-credential prompt (fingerprint, face, lock pattern or lock PIN).
 *
 * User-authentication binding differs by API level:
 *  - API 30+: per-use auth (`setUserAuthenticationParameters(0, ...)`), so every encrypt/decrypt
 *    requires a fresh system authentication bound to the operation through a `CryptoObject`.
 *  - API 28/29: time-bound auth (`setUserAuthenticationValidityDurationSeconds`), the key becomes
 *    usable for a short window after a successful BiometricPrompt authentication.
 *
 * Blob format: "b1:" + base64(12-byte IV || ciphertext+tag), see [WrapBlob].
 */
object BiometricKey {
    const val ALIAS = "velaotp_bio_wrap_v1"
    const val PREFIX = "b1:"
    const val LEGACY_VALIDITY_SECONDS = 30
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    /** Per-use crypto binding needs Android 11; older releases fall back to a time-bound key. */
    fun cryptoBound(): Boolean = Build.VERSION.SDK_INT >= 30

    fun keyExists(): Boolean = try {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.getKey(ALIAS, null) != null
    } catch (_: Throwable) {
        false
    }

    private fun generateKey(): SecretKey {
        val builder = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(LEGACY_VALIDITY_SECONDS)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(builder.build())
        }.generateKey()
    }

    private fun existingKey(): SecretKey? = try {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.getKey(ALIAS, null) as? SecretKey
    } catch (_: Throwable) {
        null
    }

    private fun ensureKey(): SecretKey = existingKey() ?: generateKey()

    fun deleteKey() {
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        } catch (_: Throwable) {
            // Nothing to clean up.
        }
    }

    /**
     * Cipher for the encrypt (bind) flow. On API 30+ it must be passed to BiometricPrompt as a
     * CryptoObject; the wrapped result is produced by [wrapWithCipher] after authentication.
     * Recreates the key when the old one was invalidated by a biometric enrollment change.
     */
    fun encryptCipher(): Cipher {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, ensureKey())
        } catch (_: KeyPermanentlyInvalidatedException) {
            deleteKey()
            cipher.init(Cipher.ENCRYPT_MODE, ensureKey())
        }
        return cipher
    }

    /**
     * Cipher for the decrypt (unlock) flow, initialised with the blob's nonce so it can be handed
     * to BiometricPrompt as a CryptoObject. Throws [KeyPermanentlyInvalidatedException] when the
     * key no longer exists or was invalidated (e.g. a new fingerprint was enrolled).
     */
    fun decryptCipher(blob: String): Cipher {
        val (iv, _) = WrapBlob.split(PREFIX, blob) ?: throw IllegalArgumentException("bad biometric blob")
        val key = existingKey() ?: throw KeyPermanentlyInvalidatedException()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return cipher
    }

    /** Encrypts [plain] with an authenticated encrypt cipher and returns the stored blob. */
    fun wrapWithCipher(cipher: Cipher, plain: ByteArray): String? = try {
        val iv = cipher.iv ?: return null
        WrapBlob.pack(PREFIX, iv, cipher.doFinal(plain))
    } catch (_: Throwable) {
        null
    }

    /** Decrypts [blob] with an authenticated decrypt cipher (API 30+ crypto flow). */
    fun unwrapWithCipher(cipher: Cipher, blob: String): ByteArray? = try {
        val (_, ct) = WrapBlob.split(PREFIX, blob) ?: return null
        cipher.doFinal(ct)
    } catch (_: Throwable) {
        null
    }

    /** Time-bound path (API 28/29): encrypt right after the system prompt succeeded. */
    fun wrap(plain: ByteArray): String? = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, ensureKey())
        wrapWithCipher(cipher, plain)
    } catch (_: Throwable) {
        null
    }

    /** Time-bound path (API 28/29): decrypt right after the system prompt succeeded. */
    fun unwrap(blob: String): ByteArray? = try {
        val (iv, ct) = WrapBlob.split(PREFIX, blob) ?: return null
        val key = existingKey() ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.doFinal(ct)
    } catch (_: Throwable) {
        null
    }
}
