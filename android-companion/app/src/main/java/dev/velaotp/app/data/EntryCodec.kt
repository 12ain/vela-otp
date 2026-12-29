package dev.velaotp.app.data

import dev.velaotp.app.model.TotpEntry
import org.json.JSONArray
import org.json.JSONObject

/** JSON (de)serialization of the local entry list. No secrets are ever logged. */
object EntryCodec {
    fun encode(entries: List<TotpEntry>): String {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("issuer", entry.issuer)
                    .put("account", entry.account)
                    .put("secret", entry.secret)
                    .put("algorithm", entry.algorithm)
                    .put("digits", entry.digits)
                    .put("period", entry.period)
                    .put("category", entry.category)
                    .put("pinned", entry.pinned)
                    .put("watch", entry.watch)
                    .put("synced", entry.synced)
            )
        }
        return array.toString()
    }

    fun decode(json: String): List<TotpEntry> {
        val entries = ArrayList<TotpEntry>()
        val array = try {
            JSONArray(json)
        } catch (_: Exception) {
            return entries
        }
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val secret = OtpAuthParser.normalizeSecret(obj.optString("secret", ""))
            if (!OtpAuthParser.isValidSecret(secret)) continue
            val issuer = OtpAuthParser.clip(obj.optString("issuer", "未命名"), 64)
            val account = OtpAuthParser.clip(obj.optString("account", ""), 96)
            entries.add(
                TotpEntry(
                    id = obj.optString("id", "").ifEmpty { OtpAuthParser.computeId(issuer, account, secret) },
                    issuer = issuer,
                    account = account,
                    secret = secret,
                    algorithm = obj.optString("algorithm", "SHA1").uppercase(),
                    digits = obj.optInt("digits", 6),
                    period = obj.optInt("period", 30),
                    category = OtpAuthParser.clip(obj.optString("category", "默认"), 32),
                    pinned = obj.optBoolean("pinned", false),
                    // Missing in files written before 0.3.0: include in watch sync, not yet pushed.
                    watch = obj.optBoolean("watch", true),
                    synced = obj.optString("synced", "")
                )
            )
        }
        return entries
    }
}
