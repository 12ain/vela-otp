package dev.velaotp.app

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import dev.velaotp.app.data.QrPayload
import dev.velaotp.app.model.SyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QrPayloadTest {
    private val uri = "otpauth://totp/GitHub:me@example.com?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=GitHub&algorithm=SHA256&digits=8&period=60"

    /** Rasterizes a QR code to a luminance plane exactly as the camera analyzer would hand it over. */
    private fun qrLuminance(text: String, size: Int = 320): Pair<ByteArray, Int> {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val luma = ByteArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                luma[y * size + x] = if (matrix.get(x, y)) 0 else 255.toByte()
            }
        }
        return luma to size
    }

    @Test
    fun decodesOtpauthQrFromLuminancePlane() {
        val (luma, size) = qrLuminance(uri)
        assertEquals(uri, QrPayload.decodeLuminance(luma, size, size))
    }

    @Test
    fun parsedEntryIsUnhandledAndMatchesImportSemantics() {
        val (luma, size) = qrLuminance(uri)
        val entry = QrPayload.parseOtpAuth(QrPayload.decodeLuminance(luma, size, size)!!)!!
        assertEquals("GitHub", entry.issuer)
        assertEquals("me@example.com", entry.account)
        assertEquals("SHA256", entry.algorithm)
        assertEquals(8, entry.digits)
        assertEquals(60, entry.period)
        assertEquals(true, entry.watch)
        assertEquals("", entry.synced)
        assertEquals(SyncState.UNHANDLED, entry.syncState)
        assertEquals(16, entry.id.length)
    }

    @Test
    fun rejectsNonOtpContentAndMalformedPlanes() {
        val (luma, size) = qrLuminance("https://example.com/not-otp")
        assertNotNull(QrPayload.decodeLuminance(luma, size, size))
        assertNull(QrPayload.parseOtpAuth("https://example.com/not-otp"))
        assertNull(QrPayload.parseOtpAuth("otpauth://totp/Bad?secret=!!!"))
        assertNull(QrPayload.decodeLuminance(ByteArray(10), 100, 100))
        assertNull(QrPayload.parseOtpAuth(""))
    }
}
