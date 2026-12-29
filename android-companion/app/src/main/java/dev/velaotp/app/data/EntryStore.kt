package dev.velaotp.app.data

import android.content.Context
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.model.WatchSnapshot

/**
 * DB-backed entry + snapshot store. All payloads are AES-256-GCM encrypted inside SQLite by
 * [VaultRepository]; this class just keeps the small API the UI already uses.
 */
class EntryStore(context: Context) {
    private val repo = VaultRepository.get(context)

    fun load(): List<TotpEntry> = repo.loadEntries()

    fun save(entries: List<TotpEntry>) = repo.saveEntries(entries)

    fun clear() = repo.clearEntries()

    fun loadSnapshot(): WatchSnapshot? = repo.loadSnapshot()

    fun saveSnapshot(items: List<TotpEntry>, at: Long = System.currentTimeMillis()) = repo.saveSnapshot(items, at)

    fun clearSnapshot() = repo.clearSnapshot()
}
