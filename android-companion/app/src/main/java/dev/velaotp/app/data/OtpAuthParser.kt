package dev.velaotp.app.data

import dev.velaotp.app.model.TotpEntry
import java.net.URLDecoder
import java.security.MessageDigest

class OtpAuthException(message: String) : Exception(message)

/**
 * Parses otpauth://totp/... URIs and computes the protocol's deterministic id.
 * Keep the rules in sync with tools/bw2otpauth.py and watch-app protocol.js / vault.js.
 */
object OtpAuthParser {
    private val SECRET_CHARS = Regex("^[A-Z2-7]+$")
    private val SECRET_STRIP = Regex("[\\s=_\\-]")
    private val ALGORITHMS = setOf("SHA1", "SHA256", "SHA512")

    fun normalizeSecret(raw: String): String = raw.uppercase().replace(SECRET_STRIP, "")

    fun isValidSecret(normalized: String): Boolean =
        normalized.length in 16..128 && SECRET_CHARS.matches(normalized)

    /** sha256(issuer \0 account \0 secret) as lowercase hex, first 16 chars. */
    fun computeId(issuer: String, account: String, secret: String): String {
        val raw = "$issuer\u0000$account\u0000$secret".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }.take(16)
    }

    fun parse(uri: String, category: String = "默认", pinned: Boolean = false): TotpEntry {
        val trimmed = uri.trim()
        if (!trimmed.lowercase().startsWith("otpauth://")) throw OtpAuthException("不是 otpauth:// 链接")
        val afterScheme = trimmed.substring("otpauth://".length)

        val slash = afterScheme.indexOf('/')
        if (slash < 0) throw OtpAuthException("缺少 OTP 类型")
        val otpType = afterScheme.substring(0, slash).lowercase()
        if (otpType != "totp") throw OtpAuthException("仅支持 TOTP（当前：$otpType）")

        val rest = afterScheme.substring(slash + 1)
        val queryStart = rest.indexOf('?')
        val labelPart = if (queryStart >= 0) rest.substring(0, queryStart) else rest
        val queryPart = if (queryStart >= 0) rest.substring(queryStart + 1) else ""

        val params = HashMap<String, String>()
        for (pair in queryPart.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = decode(if (eq >= 0) pair.substring(0, eq) else pair).lowercase()
            val value = if (eq >= 0) decode(pair.substring(eq + 1)) else ""
            if (!params.containsKey(key)) params[key] = value
        }
        if (params["encoder"] == "steam") throw OtpAuthException("不支持 Steam 编码")

        val label = decode(labelPart)
        val colon = label.indexOf(':')
        val labelIssuer = if (colon >= 0) label.substring(0, colon) else ""
        val labelAccount = if (colon >= 0) label.substring(colon + 1) else label

        val secret = normalizeSecret(params["secret"] ?: "")
        if (!isValidSecret(secret)) throw OtpAuthException("Secret 缺失或不是合法 Base32")

        val algorithm = (params["algorithm"] ?: "SHA1").uppercase()
        if (algorithm !in ALGORITHMS) throw OtpAuthException("不支持的算法：$algorithm")

        val digits = (params["digits"] ?: "6").toIntOrNull() ?: throw OtpAuthException("digits 非法")
        if (digits != 6 && digits != 8) throw OtpAuthException("仅支持 6 或 8 位验证码")

        val period = (params["period"] ?: "30").toIntOrNull() ?: throw OtpAuthException("period 非法")
        if (period !in 15..120) throw OtpAuthException("刷新周期需在 15–120 秒之间")

        val issuer = clip(params["issuer"]?.trim().orEmpty().ifEmpty { labelIssuer.trim() }, 64).ifEmpty { "未命名" }
        val account = clip(labelAccount.trim(), 96)

        return TotpEntry(
            id = computeId(issuer, account, secret),
            issuer = issuer,
            account = account,
            secret = secret,
            algorithm = algorithm,
            digits = digits,
            period = period,
            category = clip(category.trim().ifEmpty { "默认" }, 32),
            pinned = pinned
        )
    }

    internal fun clip(value: String, max: Int): String = if (value.length > max) value.substring(0, max) else value

    private fun decode(value: String): String =
        try {
            URLDecoder.decode(value, "UTF-8")
        } catch (_: Exception) {
            value
        }
}
