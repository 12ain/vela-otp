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

    // Recovery code: 12 chars from a 32-char alphabet without look-alikes (I/L/O/0/1), shown as
    // XXXX-XXXX-XXXX. ~60 bits of entropy, plenty for an offline-locked recovery token.
    const val RECOVERY_LEN = 12
    private const val RECOVERY_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    fun generateRecoveryCode(random: SecureRandom = SecureRandom()): String {
        val chars = CharArray(RECOVERY_LEN) { RECOVERY_ALPHABET[random.nextInt(RECOVERY_ALPHABET.length)] }
        return String(chars).chunked(4).joinToString("-")
    }

    /** Uppercases and drops separators/spaces so users can type the code with or without dashes. */
    fun normalizeRecovery(input: String): String =
        input.uppercase().filter { it in RECOVERY_ALPHABET }.take(RECOVERY_LEN)

    fun isValidRecovery(input: String): Boolean = normalizeRecovery(input).length == RECOVERY_LEN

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

    /**
     * Sets (or replaces) the PIN and generates a fresh recovery code, returning it in display
     * form. Only the PBKDF2 hash of the normalised code is stored, so it can be shown just once.
     */
    fun setPin(pin: String): String {
        require(PinCrypto.isValidPin(pin)) { "invalid pin" }
        val salt = PinCrypto.newSalt()
        val hash = PinCrypto.hash(pin, salt)
        val recovery = PinCrypto.generateRecoveryCode()
        val recSalt = PinCrypto.newSalt()
        val recHash = PinCrypto.hash(PinCrypto.normalizeRecovery(recovery), recSalt)
        prefs.edit()
            .putBoolean(KEY_ENABLED, true)
            .putString(KEY_SALT, PinCrypto.encode(salt))
            .putString(KEY_HASH, PinCrypto.encode(hash))
            .putInt(KEY_ROUNDS, PinCrypto.ROUNDS)
            .putInt(KEY_LEN, pin.length)
            .putString(KEY_REC_SALT, PinCrypto.encode(recSalt))
            .putString(KEY_REC_HASH, PinCrypto.encode(recHash))
            .putInt(KEY_REC_ROUNDS, PinCrypto.ROUNDS)
            .apply()
        return recovery
    }

    fun hasRecovery(): Boolean = prefs.contains(KEY_REC_HASH) && prefs.contains(KEY_REC_SALT)

    fun verifyRecovery(code: String): Boolean {
        if (!isEnabled()) return false
        if (!PinCrypto.isValidRecovery(code)) return false
        val salt = prefs.getString(KEY_REC_SALT, null)?.let { PinCrypto.decode(it) } ?: return false
        val expected = prefs.getString(KEY_REC_HASH, null)?.let { PinCrypto.decode(it) } ?: return false
        val rounds = prefs.getInt(KEY_REC_ROUNDS, PinCrypto.ROUNDS)
        val actual = PinCrypto.hash(PinCrypto.normalizeRecovery(code), salt, rounds)
        return PinCrypto.constantTimeEquals(actual, expected)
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
        const val KEY_REC_SALT = "rec_salt"
        const val KEY_REC_HASH = "rec_hash"
        const val KEY_REC_ROUNDS = "rec_rounds"
    }
}
