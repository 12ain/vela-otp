package dev.velaotp.app.otp

import dev.velaotp.app.model.TotpEntry
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * RFC 6238 TOTP on the JVM (javax.crypto), so the phone can show the same code the watch computes
 * offline. Mirrors watch-app/src/common/scripts/totp.js: same Base32 alphabet, same counter,
 * same dynamic truncation, same placeholder ("------") when the algorithm is unsupported.
 *
 * No Android APIs here: this object runs in plain JVM unit tests.
 */
object Totp {
    private val MAC_ALGORITHMS = mapOf(
        "SHA1" to "HmacSHA1",
        "SHA256" to "HmacSHA256",
        "SHA512" to "HmacSHA512"
    )
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /** Decodes unpadded Base32 (whitespace, '=' and '-' ignored, case-insensitive). */
    fun decodeBase32(input: String): ByteArray {
        val out = ArrayList<Byte>(input.length * 5 / 8 + 1)
        var buffer = 0
        var bits = 0
        for (ch in input) {
            val value = when (ch) {
                '=', ' ', '\t', '\n', '\r', '-' -> continue
                else -> BASE32_ALPHABET.indexOf(ch.uppercaseChar())
            }
            if (value < 0) throw IllegalArgumentException("invalid base32 character")
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer ushr bits) and 0xff).toByte())
            }
        }
        return out.toByteArray()
    }

    /** RFC 4226 HOTP for an arbitrary counter, zero-padded to [digits]. */
    fun hotp(key: ByteArray, counter: Long, algorithm: String, digits: Int): String {
        val macName = MAC_ALGORITHMS[algorithm.uppercase()] ?: throw IllegalArgumentException("unsupported algorithm: $algorithm")
        val message = ByteArray(8)
        for (i in 0 until 8) message[i] = ((counter ushr (8 * (7 - i))) and 0xff).toByte()
        val mac = Mac.getInstance(macName)
        mac.init(SecretKeySpec(key, macName))
        val digest = mac.doFinal(message)
        val offset = digest[digest.size - 1].toInt() and 0x0f
        val binary = ((digest[offset].toInt() and 0x7f) shl 24) or
            ((digest[offset + 1].toInt() and 0xff) shl 16) or
            ((digest[offset + 2].toInt() and 0xff) shl 8) or
            (digest[offset + 3].toInt() and 0xff)
        val modulus = POWERS_OF_TEN[digits.coerceIn(6, 8)]
        return (binary % modulus).toString().padStart(digits, '0')
    }

    /** TOTP for [epochMs] (wall clock, milliseconds) with the entry's algorithm/digits/period. */
    fun code(entry: TotpEntry, epochMs: Long): String = code(
        secret = entry.secret,
        algorithm = entry.algorithm,
        digits = entry.digits,
        period = entry.period,
        epochMs = epochMs
    )

    fun code(secret: String, algorithm: String, digits: Int, period: Int, epochMs: Long): String {
        return try {
            val key = decodeBase32(secret)
            val counter = Math.floorDiv(Math.floorDiv(epochMs, 1000L), period.toLong())
            hotp(key, counter, algorithm, digits)
        } catch (_: Exception) {
            // Same contract as the watch: a bad algorithm or secret yields a neutral placeholder
            // instead of crashing the list while the user is reading other entries.
            "-".repeat(digits)
        }
    }

    /** "123 456" for 6 digits, "1234 5678" for 8; other lengths are returned as-is. */
    fun group(code: String): String = when (code.length) {
        6 -> code.substring(0, 3) + " " + code.substring(3)
        8 -> code.substring(0, 4) + " " + code.substring(4)
        else -> code
    }

    fun remainingSeconds(period: Int, epochMs: Long): Int {
        val periodMs = period * 1000L
        val remainingMs = periodMs - Math.floorMod(epochMs, periodMs)
        return ((remainingMs + 999) / 1000).toInt()
    }

    /** Fraction of the period still left, 0f..1f, used for the per-row countdown bar. */
    fun remainingFraction(period: Int, epochMs: Long): Float {
        val periodMs = period * 1000L
        val remainingMs = periodMs - Math.floorMod(epochMs, periodMs)
        return (remainingMs.toFloat() / periodMs.toFloat()).coerceIn(0f, 1f)
    }

    fun isExpiring(period: Int, epochMs: Long): Boolean {
        val periodMs = period * 1000L
        return periodMs - Math.floorMod(epochMs, periodMs) <= 5000L
    }

    private val POWERS_OF_TEN = intArrayOf(1, 10, 100, 1000, 10000, 100000, 1000000, 10000000, 100000000)
}
