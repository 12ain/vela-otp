package dev.velaotp.app

import dev.velaotp.app.model.SyncState
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.sync.Reconcile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconcileTest {
    private fun entry(id: String, issuer: String, account: String = "a", pinned: Boolean = false) =
        TotpEntry(id = id, issuer = issuer, account = account, secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", pinned = pinned)

    @Test
    fun identicalContentOnBothSidesMarksSyncedAndRespectsPinned() {
        val phone = listOf(entry("a", "GitHub").copy(synced = ""))
        val watch = listOf(entry("a", "GitHub"))
        val res = Reconcile.merge(phone, watch)
        assertEquals(SyncState.SYNCED, res.entries[0].syncState)
        assertTrue(res.conflicts.isEmpty() && res.watchOnly.isEmpty())

        // watch pinned differs -> content conflict, phone stays untouched (still UNHANDLED)
        val conflict = Reconcile.merge(phone, listOf(entry("a", "GitHub", pinned = true)))
        assertEquals(1, conflict.conflicts.size)
        assertEquals(SyncState.UNHANDLED, conflict.entries[0].syncState)
    }

    @Test
    fun watchOnlyEntriesAreReportedWithoutTouchingPhone() {
        val phone = listOf(entry("a", "GitHub"))
        val watch = listOf(entry("a", "GitHub"), entry("b", "WatchOnly"))
        val res = Reconcile.merge(phone, watch)
        assertEquals(1, res.entries.size)
        assertEquals(listOf("b"), res.watchOnly.map { it.id })
    }

    @Test
    fun previouslyPushedEntryMissingOnWatchBecomesPendingViaStale() {
        val pushed = entry("a", "GitHub").let { it.copy(synced = it.fingerprint()) }
        val res = Reconcile.merge(listOf(pushed), emptyList())
        assertEquals(TotpEntry.STALE, res.entries[0].synced)
        assertEquals(SyncState.PENDING, res.entries[0].syncState)
        // an entry that was never pushed stays UNHANDLED when missing on the watch
        val res2 = Reconcile.merge(listOf(entry("a", "GitHub")), emptyList())
        assertEquals("", res2.entries[0].synced)
        assertEquals(SyncState.UNHANDLED, res2.entries[0].syncState)
    }

    @Test
    fun localOnlyEntryStillOnWatchIsFlaggedButKeepsLocalOnlyState() {
        val local = entry("a", "GitHub").copy(watch = false)
        val res = Reconcile.merge(listOf(local), listOf(entry("a", "GitHub")))
        assertEquals(listOf("a"), res.localOnlyOnWatch.map { it.id })
        assertEquals(SyncState.LOCAL_ONLY, res.entries[0].syncState)
        assertTrue(res.conflicts.isEmpty())
    }

    @Test
    fun editedPhoneEntryIsAConflictAndStaysPending() {
        val pushed = entry("a", "GitHub").let { it.copy(synced = it.fingerprint()) }
        val edited = pushed.copy(account = "new@example.com")
        val res = Reconcile.merge(listOf(edited), listOf(entry("a", "GitHub")))
        assertEquals(1, res.conflicts.size)
        assertEquals("new@example.com", res.conflicts[0].phone.account)
        assertEquals(SyncState.PENDING, res.entries[0].syncState)
    }
}
