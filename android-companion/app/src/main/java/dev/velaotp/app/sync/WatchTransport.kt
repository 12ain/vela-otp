package dev.velaotp.app.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/** A way to deliver a protocol payload to the watch. */
interface WatchTransport {
    val id: String
    val displayName: String

    fun isAvailable(context: Context): Boolean

    /** callback(success, human readable message) — may be invoked on a background thread. */
    fun send(context: Context, payload: String, callback: (Boolean, String) -> Unit)

    /** True when the channel can also receive messages sent by the watch (velaotp.state). */
    val canReceive: Boolean get() = false

    /**
     * Starts listening for watch messages; no-op for send-only channels. [onReady] fires once the
     * listener is actually registered (queries sent before that would miss the reply).
     */
    fun startListening(context: Context, onMessage: (String) -> Unit, onError: (String) -> Unit, onReady: () -> Unit = {}) {}

    fun stopListening(context: Context) {}
}

/**
 * Fallback transport that always works: copies the payload to the clipboard so it can be pasted
 * into a sync bridge (e.g. an AstroBox payload plugin). The clipboard content contains plaintext
 * TOTP secrets — clear it after use.
 */
class ExportTransport : WatchTransport {
    override val id: String = "export"
    override val displayName: String = "剪贴板导出"

    override fun isAvailable(context: Context): Boolean = true

    override fun send(context: Context, payload: String, callback: (Boolean, String) -> Unit) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("velaotp sync payload", payload))
            callback(true, "已复制同步载荷到剪贴板（含明文 Secret，用完请清空剪贴板），请粘贴到推送工具")
        } catch (error: Exception) {
            callback(false, "复制失败：${error.message ?: "未知错误"}")
        }
    }
}

/** Resolves available transports; the Xiaomi direct transport is loaded reflectively when compiled in. */
object Transports {
    const val XMS_CLASS = "dev.velaotp.app.sync.XmsWatchTransport"

    fun load(context: Context): List<WatchTransport> {
        val list = ArrayList<WatchTransport>()
        try {
            val cls = Class.forName(XMS_CLASS)
            val transport = cls.getDeclaredConstructor().newInstance() as WatchTransport
            if (transport.isAvailable(context)) list.add(transport)
        } catch (error: Throwable) {
            // AAR not bundled or transport unavailable: keep going with the export fallback.
            android.util.Log.w("VelaOtp", "XMS transport unavailable, falling back to export only", error)
        }
        list.add(ExportTransport())
        return list
    }
}
