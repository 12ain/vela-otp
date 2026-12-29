package dev.velaotp.app.data

import android.content.Context
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.model.WatchSnapshot
import org.json.JSONArray
import org.json.JSONObject

/**
 * Portable, passphrase-encrypted backup file for this standalone app.
 *
 * File shape (JSON):
 * {
 *   "format": "velaotp-backup", "version": 1,
 *   "kdf": "PBKDF2WithHmacSHA256", "rounds": 120000, "salt": "<b64>",
 *   "cipher": "AES-256-GCM", "data": "v1:<b64 nonce||ciphertext>"
 * }
 * The decrypted payload carries entries (with sync states), the watch snapshot and the theme id,
 * so importing on a new phone restores the same state. PIN/KEK material is never exported.
 */
object BackupManager {
    const val FORMAT = "velaotp-backup"
    const val VERSION = 1
    const val MIN_PASSPHRASE = 6

    data class Payload(
        val entries: List<TotpEntry>,
        val snapshot: WatchSnapshot?,
        val themeId: String?
    )

    fun encode(payload: Payload, passphrase: String): String {
        require(passphrase.length >= MIN_PASSPHRASE) { "passphrase too short" }
        val body = JSONObject()
            .put("entries", JSONArray(EntryCodec.encode(payload.entries)))
            .put("theme", payload.themeId ?: "")
        payload.snapshot?.let {
            body.put("snapshotAt", it.pulledAt)
            body.put("snapshotItems", JSONArray(EntryCodec.encode(it.items)))
        }
        val salt = CryptoBox.randomBytes(16)
        val rounds = CryptoBox.PBKDF2_ROUNDS
        val key = CryptoBox.deriveKey(passphrase, salt, rounds)
        val blob = CryptoBox.encrypt(key, body.toString().toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("kdf", "PBKDF2WithHmacSHA256")
            .put("rounds", rounds)
            .put("salt", CryptoBox.b64(salt))
            .put("cipher", "AES-256-GCM")
            .put("data", blob)
            .toString(2)
    }

    /** Returns null on wrong passphrase, tampered content or foreign file. */
    fun decode(text: String, passphrase: String): Payload? {
        return try {
            val root = JSONObject(text)
            if (root.optString("format") != FORMAT) return null
            if (root.optInt("version", -1) != VERSION) return null
            val rounds = root.optInt("rounds", 0)
            if (rounds < 1 || rounds > 2_000_000) return null
            val salt = CryptoBox.unb64(root.optString("salt")) ?: return null
            val key = CryptoBox.deriveKey(passphrase, salt, rounds)
            val plain = CryptoBox.decrypt(key, root.optString("data")) ?: return null
            val body = JSONObject(String(plain, Charsets.UTF_8))
            val entries = EntryCodec.decode(body.optJSONArray("entries")?.toString() ?: "[]")
            val snapshot = if (body.has("snapshotAt") && body.has("snapshotItems")) {
                WatchSnapshot(
                    EntryCodec.decode(body.optJSONArray("snapshotItems")?.toString() ?: "[]"),
                    body.optLong("snapshotAt", 0L)
                )
            } else null
            Payload(entries, snapshot, body.optString("theme", "").ifEmpty { null })
        } catch (_: Exception) {
            null
        }
    }

    fun suggestedFileName(): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        return "vela-otp-backup-$stamp.velaotp.json"
    }
}
