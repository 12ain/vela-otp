package dev.velaotp.app.sync

import dev.velaotp.app.data.OtpAuthParser
import dev.velaotp.app.model.TotpEntry
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phone-side codec for the watch -> phone direction and the request messages (docs/protocol.md).
 * Mirrors watch-app protocol.js: velaotp.query / velaotp.delete go phone -> watch, velaotp.state
 * comes back with the vault content (or only locked=true when the watch app is locked).
 */
object WatchProtocol {
    const val TYPE_QUERY = "velaotp.query"
    const val TYPE_DELETE = "velaotp.delete"
    const val TYPE_STATE = "velaotp.state"
    const val TYPE_STATE_CHUNK = "velaotp.state.chunk"
    const val VERSION = 1
    const val MAX_ITEMS = 200

    fun encodeQuery(requestId: String, sentAt: Long = System.currentTimeMillis()): String =
        "{\"type\":\"$TYPE_QUERY\",\"version\":$VERSION,\"sentAt\":$sentAt,\"requestId\":\"${SyncPayload.escape(requestId)}\"}"

    fun encodeDelete(ids: List<String>, requestId: String, sentAt: Long = System.currentTimeMillis()): String {
        val list = ids.take(MAX_ITEMS).joinToString(",") { "\"${SyncPayload.escape(it)}\"" }
        return "{\"type\":\"$TYPE_DELETE\",\"version\":$VERSION,\"sentAt\":$sentAt,\"requestId\":\"${SyncPayload.escape(requestId)}\",\"ids\":[$list]}"
    }

    data class WatchState(
        val requestId: String,
        val locked: Boolean,
        val items: List<TotpEntry>,
        val lastSyncAt: Long = 0L,
        val lastSyncError: String = ""
    )

    /** Returns null when the payload is not a velaotp.state v1 message (unknown messages are ignored). */
    fun parseState(json: String): WatchState? {
        val root = try {
            JSONObject(json)
        } catch (_: Exception) {
            return null
        }
        if (root.optString("type", "") != TYPE_STATE) return null
        if (root.optInt("version", -1) != VERSION) return null
        val locked = root.optBoolean("locked", false)
        val requestId = root.optString("requestId", "")
        val items = ArrayList<TotpEntry>()
        if (!locked) {
            val array = root.optJSONArray("items") ?: JSONArray()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                normalize(item)?.let { items.add(it) }
            }
        }
        val meta = root.optJSONObject("meta") ?: JSONObject()
        return WatchState(
            requestId = requestId,
            locked = locked,
            items = items,
            lastSyncAt = meta.optLong("lastSyncAt", 0L),
            lastSyncError = meta.optString("lastSyncError", "")
        )
    }

    /** One frame of a chunked velaotp.state reply (watch sends these when the full JSON > ~900 bytes). */
    data class StateChunk(val requestId: String, val index: Int, val total: Int, val data: String)

    fun parseChunk(json: String): StateChunk? {
        val root = try {
            JSONObject(json)
        } catch (_: Exception) {
            return null
        }
        if (root.optString("type", "") != TYPE_STATE_CHUNK) return null
        if (root.optInt("version", -1) != VERSION) return null
        val total = root.optInt("total", 0)
        val index = root.optInt("index", -1)
        if (total !in 1..512 || index !in 0 until total) return null
        return StateChunk(
            requestId = root.optString("requestId", ""),
            index = index,
            total = total,
            data = root.optString("data", "")
        )
    }

    /**
     * Reassembles velaotp.state replies: passes single-frame states straight through and buffers
     * numbered velaotp.state.chunk frames per requestId until the last one arrives.
     */
    class StateAssembler {
        private val buffers = HashMap<String, Array<String?>>()

        fun accept(json: String): WatchState? {
            parseState(json)?.let { return it }
            val chunk = parseChunk(json) ?: return null
            val key = chunk.requestId
            val parts = buffers[key]
            if (parts == null || parts.size != chunk.total) {
                buffers[key] = arrayOfNulls<String>(chunk.total).also { it[chunk.index] = chunk.data }
                return null
            }
            parts[chunk.index] = chunk.data
            if (parts.any { it == null }) return null
            buffers.remove(key)
            return parseState(parts.joinToString("") { it ?: "" })
        }

        fun clear() = buffers.clear()
    }

    /** Same validation rules as watch protocol.normalizeItem, so both sides fingerprint identically. */
    private fun normalize(obj: JSONObject): TotpEntry? {
        val secret = OtpAuthParser.normalizeSecret(obj.optString("secret", ""))
        if (!OtpAuthParser.isValidSecret(secret)) return null
        val algorithm = obj.optString("algorithm", "SHA1").uppercase()
        if (algorithm != "SHA1" && algorithm != "SHA256" && algorithm != "SHA512") return null
        val digits = obj.optInt("digits", 6)
        if (digits != 6 && digits != 8) return null
        val period = obj.optInt("period", 30)
        if (period !in 15..120) return null
        val issuer = OtpAuthParser.clip(obj.optString("issuer", "").trim(), 64).ifEmpty { "未命名" }
        val account = OtpAuthParser.clip(obj.optString("account", "").trim(), 96)
        val category = OtpAuthParser.clip(obj.optString("category", "默认").trim(), 32).ifEmpty { "默认" }
        val rawId = obj.optString("id", "")
        val id = if (rawId.matches(Regex("^[A-Za-z0-9_-]{1,32}$"))) rawId else OtpAuthParser.computeId(issuer, account, secret)
        return TotpEntry(
            id = id,
            issuer = issuer,
            account = account,
            secret = secret,
            algorithm = algorithm,
            digits = digits,
            period = period,
            category = category,
            pinned = obj.optBoolean("pinned", false),
            // Items living on the watch are by definition watch-eligible and in sync with themselves.
            watch = true,
            synced = ""
        )
    }
}
