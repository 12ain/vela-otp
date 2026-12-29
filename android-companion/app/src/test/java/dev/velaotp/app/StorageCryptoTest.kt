package dev.velaotp.app

import dev.velaotp.app.data.BackupManager
import dev.velaotp.app.data.CryptoBox
import dev.velaotp.app.data.WrapBlob
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.model.WatchSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageCryptoTest {
    private val secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    private fun entries() = listOf(
        TotpEntry(id = "a", issuer = "GitHub", account = "me@example.com", secret = secret, category = "开发", pinned = true, synced = "abc123"),
        TotpEntry(id = "b", issuer = "Cloudflare", account = "ops", secret = secret, algorithm = "SHA256", digits = 8, period = 60, watch = false)
    )

    @Test
    fun aesGcmRoundTripAndTamperDetection() {
        val key = CryptoBox.deriveKey("passphrase", ByteArray(16) { 1 }, 1000)
        val blob = CryptoBox.encrypt(key, "hello 世界".toByteArray())
        assertTrue(blob.startsWith("v1:"))
        assertEquals("hello 世界", String(CryptoBox.decrypt(key, blob)!!))
        // wrong key
        val other = CryptoBox.deriveKey("passphrase2", ByteArray(16) { 1 }, 1000)
        assertNull(CryptoBox.decrypt(other, blob))
        // tampered ciphertext
        val chars = blob.toCharArray()
        chars[chars.size - 2] = if (chars[chars.size - 2] == 'A') 'B' else 'A'
        assertNull(CryptoBox.decrypt(key, String(chars)))
        assertNull(CryptoBox.decrypt(key, "not-a-blob"))
    }

    @Test
    fun deriveKeyIsDeterministicPerSaltAndRounds() {
        val a = CryptoBox.deriveKey("123456", ByteArray(16) { 5 }, 1000)
        val b = CryptoBox.deriveKey("123456", ByteArray(16) { 5 }, 1000)
        val c = CryptoBox.deriveKey("123456", ByteArray(16) { 6 }, 1000)
        assertTrue(a.contentEquals(b))
        assertFalse(a.contentEquals(c))
        assertEquals(32, a.size)
    }

    @Test
    fun backupRoundTripRestoresEntriesSnapshotAndTheme() {
        val payload = BackupManager.Payload(entries(), WatchSnapshot(entries().reversed(), 123456L), "ocean")
        val text = BackupManager.encode(payload, "correct horse")
        // nothing sensitive in plaintext
        assertFalse(text.contains(secret))
        assertFalse(text.contains("GitHub"))
        assertFalse(text.contains("Cloudflare"))
        val decoded = BackupManager.decode(text, "correct horse")!!
        assertEquals(2, decoded.entries.size)
        assertEquals(payload.entries, decoded.entries)
        assertEquals("ocean", decoded.themeId)
        assertNotNull(decoded.snapshot)
        assertEquals(123456L, decoded.snapshot!!.pulledAt)
        assertEquals(payload.entries.reversed(), decoded.snapshot!!.items)
    }

    @Test
    fun backupRejectsWrongPassphraseForeignFilesAndTampering() {
        val text = BackupManager.encode(BackupManager.Payload(entries(), null, "ink"), "correct horse")
        assertNull(BackupManager.decode(text, "wrong pass"))
        assertNull(BackupManager.decode("{\"format\":\"other\"}", "correct horse"))
        assertNull(BackupManager.decode("not json", "correct horse"))
        assertNull(BackupManager.decode(text.replace("\"version\": 1", "\"version\": 9"), "correct horse"))
        val tampered = text.replace("\"data\": \"v1:", "\"data\": \"v1:A")
        assertNull(BackupManager.decode(tampered, "correct horse"))
    }

    @Test
    fun backupPayloadWithoutSnapshotWorks() {
        val text = BackupManager.encode(BackupManager.Payload(entries(), null, null), "123456")
        val decoded = BackupManager.decode(text, "123456")!!
        assertEquals(2, decoded.entries.size)
        assertNull(decoded.snapshot)
        assertNull(decoded.themeId)
    }

    @Test
    fun wrapBlobPacksIvAndCiphertextAndRejectsMalformedInput() {
        val iv = ByteArray(12) { it.toByte() }
        val ct = ByteArray(20) { (it * 3).toByte() }
        val blob = WrapBlob.pack("b1:", iv, ct)
        assertTrue(blob.startsWith("b1:"))
        val (outIv, outCt) = WrapBlob.split("b1:", blob)!!
        assertTrue(iv.contentEquals(outIv))
        assertTrue(ct.contentEquals(outCt))
        // wrong prefix, garbage base64, missing ciphertext and truncated IV are all rejected
        assertNull(WrapBlob.split("d1:", blob))
        assertNull(WrapBlob.split("b1:", "b1:not base64!!"))
        assertNull(WrapBlob.split("b1:", "b1:" + CryptoBox.b64(ByteArray(12))))
        assertNull(WrapBlob.split("b1:", "b1:" + CryptoBox.b64(ByteArray(5))))
        assertNull(WrapBlob.split("b1:", ""))
    }
}
