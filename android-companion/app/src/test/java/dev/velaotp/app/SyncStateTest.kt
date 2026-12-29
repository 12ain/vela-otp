package dev.velaotp.app

import dev.velaotp.app.data.BitwardenImporter
import dev.velaotp.app.data.EntryCodec
import dev.velaotp.app.model.SyncState
import dev.velaotp.app.model.TotpEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncStateTest {
    private val base = TotpEntry(
        id = "a5d4615a277cf8c3",
        issuer = "GitHub",
        account = "me@example.com",
        secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    )

    @Test
    fun newEntryIsUnhandledUntilTouchedAndSyncedOncePushed() {
        // Untouched data defaults to UNHANDLED; only an explicit LOCAL_ONLY choice leaves it out.
        assertEquals(SyncState.UNHANDLED, base.syncState)
        assertEquals(SyncState.PENDING, base.copy(synced = "stale").syncState)
        val synced = base.copy(synced = base.fingerprint())
        assertEquals(SyncState.SYNCED, synced.syncState)
    }

    @Test
    fun editingAnyDisplayedFieldTurnsSyncedBackToPending() {
        val synced = base.copy(synced = base.fingerprint())
        val edits = listOf(
            synced.copy(issuer = "GitLab"),
            synced.copy(account = "other@example.com"),
            synced.copy(secret = "JBSWY3DPEHPK3PXP3HI7K4QN6FZ5C2TA"),
            synced.copy(algorithm = "SHA256"),
            synced.copy(digits = 8),
            synced.copy(period = 60),
            synced.copy(category = "工作"),
            synced.copy(pinned = true)
        )
        edits.forEach { edited ->
            assertNotEquals(edited.fingerprint(), synced.fingerprint())
            assertEquals(SyncState.PENDING, edited.syncState)
        }
    }

    @Test
    fun watchToggleOverridesFingerprintState() {
        val synced = base.copy(synced = base.fingerprint())
        assertEquals(SyncState.LOCAL_ONLY, synced.copy(watch = false).syncState)
        assertEquals(SyncState.LOCAL_ONLY, base.copy(watch = false).syncState)
    }

    @Test
    fun codecPersistsWatchFlagAndFingerprint() {
        val synced = base.copy(synced = base.fingerprint(), watch = false)
        val decoded = EntryCodec.decode(EntryCodec.encode(listOf(synced))).single()
        assertEquals(synced, decoded)
        assertEquals(SyncState.LOCAL_ONLY, decoded.syncState)
    }

    @Test
    fun decodeDefaultsLegacyEntriesToWatchEnabledAndUnpushed() {
        val legacy = "[{\"id\":\"x1\",\"issuer\":\"GitHub\",\"account\":\"a\",\"secret\":\"GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ\"}]"
        val decoded = EntryCodec.decode(legacy).single()
        assertTrue(decoded.watch)
        assertEquals("", decoded.synced)
        assertEquals(SyncState.UNHANDLED, decoded.syncState)
    }

    @Test
    fun mergeKeepsLocalWatchChoiceAndFingerprint() {
        val existing = base.copy(watch = false, synced = "fingerprint")
        val reimported = base.copy(account = "new@example.com")
        val merged = BitwardenImporter.merge(listOf(existing), listOf(reimported)).single()
        assertEquals("new@example.com", merged.account)
        assertEquals(false, merged.watch)
        assertEquals("fingerprint", merged.synced)
        // fingerprint no longer matches because the account changed -> pending once watch is re-enabled
        assertEquals(SyncState.LOCAL_ONLY, merged.syncState)
        assertEquals(SyncState.PENDING, merged.copy(watch = true).syncState)
    }
}
