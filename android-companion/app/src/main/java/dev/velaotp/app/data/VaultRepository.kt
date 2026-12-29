package dev.velaotp.app.data

import android.content.Context
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.model.WatchSnapshot
import org.json.JSONArray
import org.json.JSONObject
import javax.crypto.Cipher

/**
 * Single source of truth for local data: SQLite ([VaultDb]) plus envelope encryption.
 *
 * Key hierarchy:
 *  - A random 256-bit data key (DEK) encrypts every entry payload and the watch snapshot (AES-GCM).
 *  - With an app PIN enabled the DEK is wrapped only by the PIN-derived KEK (PBKDF2-HMAC-SHA256)
 *    and by the recovery-code-derived KEK. Changing the PIN / using a recovery code only re-wraps
 *    the DEK, so existing ciphertext stays readable.
 *  - Optionally (PIN enabled + "生物识别解锁" on) the DEK is also wrapped by a Keystore key that
 *    requires a fresh system biometric / device-credential authentication (see [BiometricKey]).
 *    The PIN wraps stay valid, so PIN unlock is always available as fallback.
 *  - Without a PIN the DEK is wrapped by a non-exportable Android Keystore key (device-bound).
 *  - Backup files use their own passphrase-derived key (see [BackupManager]).
 */
class VaultRepository private constructor(private val context: Context) {
    private val db = VaultDb(context)
    private val legacyLock = context.getSharedPreferences("velaotp_lock", Context.MODE_PRIVATE)
    private val legacyEntries = context.getSharedPreferences("velaotp_entries", Context.MODE_PRIVATE)

    @Volatile
    private var dek: ByteArray? = null

    // ---- security blob helpers -----------------------------------------------------------------

