package dev.velaotp.app.model

/**
 * A TOTP entry as sent to the watch (see docs/protocol.md).
 * [id] defaults to the protocol's deterministic id: sha256(issuer \0 account \0 secret)[:16].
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
    val pinned: Boolean = false
)
