package dev.velaotp.app.data

import dev.velaotp.app.model.TotpEntry
import org.json.JSONArray
import org.json.JSONObject

/**
 * Imports from Bitwarden unencrypted JSON exports and plain otpauth:// text files.
 * Validation mirrors docs/protocol.md so imported entries are never dropped by the watch.
 */
object BitwardenImporter {
    data class ImportResult(val entries: List<TotpEntry>, val skipped: List<String>)

    class ImportException(message: String) : Exception(message)

    fun importJson(json: String): ImportResult {
        val root = try {
            JSONObject(json)
        } catch (_: Exception) {
            throw ImportException("不是合法的 JSON 文件")
        }
        if (root.optBoolean("encrypted", false)) {
            throw ImportException("这是加密导出；请在 Bitwarden 中导出未加密的 .json 文件")
        }
        val items = root.optJSONArray("items") ?: throw ImportException("导出文件缺少 items 字段")

        val folders = HashMap<String, String>()
        root.optJSONArray("folders")?.let { array ->
            for (i in 0 until array.length()) {
                val folder = array.optJSONObject(i) ?: continue
                val id = folder.optString("id", "")
                if (id.isNotEmpty()) folders[id] = OtpAuthParser.clip(folder.optString("name", "默认").trim(), 32).ifEmpty { "默认" }
            }
        }

        val entries = LinkedHashMap<String, TotpEntry>()
        val skipped = ArrayList<String>()

        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val type = if (item.has("type")) item.optInt("type", -1) else 1
            if (type != 1) continue // only login items can carry TOTP
            val login = item.optJSONObject("login") ?: continue
            val totp = login.optString("totp", "").trim()
            if (totp.isEmpty()) continue

            val name = OtpAuthParser.clip(item.optString("name", "").trim(), 64).ifEmpty { "未命名" }
            val category = if (item.has("folderId") && !item.isNull("folderId")) {
                folders[item.optString("folderId", "")] ?: "默认"
            } else {
                "默认"
            }
            val pinned = item.optBoolean("favorite", false)

            try {
                val entry = if (totp.lowercase().startsWith("otpauth://")) {
                    OtpAuthParser.parse(totp, category, pinned)
                } else {
                    val secret = OtpAuthParser.normalizeSecret(totp)
                    if (!OtpAuthParser.isValidSecret(secret)) {
                        throw OtpAuthException("totp 字段既不是 otpauth 链接也不是合法 Base32")
                    }
                    val account = OtpAuthParser.clip(login.optString("username", "").trim(), 96)
                    TotpEntry(
                        id = OtpAuthParser.computeId(name, account, secret),
                        issuer = name,
                        account = account,
                        secret = secret,
                        category = category,
                        pinned = pinned
                    )
                }
                if (entries.containsKey(entry.id)) {
                    skipped.add("$name: duplicate")
                } else {
                    entries[entry.id] = entry
                }
            } catch (error: OtpAuthException) {
                skipped.add("$name: ${error.message}")
            }
        }
        return ImportResult(entries.values.toList(), skipped)
    }

    fun importLines(text: String, category: String = "默认"): ImportResult {
        val entries = LinkedHashMap<String, TotpEntry>()
        val skipped = ArrayList<String>()
        text.lines().forEachIndexed { index, rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            try {
                val entry = OtpAuthParser.parse(line, category, false)
                if (entries.containsKey(entry.id)) {
                    skipped.add("第 ${index + 1} 行: duplicate")
                } else {
                    entries[entry.id] = entry
                }
            } catch (error: OtpAuthException) {
                skipped.add("第 ${index + 1} 行: ${error.message}")
            }
        }
        return ImportResult(entries.values.toList(), skipped)
    }

    /**
     * Merge by id; imported entries replace existing ones with the same id, but keep the local
     * [TotpEntry.watch] choice and [TotpEntry.synced] fingerprint (re-importing the same export
     * must not mark already-pushed entries as pending again).
     */
    fun merge(existing: List<TotpEntry>, imported: List<TotpEntry>): List<TotpEntry> {
        val byId = LinkedHashMap<String, TotpEntry>()
        existing.forEach { byId[it.id] = it }
        imported.forEach { entry ->
            val old = byId[entry.id]
            byId[entry.id] = if (old == null) entry else entry.copy(watch = old.watch, synced = old.synced)
        }
        return byId.values.toList()
    }
}
