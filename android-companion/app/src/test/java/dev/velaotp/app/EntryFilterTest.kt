package dev.velaotp.app

import dev.velaotp.app.model.EntryFilter
import dev.velaotp.app.model.SyncState
import dev.velaotp.app.model.TotpEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class EntryFilterTest {
    private val secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    private fun e(issuer: String, account: String, category: String, watch: Boolean = true, synced: String = "") =
        TotpEntry(id = issuer.lowercase(), issuer = issuer, account = account, secret = secret, category = category, watch = watch, synced = synced)

    private val github = e("GitHub", "me@example.com", "开发")
    private val cloudflare = e("Cloudflare", "ops@example.com", "工作")
    private val nas = e("个人 NAS", "velaadmin", "默认", watch = false)
    private val stale = e("GitHub Enterprise", "admin@corp", "工作").let { it.copy(synced = "stale") }

    private val all = listOf(github, cloudflare, nas, stale)

    @Test
    fun queryMatchesIssuerAccountAndCategoryIgnoringCase() {
        assertEquals(listOf("GitHub", "GitHub Enterprise"), EntryFilter.apply(all, "github", null, null).map { it.issuer })
        assertEquals(listOf("Cloudflare"), EntryFilter.apply(all, "OPS@EXAMPLE.COM", null, null).map { it.issuer })
        assertEquals(listOf("GitHub"), EntryFilter.apply(all, "github 开发", null, null).map { it.issuer })
        assertEquals(all.size, EntryFilter.apply(all, "   ", null, null).size)
        assertEquals(0, EntryFilter.apply(all, "no-such-entry", null, null).size)
    }

    @Test
    fun statusFilterFollowsDerivedState() {
        assertEquals(listOf("Cloudflare", "GitHub"), EntryFilter.apply(all, "", SyncState.UNHANDLED, null).map { it.issuer }.sorted())
        assertEquals(listOf("个人 NAS"), EntryFilter.apply(all, "", SyncState.LOCAL_ONLY, null).map { it.issuer })
        assertEquals(listOf("GitHub Enterprise"), EntryFilter.apply(all, "", SyncState.PENDING, null).map { it.issuer })
        assertEquals(0, EntryFilter.apply(all, "", SyncState.SYNCED, null).size)
    }

    @Test
    fun categoryAndCombinedFilters() {
        assertEquals(listOf("Cloudflare", "GitHub Enterprise"), EntryFilter.apply(all, "", null, "工作").map { it.issuer }.sorted())
        assertEquals(listOf("GitHub Enterprise"), EntryFilter.apply(all, "github", SyncState.PENDING, "工作").map { it.issuer })
        assertEquals(0, EntryFilter.apply(all, "github", SyncState.LOCAL_ONLY, "工作").size)
    }
}
