package dev.velaotp.app

import dev.velaotp.app.data.EntryCodec
import dev.velaotp.app.model.TotpEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryCodecTest {
    @Test
    fun roundTripsEntries() {
        val entries = listOf(
            TotpEntry("a5d4615a277cf8c3", "GitHub", "me@example.com", "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", "SHA1", 6, 30, "开发", true),
            TotpEntry("2e98bbb124772e3c", "Cloud", "ops@corp", "JBSWY3DPEHPK3PXP3HI7K4QN6FZ5C2TA", "SHA256", 8, 60, "默认", false)
        )
        assertEquals(entries, EntryCodec.decode(EntryCodec.encode(entries)))
    }

    @Test
    fun toleratesCorruptStorageAndSkipsInvalidSecrets() {
        assertTrue(EntryCodec.decode("not json").isEmpty())
        val decoded = EntryCodec.decode(
            "[{\"id\":\"x\",\"issuer\":\"A\",\"account\":\"\",\"secret\":\"SHORT\"}," +
                "{\"id\":\"\",\"issuer\":\"B\",\"account\":\"u\",\"secret\":\"GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ\"}]"
        )
        assertEquals(1, decoded.size)
        assertEquals("B", decoded[0].issuer)
        assertEquals("a5d4615a277cf8c3".length, decoded[0].id.length)
    }
}
