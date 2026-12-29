package dev.velaotp.app

import dev.velaotp.app.data.PinCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PinCryptoTest {
    @Test
    fun validatesPinShape() {
        assertTrue(PinCrypto.isValidPin("123456"))
        assertTrue(PinCrypto.isValidPin("12345678"))
        assertTrue(PinCrypto.isValidPin("123456789012"))
        assertFalse(PinCrypto.isValidPin("12345"))
        assertFalse(PinCrypto.isValidPin("1234567890123"))
        assertFalse(PinCrypto.isValidPin("12345a"))
        assertFalse(PinCrypto.isValidPin(""))
    }

    @Test
    fun hashIsDeterministicPerSaltAndDiffersAcrossSaltsAndPins() {
        val saltA = ByteArray(16) { it.toByte() }
        val saltB = ByteArray(16) { (it + 1).toByte() }
        val a1 = PinCrypto.hash("123456", saltA, 1000)
        val a2 = PinCrypto.hash("123456", saltA, 1000)
        assertTrue(PinCrypto.constantTimeEquals(a1, a2))
        assertFalse(PinCrypto.constantTimeEquals(a1, PinCrypto.hash("123457", saltA, 1000)))
        assertFalse(PinCrypto.constantTimeEquals(a1, PinCrypto.hash("123456", saltB, 1000)))
        assertEquals(32, a1.size)
    }

    @Test
    fun matchesRfc2898VectorForPbkdf2HmacSha256() {
        // RFC 7914 / PBKDF2-HMAC-SHA256 test vector: P="password", S="salt", c=2, dkLen=32.
        // First 32 bytes of PBKDF2-HMAC-SHA256("password", "salt", 2).
        val expected = "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43"
        val actual = PinCrypto.hash("password", "salt".toByteArray(), 2).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals(expected, actual)
    }

    @Test
    fun base64RoundTripAndRejectsGarbage() {
        val bytes = ByteArray(16).also { Random(1).nextBytes(it) }
        assertTrue(PinCrypto.constantTimeEquals(bytes, PinCrypto.decode(PinCrypto.encode(bytes))!!))
        assertEquals(null, PinCrypto.decode("%%% not base64 %%%"))
        assertFalse(PinCrypto.constantTimeEquals(byteArrayOf(1, 2), byteArrayOf(1, 2, 3)))
    }

    @Test
    fun recoveryCodeHasExpectedShapeAndIsNormalized() {
        val code = PinCrypto.generateRecoveryCode()
        // XXXX-XXXX-XXXX
        assertEquals(14, code.length)
        assertTrue(PinCrypto.isValidRecovery(code))
        assertTrue(PinCrypto.isValidRecovery(code.lowercase().replace("-", " ")))
        assertTrue(PinCrypto.isValidRecovery(code.replace("-", "")))
        assertEquals(12, PinCrypto.normalizeRecovery(code).length)
        assertFalse(PinCrypto.isValidRecovery("ABC"))
        // no look-alike characters in the alphabet
        val normalized = PinCrypto.normalizeRecovery(code)
        for (bad in listOf('0', '1', 'I', 'L', 'O')) assertFalse(normalized.contains(bad))
        // two generated codes differ with overwhelming probability
        assertFalse(PinCrypto.normalizeRecovery(PinCrypto.generateRecoveryCode()) == normalized &&
            PinCrypto.normalizeRecovery(PinCrypto.generateRecoveryCode()) == normalized)
    }

    @Test
    fun recoveryCodeHashesLikePin() {
        val code = PinCrypto.generateRecoveryCode()
        val salt = ByteArray(16) { 7 }
        val a = PinCrypto.hash(PinCrypto.normalizeRecovery(code), salt, 1000)
        val b = PinCrypto.hash(PinCrypto.normalizeRecovery(code.lowercase().replace("-", " ")), salt, 1000)
        assertTrue(PinCrypto.constantTimeEquals(a, b))
        val other = PinCrypto.generateRecoveryCode()
        if (PinCrypto.normalizeRecovery(other) != PinCrypto.normalizeRecovery(code)) {
            assertFalse(PinCrypto.constantTimeEquals(a, PinCrypto.hash(PinCrypto.normalizeRecovery(other), salt, 1000)))
        }
    }
}
