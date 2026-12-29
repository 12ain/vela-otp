package dev.velaotp.app

import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.otp.Totp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RFC 6238 Appendix B vectors plus display helpers. The watch implementation is checked against
 * the same vectors in watch-app/test/run.mjs, so a regression on either side shows up here.
 *
 * Secrets are Base32-encoded RFC secrets ("1234567890" repeated and truncated to 20/32/64 bytes),
 * assembled from 4-char chunks so every source line stays short and reviewable.
 */
class TotpTest {
    private fun b32(vararg parts: String) = parts.joinToString("")

    // base32 of the 20-byte RFC SHA-1 secret
    private val sha1Secret = b32(
        "GEZD", "GNBV", "GY3T", "QOJQ", "GEZD", "GNBV", "GY3T", "QOJQ"
    )

    // base32 of the 32-byte RFC SHA-256 secret
    private val sha256Secret = b32(
        "GEZD", "GNBV", "GY3T", "QOJQ", "GEZD", "GNBV", "GY3T", "QOJQ",
        "GEZD", "GNBV", "GY3T", "QOJQ", "GEZA"
    )

    // base32 of the 64-byte RFC SHA-512 secret
    private val sha512Secret = b32(
        "GEZD", "GNBV", "GY3T", "QOJQ", "GEZD", "GNBV", "GY3T", "QOJQ",
        "GEZD", "GNBV", "GY3T", "QOJQ", "GEZD", "GNBV", "GY3T", "QOJQ",
        "GEZD", "GNBV", "GY3T", "QOJQ", "GEZD", "GNBV", "GY3T", "QOJQ",
        "GEZD", "GNA"
    )

    private fun entry(secret: String, algorithm: String, digits: Int, period: Int = 30) =
        TotpEntry(id = "t", issuer = "RFC", account = "tester", secret = secret, algorithm = algorithm, digits = digits, period = period)

    @Test
    fun base32DecodesRfcSecrets() {
        assertEquals(20, Totp.decodeBase32(sha1Secret).size)
        assertEquals(32, Totp.decodeBase32(sha256Secret).size)
        assertEquals(64, Totp.decodeBase32(sha512Secret).size)
        // Every secret starts with the ASCII digits "1234567890".
        for (secret in listOf(sha1Secret, sha256Secret, sha512Secret)) {
            assertEquals("1234567890", String(Totp.decodeBase32(secret).copyOfRange(0, 10), Charsets.US_ASCII))
        }
        // Lowercase, spaces, dashes and '=' padding are tolerated.
        val messy = sha1Secret.lowercase().chunked(4).joinToString(" ") + "-"
        assertEquals(String(Totp.decodeBase32(sha1Secret), Charsets.US_ASCII), String(Totp.decodeBase32(messy), Charsets.US_ASCII))
        assertEquals(64, Totp.decodeBase32(sha512Secret + "=").size)
    }

    @Test
    fun rfc6238VectorsAt59Seconds() {
        val t = 59_000L
        assertEquals("94287082", Totp.code(entry(sha1Secret, "SHA1", 8), t))
        assertEquals("46119246", Totp.code(entry(sha256Secret, "SHA256", 8), t))
        assertEquals("90693936", Totp.code(entry(sha512Secret, "SHA512", 8), t))
    }

    @Test
    fun rfc6238VectorsAt1111111109Seconds() {
        val t = 1_111_111_109_000L
        assertEquals("07081804", Totp.code(entry(sha1Secret, "SHA1", 8), t))
        assertEquals("68084774", Totp.code(entry(sha256Secret, "SHA256", 8), t))
        assertEquals("25091201", Totp.code(entry(sha512Secret, "SHA512", 8), t))
    }

    @Test
    fun rfc6238VectorsAt1234567890Seconds() {
        val t = 1_234_567_890_000L
        assertEquals("89005924", Totp.code(entry(sha1Secret, "SHA1", 8), t))
        assertEquals("91819424", Totp.code(entry(sha256Secret, "SHA256", 8), t))
        assertEquals("93441116", Totp.code(entry(sha512Secret, "SHA512", 8), t))
    }

    @Test
    fun sixDigitCodesAreTheLastSixDigitsOfTheEightDigitCode() {
        val t = 59_000L
        assertEquals("287082", Totp.code(entry(sha1Secret, "SHA1", 6), t))
        assertEquals("119246", Totp.code(entry(sha256Secret, "SHA256", 6), t))
        assertEquals("693936", Totp.code(entry(sha512Secret, "SHA512", 6), t))
    }

    @Test
    fun matchesWatchVectorUsedInEndToEndTest() {
        // Same secret/time as the Python -> watch protocol -> TOTP end-to-end check.
        val e = TotpEntry(id = "x", issuer = "GitHub", account = "me@example.com", secret = sha1Secret)
        assertEquals("287082", Totp.code(e, 59_000L))
    }

    @Test
    fun periodAndDigitsAreHonoured() {
        // 60s period: the counter advances every 60s, so 0s and 59s match while 59s and 60s differ.
        val e = entry(sha1Secret, "SHA1", 6, period = 60)
        assertEquals(Totp.code(e, 0L), Totp.code(e, 59_000L))
        assertTrue(Totp.code(e, 59_000L) != Totp.code(e, 60_000L))
    }

    @Test
    fun unsupportedAlgorithmYieldsPlaceholderInsteadOfThrowing() {
        assertEquals("------", Totp.code(entry(sha1Secret, "MD5", 6), 59_000L))
        assertEquals("--------", Totp.code(entry(sha1Secret, "MD5", 8), 59_000L))
    }

    @Test
    fun groupingAndCountdownHelpers() {
        assertEquals("123 456", Totp.group("123456"))
        assertEquals("1234 5678", Totp.group("12345678"))
        assertEquals(1, Totp.remainingSeconds(30, 29_000L))
        assertEquals(30, Totp.remainingSeconds(30, 0L))
        assertEquals(15, Totp.remainingSeconds(30, 15_000L))
        assertTrue(Totp.isExpiring(30, 26_000L))
        assertFalse(Totp.isExpiring(30, 20_000L))
        assertEquals(0.5f, Totp.remainingFraction(30, 15_000L), 0.001f)
    }
}
