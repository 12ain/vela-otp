package dev.velaotp.app.data

import android.content.Context
import dev.velaotp.app.model.TotpEntry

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

    private companion object {
        const val PREFS = "velaotp_entries"
        const val KEY_ENTRIES = "entries_v1"
    }
}
