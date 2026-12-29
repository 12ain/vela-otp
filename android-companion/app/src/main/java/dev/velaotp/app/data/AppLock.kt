package dev.velaotp.app.data

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PIN hashing for the app lock. Pure JVM (no Android classes, java.util.Base64 only) so it is unit-tested on the host:
 * PBKDF2-HMAC-SHA256 with a random 16-byte salt, 120k iterations, compared in constant time.
 * The PIN only gates the UI; entries in SharedPreferences are not encrypted with it.
 */
object PinCrypto {
    const val MIN_LEN = 6
    const val MAX_LEN = 12
    const val ROUNDS = 120_000
    private const val KEY_BITS = 256

    fun isValidPin(pin: String): Boolean =
        pin.length in MIN_LEN..MAX_LEN && pin.all { it in '0'..'9' }

    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun hash(pin: String, salt: ByteArray, rounds: Int = ROUNDS): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, rounds, KEY_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }

    fun encode(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    fun decode(text: String): ByteArray? = try {
        java.util.Base64.getDecoder().decode(text)
    } catch (_: Exception) {
        null
    }
}

/** Stores the app-lock verifier in a separate SharedPreferences file. */
class AppLock(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("velaotp_lock", Context.MODE_PRIVATE)

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false) && prefs.contains(KEY_HASH)

    fun pinLength(): Int = prefs.getInt(KEY_LEN, 6)

    fun setPin(pin: String) {
        require(PinCrypto.isValidPin(pin)) { "invalid pin" }
        val salt = PinCrypto.newSalt()
        val hash = PinCrypto.hash(pin, salt)
        prefs.edit()
            .putBoolean(KEY_ENABLED, true)
            .putString(KEY_SALT, PinCrypto.encode(salt))
            .putString(KEY_HASH, PinCrypto.encode(hash))
            .putInt(KEY_ROUNDS, PinCrypto.ROUNDS)
            .putInt(KEY_LEN, pin.length)
            .apply()
    }

    fun verify(pin: String): Boolean {
        if (!isEnabled()) return true
        val salt = prefs.getString(KEY_SALT, null)?.let { PinCrypto.decode(it) } ?: return false
        val expected = prefs.getString(KEY_HASH, null)?.let { PinCrypto.decode(it) } ?: return false
        val rounds = prefs.getInt(KEY_ROUNDS, PinCrypto.ROUNDS)
        val actual = PinCrypto.hash(pin, salt, rounds)
        return PinCrypto.constantTimeEquals(actual, expected)
    }

    fun disable() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_SALT = "salt"
        const val KEY_HASH = "hash"
        const val KEY_ROUNDS = "rounds"
        const val KEY_LEN = "len"
    }
}
