package dev.velaotp.app.sync

import android.content.Context
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission

/**
 * Direct sync through the Xiaomi Wearable SDK (xms-wearable-lib).
 *
 * This file is only compiled when app/libs/xms-wearable-lib_1.4_release.aar is present
 * (see app/build.gradle.kts) and is loaded reflectively by [Transports].
 *
 * Requirements on device:
 *  - the APK is signed with the same signing identity registered on Xiaomi Open Platform;
 *  - applicationId matches the quick-app package name (dev.velaotp.app);
 *  - Mi Fitness (小米运动健康) is installed and the watch is connected;
 *  - the wear app is unlocked, otherwise the watch records lastSyncError = "locked".
 */
class XmsWatchTransport : WatchTransport {
    override val id: String = "xms"
    override val displayName: String = "小米穿戴（直连）"

    override fun isAvailable(context: Context): Boolean = true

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
}
