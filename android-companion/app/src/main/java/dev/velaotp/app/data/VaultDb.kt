package dev.velaotp.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * SQLite storage for the companion app. All user data lives here (schema-versioned so app updates
 * keep it); sensitive payloads are encrypted by [VaultRepository] before being written.
 *
 * Tables:
 *  - entries(id TEXT PRIMARY KEY, payload TEXT, pos INTEGER, updated_at INTEGER)
 *  - kv(k TEXT PRIMARY KEY, v TEXT NOT NULL)   security blobs, encrypted snapshot, flags
 */
class VaultDb(context: Context) : SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE entries (id TEXT PRIMARY KEY, payload TEXT NOT NULL, pos INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future schema migrations go here; additive columns keep existing rows.
    }

    fun kvGet(key: String): String? {
        readableDatabase.rawQuery("SELECT v FROM kv WHERE k = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun kvPut(key: String, value: String) {
        val cv = ContentValues().apply {
            put("k", key)
            put("v", value)
        }
        writableDatabase.insertWithOnConflict("kv", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun kvDelete(key: String) {
        writableDatabase.delete("kv", "k = ?", arrayOf(key))
    }

    fun countEntries(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM entries", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    /** Returns rows ordered by position: list of (id, payload). */
    fun loadEntryRows(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        readableDatabase.rawQuery("SELECT id, payload FROM entries ORDER BY pos ASC", null).use { c ->
            while (c.moveToNext()) out.add(c.getString(0) to c.getString(1))
        }
        return out
    }

    /** Atomically replaces the whole entry table with [rows] (id, payload). */
    fun replaceEntries(rows: List<Pair<String, String>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("entries", null, null)
            val now = System.currentTimeMillis()
            rows.forEachIndexed { index, (id, payload) ->
                val cv = ContentValues().apply {
                    put("id", id)
                    put("payload", payload)
                    put("pos", index)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("entries", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        const val NAME = "velaotp.db"
        const val VERSION = 1
    }
}
