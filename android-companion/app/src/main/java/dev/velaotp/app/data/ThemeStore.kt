package dev.velaotp.app.data

import android.content.Context

/** Persists the selected UI theme id ("ink" / "day" / "ocean" / "forest"). */
object ThemeStore {
    private const val PREFS = "velaotp_ui"
    private const val KEY_THEME = "theme_id"

    fun load(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME, "ink") ?: "ink"

    fun save(context: Context, id: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME, id).apply()
    }
}
