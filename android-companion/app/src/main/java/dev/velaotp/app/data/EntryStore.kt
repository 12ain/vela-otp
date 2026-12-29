package dev.velaotp.app.data

import android.content.Context
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.model.WatchSnapshot

/**
 * Local persistence in the app-private SharedPreferences file.
 * NOTE: entries are stored as plaintext JSON in the app sandbox (same trust model as the watch's
 * encrypted vault only after it is pushed). Do not back up or share this file.
 */
class EntryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): List<TotpEntry> = EntryCodec.decode(prefs.getString(KEY_ENTRIES, "[]") ?: "[]")

    fun save(entries: List<TotpEntry>) {
        prefs.edit().putString(KEY_ENTRIES, EntryCodec.encode(entries)).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_ENTRIES).apply()
    }

    /** Last snapshot read from the watch (velaotp.state); null when never pulled. */
    fun loadSnapshot(): WatchSnapshot? {
        val at = prefs.getLong(KEY_SNAPSHOT_AT, 0L)
        val json = prefs.getString(KEY_SNAPSHOT_ITEMS, null) ?: return null
        if (at <= 0L) return null
        return WatchSnapshot(EntryCodec.decode(json), at)
    }

    fun saveSnapshot(items: List<TotpEntry>, at: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putLong(KEY_SNAPSHOT_AT, at)
            .putString(KEY_SNAPSHOT_ITEMS, EntryCodec.encode(items))
            .apply()
    }

    private companion object {
        const val PREFS = "velaotp_entries"
        const val KEY_ENTRIES = "entries_v1"
        const val KEY_SNAPSHOT_AT = "snapshot_at"
        const val KEY_SNAPSHOT_ITEMS = "snapshot_items"
    }
}
