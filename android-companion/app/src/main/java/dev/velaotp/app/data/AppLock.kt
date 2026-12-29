package dev.velaotp.app.data

import android.content.Context
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PIN / recovery-code helpers. Pure JVM (no Android classes, java.util.Base64 only) so they are
 * unit-tested on the host: PBKDF2-HMAC-SHA256 with a random 16-byte salt, 120k iterations,
 * constant-time comparison.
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

/**
 * App-lock facade over [VaultRepository]. With a PIN enabled the data key is wrapped only by the
 * PIN (and the recovery code), so verifying the PIN both gates the UI and unlocks the data.
 * Legacy SharedPreferences-based locks from <= 0.6.0 are verified once and migrated on the fly.
 */
class AppLock(context: Context) {
    private val repo = VaultRepository.get(context)

    fun isEnabled(): Boolean = repo.hasPin() || repo.hasLegacyLock()

    fun pinLength(): Int = if (repo.hasPin()) repo.pinLength() else 6

    /** Returns true and unlocks the DEK on success. */
    fun verify(pin: String): Boolean {
        if (repo.hasPin()) return repo.unlockWithPin(pin)
        if (repo.hasLegacyLock()) {
            if (!repo.verifyLegacyPin(pin)) return false
            repo.adoptLegacyPin(pin)
            return true
        }
        return true
    }

    /** Sets or changes the PIN; returns the one-time recovery code. */
    fun setPin(pin: String): String = repo.setPin(pin) ?: error("vault locked")

    fun verifyRecovery(code: String): Boolean = repo.verifyRecovery(code)

    fun hasRecovery(): Boolean = repo.hasRecovery()

    // ---- optional system biometric / device-credential unlock (PIN stays as fallback) -------

    fun biometricEnabled(): Boolean = repo.hasBiometricUnlock()

    fun biometricBlob(): String? = repo.biometricBlob()

    /** Call after the system prompt authenticated; [cipher] is the CryptoObject cipher (API 30+). */
    fun enableBiometric(cipher: javax.crypto.Cipher?): Boolean = repo.enableBiometricUnlock(cipher)

    /** Call after the system prompt authenticated; unlocks the vault on success. */
    fun verifyBiometric(cipher: javax.crypto.Cipher?): Boolean = repo.unlockWithBiometric(cipher)

    fun disableBiometric() {
        repo.disableBiometricUnlock()
    }

    fun disable() {
        repo.disablePin()
    }
}
