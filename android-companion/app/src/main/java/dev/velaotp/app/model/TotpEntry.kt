package dev.velaotp.app.model

import java.security.MessageDigest

/** How an entry relates to the watch copy. Derived, never stored on its own. */
enum class SyncState {
    /** Watch copy matches the local content. */
    SYNCED,
    /** Edited after last push, or the watch lost the copy (drift): needs pushing again. */
    PENDING,
    /** Freshly imported / never pushed. Default for untouched data. */
    UNHANDLED,
    /** Deliberately excluded from watch sync by the user. */
    LOCAL_ONLY
}

/**
 * A TOTP entry. [watch] and [synced] are phone-side bookkeeping only: SyncPayload never encodes them.
 * [syncState] is derived from [fingerprint] so editing any field the watch displays turns a synced
 * entry back into PENDING without extra flags.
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
    /** Include this entry in watch sync. Only an explicit user choice turns it false (LOCAL_ONLY). */
    val watch: Boolean = true,
    /**
     * Fingerprint of this entry at the last successful push; "" when never pushed;
     * [STALE] when the watch was found to be missing a copy that had been pushed before.
     */
    val synced: String = ""
) {
    val syncState: SyncState
        get() = when {
            !watch -> SyncState.LOCAL_ONLY
            synced.isEmpty() -> SyncState.UNHANDLED
            synced == fingerprint() -> SyncState.SYNCED
            else -> SyncState.PENDING
        }

    /** sha256 over every field the watch shows, first 16 hex chars. Pinned affects watch ordering. */
    fun fingerprint(): String {
        val raw = "$issuer\u0000$account\u0000$secret\u0000$algorithm\u0000$digits\u0000$period\u0000$category\u0000${if (pinned) 1 else 0}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }.take(16)
    }

    companion object {
        /** Marker stored in [synced] when a pushed entry disappeared from the watch (drift). */
        const val STALE = "stale"
    }
}

/** What the phone last read from the watch through velaotp.query. */
data class WatchSnapshot(val items: List<TotpEntry>, val pulledAt: Long)
