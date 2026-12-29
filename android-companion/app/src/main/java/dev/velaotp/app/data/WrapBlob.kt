package dev.velaotp.app.data

/**
 * Blob format shared by the Keystore-wrapped keys: "<prefix>" + base64(12-byte IV || ciphertext+tag).
 * Pure JVM so it is unit-tested on the host.
 */
object WrapBlob {
    const val IV_LEN = 12

    fun pack(prefix: String, iv: ByteArray, ciphertext: ByteArray): String {
        val out = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, out, 0, iv.size)
        System.arraycopy(ciphertext, 0, out, iv.size, ciphertext.size)
        return prefix + CryptoBox.b64(out)
    }

    /** Returns (iv, ciphertext) or null when the blob is malformed. */
    fun split(prefix: String, blob: String): Pair<ByteArray, ByteArray>? {
        if (!blob.startsWith(prefix)) return null
        val raw = CryptoBox.unb64(blob.substring(prefix.length)) ?: return null
        if (raw.size <= IV_LEN) return null
        return raw.copyOfRange(0, IV_LEN) to raw.copyOfRange(IV_LEN, raw.size)
    }
}
