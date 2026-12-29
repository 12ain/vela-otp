package dev.velaotp.app.model

import java.security.MessageDigest

/** How an entry relates to the watch copy. Derived, never stored on its own. */
enum class SyncState {
    /** Watch copy matches the local content. */
    SYNCED,
    /** New entry, edited since last push, or never pushed. */
    PENDING,
    /** Excluded from watch sync on purpose (watch = false). */
    LOCAL_ONLY
}

/**
 * A TOTP entry. [watch] and [synced] are phone-side bookkeeping only: SyncPayload never encodes them.
 * [syncState] compares the current [fingerprint] with the fingerprint captured at the last successful
 * push, so editing any field the watch displays turns the entry back into PENDING without extra flags.
 */
data class TotpEntry(
    val id: String,
    val issuer: String,
    val account: String,
    val secret: String,
    val algorithm: String = "SHA1",
    val digits: Int = 6,
    val period: Int = 30,
    val category: String = "默认",
    val pinned: Boolean = false,
    /** Include this entry when pushing all entries to the watch. */
    val watch: Boolean = true,
    /** Fingerprint at the time of the last successful push, or "" when never pushed. */
    val synced: String = ""
) {
    val syncState: SyncState
        get() = when {
            !watch -> SyncState.LOCAL_ONLY
            synced.isNotEmpty() && synced == fingerprint() -> SyncState.SYNCED
            else -> SyncState.PENDING
        }

    /** sha256 over every field the watch shows, first 16 hex chars. Pinned affects watch ordering. */
    fun fingerprint(): String {
        val raw = "$issuer\u0000$account\u0000$secret\u0000$algorithm\u0000$digits\u0000$period\u0000$category\u0000${if (pinned) 1 else 0}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }.take(16)
    }
}
