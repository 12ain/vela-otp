package dev.velaotp.app.sync

import android.content.Context
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.message.MessageApi
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener

/**
 * Direct sync through the Xiaomi Wearable SDK (xms-wearable-lib): send (phone -> watch) and, since
 * 0.4.0, receive (watch -> phone via MessageApi.addListener for the velaotp.state replies).
 *
 * This file is only compiled when app/libs/xms-wearable-lib_1.4_release.aar is present
 * (see app/build.gradle.kts) and is loaded reflectively by [Transports].
 *
 * Requirements on device:
 *  - the APK is signed with the same signing identity registered on Xiaomi Open Platform;
 *  - applicationId matches the quick-app package name (dev.velaotp.app);
 *  - Mi Fitness (小米运动健康) is installed and the watch is connected;
 *  - the wear app is running in the foreground and unlocked to answer velaotp.query.
 */
class XmsWatchTransport : WatchTransport {
    override val id: String = "xms"
    override val displayName: String = "小米穿戴（直连）"

    override fun isAvailable(context: Context): Boolean = true

    override val canReceive: Boolean = true

    private var listeningNodeId: String? = null
    private var registeredListener: OnMessageReceivedListener? = null

    override fun send(context: Context, payload: String, callback: (Boolean, String) -> Unit) {
        val app = context.applicationContext
        val nodeApi = Wearable.getNodeApi(app)
        val authApi = Wearable.getAuthApi(app)
        val messageApi = Wearable.getMessageApi(app)

        fun sendTo(nodeId: String) {
            messageApi.sendMessage(nodeId, payload.toByteArray(Charsets.UTF_8))
                .addOnSuccessListener { callback(true, "已推送 ${payload.length} 字节到手表（需保持手表端已解锁）") }
                .addOnFailureListener { error -> callback(false, "发送失败：${error.message ?: "未知错误"}") }
        }

        nodeApi.connectedNodes
            .addOnSuccessListener { nodes ->
                val node = nodes.firstOrNull()
                if (node == null) {
                    callback(false, "未发现已连接的穿戴设备，请先确认手表与小米运动健康已连接")
                    return@addOnSuccessListener
                }
                authApi.checkPermissions(node.id, arrayOf(Permission.DEVICE_MANAGER))
                    .addOnSuccessListener { results ->
                        if (results.firstOrNull() == true) {
                            sendTo(node.id)
                        } else {
                            authApi.requestPermission(node.id, Permission.DEVICE_MANAGER)
                                .addOnSuccessListener { granted ->
                                    if (granted.any { it == Permission.DEVICE_MANAGER }) {
                                        sendTo(node.id)
                                    } else {
                                        callback(false, "未授予设备管理权限，无法同步")
                                    }
                                }
                                .addOnFailureListener { error ->
                                    callback(false, "申请设备管理权限失败：${error.message ?: "未知错误"}")
                                }
                        }
                    }
                    .addOnFailureListener { error ->
                        callback(false, "权限查询失败：${error.message ?: "未知错误"}")
                    }
            }
            .addOnFailureListener { error ->
                callback(false, "查询已连接设备失败：${error.message ?: "未知错误"}")
            }
    }

    override fun startListening(context: Context, onMessage: (String) -> Unit, onError: (String) -> Unit, onReady: () -> Unit) {
        val app = context.applicationContext
        if (registeredListener != null) {
            onReady()
            return
        }
        val nodeApi = Wearable.getNodeApi(app)
        val authApi = Wearable.getAuthApi(app)

        fun register(nodeId: String) {
            val messageApi = Wearable.getMessageApi(app)
            val listener = OnMessageReceivedListener { _, data ->
                onMessage(String(data, Charsets.UTF_8))
            }
            // The SDK rejects a second addListener for the same node with "you have registered"
            // (e.g. after an app restart while the service still holds the old registration), so on
            // that error drop the stale registration and retry once.
            fun attach(attempt: Int) {
                messageApi.addListener(nodeId, listener)
                    .addOnSuccessListener {
                        listeningNodeId = nodeId
                        registeredListener = listener
                        onReady()
                    }
                    .addOnFailureListener { error ->
                        val message = error.message ?: ""
                        if (attempt == 0 && message.contains("registered", ignoreCase = true)) {
                            messageApi.removeListener(nodeId)
                                .addOnSuccessListener { attach(1) }
                                .addOnFailureListener { attach(1) }
                        } else {
                            onError("监听手表回传失败：${error.message ?: "未知错误"}")
                        }
                    }
            }
            attach(0)
        }

        nodeApi.connectedNodes
            .addOnSuccessListener { nodes ->
                val node = nodes.firstOrNull()
                if (node == null) {
                    onError("未发现已连接的穿戴设备，无法读取手表数据")
                    return@addOnSuccessListener
                }
                authApi.checkPermissions(node.id, arrayOf(Permission.DEVICE_MANAGER))
                    .addOnSuccessListener { results ->
                        if (results.firstOrNull() == true) {
                            register(node.id)
                        } else {
                            authApi.requestPermission(node.id, Permission.DEVICE_MANAGER)
                                .addOnSuccessListener { granted ->
                                    if (granted.any { it == Permission.DEVICE_MANAGER }) {
                                        register(node.id)
                                    } else {
                                        onError("未授予设备管理权限，无法读取手表数据")
                                    }
                                }
                                .addOnFailureListener { error -> onError("申请设备管理权限失败：${error.message ?: "未知错误"}") }
                        }
                    }
                    .addOnFailureListener { error -> onError("权限查询失败：${error.message ?: "未知错误"}") }
            }
            .addOnFailureListener { error -> onError("查询已连接设备失败：${error.message ?: "未知错误"}") }
    }

    override fun stopListening(context: Context) {
        val nodeId = listeningNodeId
        listeningNodeId = null
        registeredListener = null
        if (nodeId == null) return
        try {
            val messageApi: MessageApi = Wearable.getMessageApi(context.applicationContext)
            messageApi.removeListener(nodeId).addOnFailureListener { }
        } catch (_: Throwable) {
            // best effort; the listener dies with the process anyway
        }
    }
}
