package dev.velaotp.app.model

/** Phone-tab search and filter (pure, unit-tested): query matches issuer / account / category. */
object EntryFilter {
    fun matches(entry: TotpEntry, query: String, status: SyncState?, category: String?): Boolean {
        if (status != null && entry.syncState != status) return false
        if (category != null && entry.category != category) return false
        val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        val haystack = (entry.issuer + "\u0000" + entry.account + "\u0000" + entry.category).lowercase()
        return tokens.all { haystack.contains(it) }
    }

    fun apply(entries: List<TotpEntry>, query: String, status: SyncState?, category: String?): List<TotpEntry> =
        entries.filter { matches(it, query, status, category) }
}
