package dev.velaotp.app.sync

import dev.velaotp.app.model.TotpEntry

/**
 * Encodes protocol v1 payloads (docs/protocol.md) by hand so the encoder is pure JVM code
 * and can be vector-tested without Android's org.json implementation.
 */
object SyncPayload {
    const val TYPE_SYNC = "velaotp.sync"
    const val TYPE_CLEAR = "velaotp.clear"
    const val VERSION = 1
    const val MAX_ITEMS = 200
    const val MODE_REPLACE = "replace"
    const val MODE_MERGE = "merge"

    fun encode(
        entries: List<TotpEntry>,
        sentAt: Long = System.currentTimeMillis(),
        mode: String = MODE_REPLACE
    ): String {
        require(entries.size <= MAX_ITEMS) { "too many entries: ${entries.size} (protocol limit $MAX_ITEMS)" }
        val sb = StringBuilder(256 + entries.size * 192)
        sb.append("{\"type\":\"").append(TYPE_SYNC).append("\",\"version\":").append(VERSION)
            .append(",\"sentAt\":").append(sentAt)
            .append(",\"mode\":\"").append(escape(mode)).append("\",\"items\":[")
        entries.forEachIndexed { index, entry ->
            if (index > 0) sb.append(',')
            sb.append("{\"id\":\"").append(escape(entry.id))
                .append("\",\"issuer\":\"").append(escape(entry.issuer))
                .append("\",\"account\":\"").append(escape(entry.account))
                .append("\",\"secret\":\"").append(escape(entry.secret))
                .append("\",\"algorithm\":\"").append(escape(entry.algorithm))
                .append("\",\"digits\":").append(entry.digits)
                .append(",\"period\":").append(entry.period)
                .append(",\"category\":\"").append(escape(entry.category))
                .append("\",\"pinned\":").append(if (entry.pinned) "true" else "false")
                .append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    fun encodeClear(sentAt: Long = System.currentTimeMillis(), includePin: Boolean = false): String {
        val flag = if (includePin) "true" else "false"
        return "{\"type\":\"$TYPE_CLEAR\",\"version\":$VERSION,\"sentAt\":$sentAt,\"includePin\":$flag}"
    }

    internal fun escape(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
            }
        }
        return sb.toString()
    }
}
