package dev.velaotp.app.ui

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.velaotp.app.data.BitwardenImporter
import dev.velaotp.app.data.EntryStore
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.sync.SyncPayload
import dev.velaotp.app.sync.Transports

/**
 * Single-screen companion: import Bitwarden exports / otpauth text, review entries, push to watch.
 * No network access is performed; TOTP verification happens on the watch.
 */
@Composable
fun CompanionScreen() {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val store = remember { EntryStore(context) }
    var entries by remember { mutableStateOf(store.load()) }
    var message by remember { mutableStateOf("导入 Bitwarden 未加密导出（.json）或 otpauth 文本（.txt），再推送到手表") }
    val transports = remember { Transports.load(context) }
    var transportId by remember { mutableStateOf(transports.first().id) }

    fun persist(next: List<TotpEntry>) {
        entries = next
        store.save(next)
    }

    fun push(payload: String) {
        val transport = transports.firstOrNull { it.id == transportId } ?: transports.first()
        transport.send(context, payload) { ok, text ->
            mainHandler.post { message = if (ok) text else "推送失败：$text" }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            message = "已取消选择文件"
            return@rememberLauncherForActivityResult
        }
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        if (text.isNullOrEmpty()) {
            message = "读取文件失败（空文件或无权限）"
            return@rememberLauncherForActivityResult
        }
        runCatching {
            if (text.trimStart().startsWith("{")) {
                BitwardenImporter.importJson(text)
            } else {
                BitwardenImporter.importLines(text)
            }
        }.fold(
            onSuccess = { result ->
                persist(BitwardenImporter.merge(entries, result.entries))
                val detail = if (result.skipped.isEmpty()) "" else "（" + result.skipped.take(2).joinToString("；") + "）"
                message = "导入 ${result.entries.size} 条，跳过 ${result.skipped.size} 条$detail"
            },
            onFailure = { error ->
                message = "导入失败：${error.message ?: "未知错误"}"
            }
        )
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Text("vela-otp 伴生端", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "只同步 TOTP；不保存 Bitwarden 主密码",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(8.dp))
                    transports.forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = transportId == item.id,
                                onClick = { transportId = item.id }
                            )
                            Text(item.displayName, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { push(SyncPayload.encode(entries)) },
                            enabled = entries.isNotEmpty()
                        ) {
                            Text("推送 ${entries.size} 条到手表")
                        }
                        OutlinedButton(onClick = { push(SyncPayload.encodeClear()) }) {
                            Text("清空手表条目")
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("导入 JSON/文本")
                }
                OutlinedButton(
                    onClick = { persist(emptyList()) },
                    enabled = entries.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("清空本机列表")
                }
            }

            Spacer(Modifier.height(10.dp))
            if (entries.isEmpty()) {
                Text(
                    "还没有条目。支持 Bitwarden 未加密导出 .json、每行一个 otpauth:// 的 .txt。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp)
                )
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(entries, key = { it.id }) { entry ->
                        EntryRow(
                            entry = entry,
                            onTogglePin = {
                                persist(entries.map { if (it.id == entry.id) it.copy(pinned = !it.pinned) else it })
                            },
                            onDelete = { persist(entries.filterNot { it.id == entry.id }) }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun EntryRow(entry: TotpEntry, onTogglePin: () -> Unit, onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.issuer, fontWeight = FontWeight.Bold)
            val meta = listOf(
                entry.account,
                "${entry.algorithm} · ${entry.digits}位 · ${entry.period}s",
                entry.category
            ).filter { it.isNotEmpty() }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onTogglePin) { Text(if (entry.pinned) "取消置顶" else "置顶") }
        TextButton(onClick = onDelete) { Text("删除") }
    }
}
