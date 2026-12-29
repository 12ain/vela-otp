package dev.velaotp.app.data

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import dev.velaotp.app.model.TotpEntry

/**
 * QR decoding on-device with ZXing core (no network, no Play Services).
 * [decodeLuminance] takes a grayscale plane (camera Y plane) and returns the QR text or null.
 * [parseOtpAuth] turns an otpauth:// URI into a fresh entry (watch=true, synced="" -> UNHANDLED),
 * exactly like an imported entry.
 */
object QrPayload {
    private val HINTS: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8"
    )

    fun decodeLuminance(luma: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || luma.size < width * height) return null
        val source = try {
            PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
        } catch (_: Exception) {
            return null
        }
        val reader = MultiFormatReader()
        reader.setHints(HINTS)
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    fun parseOtpAuth(text: String): TotpEntry? = try {
        OtpAuthParser.parse(text.trim())
    } catch (_: Exception) {
        null
    }
}