    private fun readSec(): JSONObject {
        val raw = db.kvGet(KV_SECURITY) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun writeSec(obj: JSONObject) = db.kvPut(KV_SECURITY, obj.toString())

    fun hasPin(): Boolean = readSec().optJSONObject("pin") != null
    fun pinLength(): Int = readSec().optJSONObject("pin")?.optInt("len", 6) ?: 6
    fun hasRecovery(): Boolean = readSec().optJSONObject("recovery") != null

    /**
     * True when the DEK is wrapped by the biometric/device-credential gated Keystore key.
     * Returns false when the Keystore key is gone (e.g. database restored on a new phone), so the
     * UI falls back to PIN only. A key invalidated by enrollment changes is detected and cleaned
     * up on the first unlock attempt ([BiometricKey.decryptCipher]).
     */
    fun hasBiometricUnlock(): Boolean {
        val blob = readSec().optJSONObject("bio")?.optString("wrap") ?: return false
        if (!blob.startsWith(BiometricKey.PREFIX)) return false
        return BiometricKey.keyExists()
    }

    fun biometricBlob(): String? {
        val blob = readSec().optJSONObject("bio")?.optString("wrap") ?: return null
        return blob.takeIf { it.startsWith(BiometricKey.PREFIX) }
    }

    /** Wraps the current DEK with the biometric key after the system prompt authenticated. */
    fun enableBiometricUnlock(cipher: Cipher?): Boolean {
        val current = dek ?: return false
        // API 30+ binds the operation to the authenticated cipher; older releases use the
        // short-lived authenticated key directly.
        val wrapped = if (cipher != null) BiometricKey.wrapWithCipher(cipher, current) else BiometricKey.wrap(current)
        if (wrapped == null) return false
        val sec = readSec()
        sec.put("bio", JSONObject().put("wrap", wrapped))
        writeSec(sec)
        return true
    }

    /** Unlocks the DEK after a successful system biometric / device-credential prompt. */
    fun unlockWithBiometric(cipher: Cipher?): Boolean {
        val blob = biometricBlob() ?: return false
        val plain = if (cipher != null) BiometricKey.unwrapWithCipher(cipher, blob) else BiometricKey.unwrap(blob)
        if (plain == null) return false
        dek = plain
        migrateLegacy()
        return true
    }

    fun disableBiometricUnlock() {
        val sec = readSec()
        if (sec.has("bio")) {
            sec.remove("bio")
            writeSec(sec)
        }
        BiometricKey.deleteKey()
    }
    fun isUnlocked(): Boolean = dek != null

    /** Drops the in-memory data key; call when the app returns to the lock screen. */
    fun lock() {
        dek?.fill(0)
        dek = null
    }

    private fun pinWrap(plain: ByteArray, pin: String, len: Int): JSONObject {
        val salt = CryptoBox.randomBytes(16)
        val key = CryptoBox.deriveKey(pin, salt, CryptoBox.PBKDF2_ROUNDS)
        return JSONObject()
            .put("salt", CryptoBox.b64(salt))
            .put("rounds", CryptoBox.PBKDF2_ROUNDS)
            .put("wrap", CryptoBox.encrypt(key, plain))
            .put("len", len)
    }

    private fun recoveryWrap(plain: ByteArray, code: String): JSONObject {
        val salt = CryptoBox.randomBytes(16)
        val key = CryptoBox.deriveKey(PinCrypto.normalizeRecovery(code), salt, CryptoBox.PBKDF2_ROUNDS)
        return JSONObject()
            .put("salt", CryptoBox.b64(salt))
            .put("rounds", CryptoBox.PBKDF2_ROUNDS)
            .put("wrap", CryptoBox.encrypt(key, plain))
    }

    private fun deviceWrap(plain: ByteArray): String? {
        DeviceKey.wrap(plain)?.let { return it }
        // Rare fallback when AndroidKeyStore is unavailable: random key kept beside the blob.
        val fbKey = db.kvGet(KEY_DEVICE_FALLBACK)?.let { CryptoBox.unb64(it) }
            ?: CryptoBox.randomBytes(32).also { db.kvPut(KEY_DEVICE_FALLBACK, CryptoBox.b64(it)) }
        return CryptoBox.encrypt(fbKey, plain)
    }

    private fun deviceUnwrap(blob: String): ByteArray? {
        if (blob.startsWith("d1:")) return DeviceKey.unwrap(blob)
        val fbKey = db.kvGet(KEY_DEVICE_FALLBACK)?.let { CryptoBox.unb64(it) } ?: return null
        return CryptoBox.decrypt(fbKey, blob)
    }

    /** Unlocks the DEK with the device key (only valid while no PIN is configured). */
    fun ensureDeviceUnlocked(): Boolean {
        if (dek != null) return true
        if (hasPin()) return false
        val sec = readSec()
        val dev = sec.optJSONObject("device")
        if (dev != null) {
            val plain = deviceUnwrap(dev.optString("wrap"))
            if (plain != null) {
                dek = plain
                migrateLegacy()
                return true
            }
        }
        val fresh = CryptoBox.randomBytes(32)
        val wrapped = deviceWrap(fresh) ?: return false
        writeSec(JSONObject().put("device", JSONObject().put("wrap", wrapped)))
        dek = fresh
        migrateLegacy()
        return true
    }

    fun unlockWithPin(pin: String): Boolean {
        if (!PinCrypto.isValidPin(pin)) return false
        val pinObj = readSec().optJSONObject("pin") ?: return false
        val salt = CryptoBox.unb64(pinObj.optString("salt")) ?: return false
        val rounds = pinObj.optInt("rounds", CryptoBox.PBKDF2_ROUNDS)
        val key = CryptoBox.deriveKey(pin, salt, rounds)
        val plain = CryptoBox.decrypt(key, pinObj.optString("wrap")) ?: return false
        dek = plain
        migrateLegacy()
        return true
    }

    fun verifyRecovery(code: String): Boolean {
        if (!PinCrypto.isValidRecovery(code)) return false
        val rec = readSec().optJSONObject("recovery") ?: return false
        val salt = CryptoBox.unb64(rec.optString("salt")) ?: return false
        val rounds = rec.optInt("rounds", CryptoBox.PBKDF2_ROUNDS)
        val key = CryptoBox.deriveKey(PinCrypto.normalizeRecovery(code), salt, rounds)
        val plain = CryptoBox.decrypt(key, rec.optString("wrap")) ?: return false
        dek = plain
        migrateLegacy()
        return true
    }

    /** Sets / replaces the PIN and returns a fresh recovery code (shown once by the UI). */
    fun setPin(pin: String): String? {
        if (!PinCrypto.isValidPin(pin)) return null
        if (dek == null && !ensureDeviceUnlocked()) return null
        val current = dek ?: return null
        val code = PinCrypto.generateRecoveryCode()
        val next = JSONObject()
            .put("pin", pinWrap(current, pin, pin.length))
            .put("recovery", recoveryWrap(current, code))
        // The DEK is unchanged, so an existing biometric wrap stays valid across PIN changes.
        readSec().optJSONObject("bio")?.let { next.put("bio", it) }
        writeSec(next)
        legacyLock.edit().clear().apply()
        return code
    }

    /** Re-wraps the DEK with the device key so the lock can be turned off. */
    fun disablePin(): Boolean {
        val current = dek ?: return false
        val wrapped = deviceWrap(current) ?: return false
        writeSec(JSONObject().put("device", JSONObject().put("wrap", wrapped)))
        BiometricKey.deleteKey()
        legacyLock.edit().clear().apply()
        return true
    }

    // ---- legacy migration ----------------------------------------------------------------------

    fun hasLegacyLock(): Boolean = legacyLock.getBoolean("enabled", false) && legacyLock.contains("hash")

    fun verifyLegacyPin(pin: String): Boolean {
        val salt = legacyLock.getString("salt", null)?.let { CryptoBox.unb64(it) } ?: return false
        val expected = legacyLock.getString("hash", null)?.let { CryptoBox.unb64(it) } ?: return false
        val rounds = legacyLock.getInt("rounds", PinCrypto.ROUNDS)
        val actual = PinCrypto.hash(pin, salt, rounds)
        return PinCrypto.constantTimeEquals(actual, expected)
    }

    /** After a legacy PIN verifies, create the new security blob + DEK and migrate data. */
    fun adoptLegacyPin(pin: String): Boolean {
        val fresh = CryptoBox.randomBytes(32)
        val code = PinCrypto.generateRecoveryCode()
        val sec = JSONObject()
            .put("pin", pinWrap(fresh, pin, pin.length))
            .put("recovery", recoveryWrap(fresh, code))
        writeSec(sec)
        BiometricKey.deleteKey()
        dek = fresh
        legacyLock.edit().clear().apply()
        migrateLegacy()
        return true
    }

    private fun migrateLegacy() {
        if (db.kvGet(KV_MIGRATED) == "1") return
        val key = dek ?: return
        if (db.countEntries() == 0) {
            val raw = legacyEntries.getString("entries_v1", null)
            if (raw != null) {
                val list = EntryCodec.decode(raw)
                if (list.isNotEmpty()) writeRows(key, list)
            }
        }
        if (db.kvGet(KV_SNAPSHOT) == null) {
            val at = legacyEntries.getLong("snapshot_at", 0L)
            val itemsJson = legacyEntries.getString("snapshot_items", null)
            if (at > 0L && itemsJson != null) {
                val obj = JSONObject().put("pulledAt", at).put("items", JSONArray(itemsJson))
                db.kvPut(KV_SNAPSHOT, CryptoBox.encrypt(key, obj.toString().toByteArray(Charsets.UTF_8)))
            }
        }
        legacyEntries.edit().clear().apply()
        db.kvPut(KV_MIGRATED, "1")
    }

    // ---- entries -------------------------------------------------------------------------------

    private fun writeRows(key: ByteArray, entries: List<TotpEntry>) {
        val rows = entries.map { entry ->
            entry.id to CryptoBox.encrypt(key, EntryCodec.encode(listOf(entry)).toByteArray(Charsets.UTF_8))
        }
        db.replaceEntries(rows)
    }

    fun loadEntries(): List<TotpEntry> {
        if (dek == null && !ensureDeviceUnlocked()) return emptyList()
        migrateLegacy()
        val key = dek ?: return emptyList()
        val out = ArrayList<TotpEntry>()
        for ((_, payload) in db.loadEntryRows()) {
            val plain = CryptoBox.decrypt(key, payload) ?: continue
            val decoded = EntryCodec.decode(String(plain, Charsets.UTF_8))
            if (decoded.isNotEmpty()) out.add(decoded[0])
        }
        return out
    }

    fun saveEntries(entries: List<TotpEntry>) {
        if (dek == null && !ensureDeviceUnlocked()) return
        migrateLegacy()
        val key = dek ?: return
        writeRows(key, entries)
    }

    fun clearEntries() {
        if (dek == null) ensureDeviceUnlocked()
        db.replaceEntries(emptyList())
        db.kvDelete(KV_SNAPSHOT)
    }

    // ---- watch snapshot ------------------------------------------------------------------------

    fun loadSnapshot(): WatchSnapshot? {
        if (dek == null && !ensureDeviceUnlocked()) return null
        migrateLegacy()
        val key = dek ?: return null
        val blob = db.kvGet(KV_SNAPSHOT) ?: return null
        val plain = CryptoBox.decrypt(key, blob) ?: return null
        return try {
            val obj = JSONObject(String(plain, Charsets.UTF_8))
            val at = obj.optLong("pulledAt", 0L)
            val items = EntryCodec.decode(obj.optJSONArray("items")?.toString() ?: "[]")
            WatchSnapshot(items, at)
        } catch (_: Exception) {
            null
        }
    }

    fun saveSnapshot(items: List<TotpEntry>, at: Long) {
        if (dek == null && !ensureDeviceUnlocked()) return
        migrateLegacy()
        val key = dek ?: return
        val obj = JSONObject().put("pulledAt", at).put("items", JSONArray(EntryCodec.encode(items)))
        db.kvPut(KV_SNAPSHOT, CryptoBox.encrypt(key, obj.toString().toByteArray(Charsets.UTF_8)))
    }

    fun clearSnapshot() = db.kvDelete(KV_SNAPSHOT)

    companion object {
        @Volatile
        private var instance: VaultRepository? = null

        fun get(context: Context): VaultRepository =
            instance ?: synchronized(this) {
                instance ?: VaultRepository(context.applicationContext).also { instance = it }
            }

        private const val KV_SECURITY = "security"
        private const val KV_SNAPSHOT = "snapshot"
        private const val KV_MIGRATED = "migrated_v1"
        private const val KEY_DEVICE_FALLBACK = "device_fallback_key"
    }
}
