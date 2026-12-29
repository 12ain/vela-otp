package dev.velaotp.app.data

import android.content.Context

/** Persists the selected UI theme id in the app database (migrates the old prefs value once). */
object ThemeStore {
    /** Light theme used for fresh installs and as the fallback for unknown theme ids. */
    const val DEFAULT_ID = "day"
    private const val KV_THEME = "theme"
    private const val LEGACY_PREFS = "velaotp_ui"

    fun load(context: Context): String {
        val db = VaultDb(context)
        db.kvGet(KV_THEME)?.let { return it }
        val legacy = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE).getString("theme_id", null)
        if (legacy != null) {
            db.kvPut(KV_THEME, legacy)
            context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
            return legacy
        }
        return DEFAULT_ID
    }

    fun save(context: Context, id: String) {
        VaultDb(context).kvPut(KV_THEME, id)
    }
}
