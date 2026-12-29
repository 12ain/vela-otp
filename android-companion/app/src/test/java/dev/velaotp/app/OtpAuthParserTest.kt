package dev.velaotp.app

import dev.velaotp.app.data.OtpAuthException
import dev.velaotp.app.data.OtpAuthParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpAuthParserTest {
    private val secretA = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"

    @Test
    fun parsesFullUriWithAllParameters() {
        val entry = OtpAuthParser.parse(
            "otpauth://totp/GitHub:me%40example.com?secret=$secretA&issuer=GitHub&algorithm=SHA256&digits=8&period=60",
            category = "开发",
            pinned = true
        )
        assertEquals("GitHub", entry.issuer)
        assertEquals("me@example.com", entry.account)
        assertEquals(secretA, entry.secret)
        assertEquals("SHA256", entry.algorithm)
        assertEquals(8, entry.digits)
        assertEquals(60, entry.period)
        assertEquals("开发", entry.category)
        assertTrue(entry.pinned)
    }

    @Test
    fun appliesDefaultsAndLowercaseSecret() {
        val entry = OtpAuthParser.parse("otpauth://totp/ACME%20Co:john@example.com?secret=${secretA.lowercase()}")
        assertEquals("ACME Co", entry.issuer)
        assertEquals("john@example.com", entry.account)
        assertEquals(secretA, entry.secret)
        assertEquals("SHA1", entry.algorithm)
        assertEquals(6, entry.digits)
        assertEquals(30, entry.period)
        assertEquals("默认", entry.category)
        assertFalse(entry.pinned)
    }

    @Test
    fun labelWithoutColonFallsBackToIssuerParam() {
        val entry = OtpAuthParser.parse("otpauth://totp/alice%40example.com?secret=$secretA&issuer=Example&digits=8")
        assertEquals("Example", entry.issuer)
        assertEquals("alice@example.com", entry.account)
        assertEquals(8, entry.digits)
    }

    @Test
    fun idMatchesCrossLanguageVector() {
        // Same vector as tests/test_bw2otpauth.py and watch-app protocol tests.
        assertEquals("a5d4615a277cf8c3", OtpAuthParser.computeId("GitHub", "me@example.com", secretA))
        assertEquals("2e98bbb124772e3c", OtpAuthParser.computeId("Cloud", "ops@corp", "JBSWY3DPEHPK3PXP3HI7K4QN6FZ5C2TA"))
    }

    @Test
    fun normalizesSpacedAndPaddedSecret() {
        val spaced = secretA.substring(0, 8) + " " + secretA.substring(8, 16) + "-" + secretA.substring(16) + "="
        assertEquals(secretA, OtpAuthParser.normalizeSecret(spaced))
        assertTrue(OtpAuthParser.isValidSecret(secretA))
        assertFalse(OtpAuthParser.isValidSecret("SHORT"))
        assertFalse(OtpAuthParser.isValidSecret("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ8"))
        assertFalse(OtpAuthParser.isValidSecret("UOIHHASIDM7CHYUTNFJPJLTXBL7MDMR0"))
    }

    @Test
    fun rejectsUnsupportedInputs() {
        val bad = listOf(
            "otpauth://totp/X:y?secret=SHORT",
            "otpauth://totp/X:y?secret=$secretA&algorithm=MD5",
            "otpauth://totp/X:y?secret=$secretA&digits=7",
            "otpauth://totp/X:y?secret=$secretA&period=10",
            "otpauth://totp/X:y?secret=$secretA&encoder=steam",
            "otpauth://hotp/X:y?secret=$secretA&counter=1",
            "https://example.com"
        )
        bad.forEach { uri ->
            val failed = try {
                OtpAuthParser.parse(uri)
                false
            } catch (_: OtpAuthException) {
                true
            }
            assertTrue("should reject $uri", failed)
        }
    }
}
