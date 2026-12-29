package dev.velaotp.app.ui

import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.velaotp.app.data.BitwardenImporter
import dev.velaotp.app.data.EntryStore
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.sync.SyncPayload
import dev.velaotp.app.sync.Transports
import dev.velaotp.app.sync.WatchTransport

private const val TONE_IDLE = "idle"
private const val TONE_OK = "ok"
private const val TONE_ERR = "err"

/**
 * Companion screen: turn a Bitwarden export into entries, then push them to the watch.
 * Edge-to-edge with WindowInsets.safeDrawing so content never sits under the status or nav bar.
 */
@Composable
fun CompanionScreen() {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val store = remember { EntryStore(context) }
    var entries by remember { mutableStateOf(store.load()) }
    var message by remember { mutableStateOf("导入 Bitwarden 未加密导出或 otpauth 文本，再把条目推到手表") }
    var tone by remember { mutableStateOf(TONE_IDLE) }
    val transports = remember { Transports.load(context) }
    var transportId by remember { mutableStateOf(transports.first().id) }

    fun persist(next: List<TotpEntry>) {
        entries = next
        store.save(next)
    }

    fun push(payload: String) {
        val transport = transports.firstOrNull { it.id == transportId } ?: transports.first()
        transport.send(context, payload) { ok, text ->
            mainHandler.post {
                tone = if (ok) TONE_OK else TONE_ERR
                message = if (ok) text else "推送失败：$text"
            }
        }
    }

    fun importText(text: String) {
        runCatching {
            if (text.trimStart().startsWith("{")) {
                BitwardenImporter.importJson(text)
            } else {
                BitwardenImporter.importLines(text)
            }
        }.fold(
            onSuccess = { result ->
                persist(BitwardenImporter.merge(entries, result.entries))
                val detail = if (result.skipped.isEmpty()) "" else "，跳过 ${result.skipped.size} 条（" +
                    result.skipped.take(2).joinToString("；") + "）"
                tone = if (result.entries.isEmpty()) TONE_ERR else TONE_OK
                message = "导入 ${result.entries.size} 条$detail"
            },
            onFailure = { error ->
                tone = TONE_ERR
                message = "导入失败：${error.message ?: "未知错误"}"
            }
        )
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            message = "已取消选择文件"
            tone = TONE_IDLE
            return@rememberLauncherForActivityResult
        }
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        if (text.isNullOrEmpty()) {
            tone = TONE_ERR
            message = "读取文件失败（空文件或无权限）"
            return@rememberLauncherForActivityResult
        }
        importText(text)
    }

    fun importFromClipboard() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        if (text.isNullOrBlank()) {
            tone = TONE_ERR
            message = "剪贴板里没有可导入的文本"
            return
        }
        importText(text)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = VelaPalette.Ink) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 28.dp)
        ) {
            item { BrandBar() }

            item {
                Spacer(Modifier.height(30.dp))
                Readout(entries.size, message, tone)
                Spacer(Modifier.height(20.dp))
                Hairline()
                Spacer(Modifier.height(18.dp))
                PushButton(enabled = entries.isNotEmpty(), count = entries.size) {
                    push(SyncPayload.encode(entries))
                }
            }

            item {
                Spacer(Modifier.height(26.dp))
                SectionLabel("传输通道")
                Spacer(Modifier.height(10.dp))
                TransportPicker(
                    transports = transports,
                    selectedId = transportId,
                    onSelect = { transportId = it }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = transportHint(transportId),
                    style = body(13, VelaPalette.TextMid, lineHeight = 19)
                )
            }

            item {
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("导入文件", Modifier.weight(1f)) {
                        picker.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                    SecondaryButton("从剪贴板导入", Modifier.weight(1f)) {
                        importFromClipboard()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "支持 Bitwarden 未加密导出（.json）与每行一个 otpauth:// 的文本",
                    style = body(12, VelaPalette.TextLo, lineHeight = 18)
                )
            }

            item {
                Spacer(Modifier.height(28.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("条目", style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = VelaPalette.TextHi))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            entries.size.toString(),
                            style = mono(14, VelaPalette.TextLo),
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                    if (entries.isNotEmpty()) {
                        Text(
                            "清空本机",
                            style = body(13, VelaPalette.TextMid),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    persist(emptyList())
                                    tone = TONE_IDLE
                                    message = "已清空本机列表（不影响手表上已同步的条目）"
                                }
                                .padding(horizontal = 6.dp, vertical = 6.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Hairline()
            }

            if (entries.isEmpty()) {
                item { EmptyState() }
            } else {
                items(entries, key = { it.id }) { entry ->
                    EntryRow(
                        entry = entry,
                        onTogglePin = {
                            persist(entries.map { if (it.id == entry.id) it.copy(pinned = !it.pinned) else it })
                        },
                        onDelete = {
                            persist(entries.filterNot { it.id == entry.id })
                            tone = TONE_IDLE
                            message = "已移除 ${entry.issuer}（手表端条目需重新推送后更新）"
                        }
                    )
                    Hairline()
                }
            }

            item {
                Spacer(Modifier.height(26.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "清空手表上的条目",
                        style = body(14, VelaPalette.Coral),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { push(SyncPayload.encodeClear()) }
                            .padding(vertical = 6.dp)
                    )
                    Text("不删除手机端列表", style = body(12, VelaPalette.TextLo))
                }
            }
        }
    }
}

@Composable
private fun BrandBar() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = VelaPalette.Mint, modifier = Modifier.size(8.dp)) {}
            Spacer(Modifier.width(9.dp))
            Text("vela-otp", style = mono(15, VelaPalette.TextHi, weight = FontWeight.SemiBold))
            Spacer(Modifier.width(8.dp))
            Text("伴生端", style = body(13, VelaPalette.TextMid))
        }
        Text("v0.1.0", style = mono(12, VelaPalette.TextLo))
    }
}

@Composable
private fun Readout(count: Int, message: String, tone: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = count.toString(),
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 64.sp,
                    lineHeight = 64.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-2).sp,
                    color = VelaPalette.TextHi
                )
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "条待同步",
                style = body(15, VelaPalette.TextMid),
                modifier = Modifier.padding(bottom = 11.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = message,
            style = body(
                14,
                when (tone) {
                    TONE_OK -> VelaPalette.Mint
                    TONE_ERR -> VelaPalette.Coral
                    else -> VelaPalette.TextMid
                },
                lineHeight = 21
            )
        )
    }
}

@Composable
private fun PushButton(enabled: Boolean, count: Int, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(58.dp),
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = VelaPalette.Mint,
            contentColor = VelaPalette.MintInk,
            disabledContainerColor = VelaPalette.PanelHi,
            disabledContentColor = VelaPalette.TextLo
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("推送到手表", style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold))
            Text(
                text = if (count == 0) "无条目" else "$count 条",
                style = mono(14, LocalContentColor.current.copy(alpha = 0.72f), weight = FontWeight.SemiBold)
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = body(13, VelaPalette.TextLo, weight = FontWeight.Medium))
}

@Composable
private fun TransportPicker(transports: List<WatchTransport>, selectedId: String, onSelect: (String) -> Unit) {
    val only = transports.singleOrNull()
    if (only != null) {
        // Only one transport available: show it as a quiet info row, nothing to choose.
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = VelaPalette.Panel,
            border = BorderStroke(1.dp, VelaPalette.Hair),
            modifier = Modifier.fillMaxWidth().height(46.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(shape = CircleShape, color = VelaPalette.Mint, modifier = Modifier.size(7.dp)) {}
                Spacer(Modifier.width(9.dp))
                Text(only.displayName, style = body(14, VelaPalette.TextHi, weight = FontWeight.Medium))
            }
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        transports.forEach { transport ->
            val selected = transport.id == selectedId
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (selected) VelaPalette.PanelHi else VelaPalette.Panel,
                border = BorderStroke(1.dp, if (selected) VelaPalette.Mint.copy(alpha = 0.55f) else VelaPalette.Hair),
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(transport.id) }
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (selected) VelaPalette.Mint else VelaPalette.Hair,
                        modifier = Modifier.size(7.dp)
                    ) {}
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = transport.displayName,
                        style = body(14, if (selected) VelaPalette.TextHi else VelaPalette.TextMid, weight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SecondaryButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(50.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        border = BorderStroke(1.dp, VelaPalette.Hair),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = VelaPalette.Panel,
            contentColor = VelaPalette.TextHi
        )
    ) {
        Text(label, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
private fun EmptyState() {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 34.dp, bottom = 8.dp)) {
        Text("还没有条目", style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = VelaPalette.TextHi))
        Spacer(Modifier.height(8.dp))
        Text(
            "导入 Bitwarden 导出或 otpauth 文本后，条目会出现在这里，再由你确认推送到手表。",
            style = body(14, VelaPalette.TextMid, lineHeight = 21)
        )
    }
}

@Composable
private fun EntryRow(entry: TotpEntry, onTogglePin: () -> Unit, onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = entry.issuer,
                    style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = VelaPalette.TextHi),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            if (entry.account.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = entry.account,
                    style = mono(13, VelaPalette.TextMid),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${entry.algorithm}  ${entry.digits} 位  ${entry.period} 秒",
                    style = mono(12, VelaPalette.TextLo)
                )
                if (entry.category.isNotEmpty() && entry.category != "默认") {
                    Spacer(Modifier.width(10.dp))
                    Text(entry.category, style = body(12, VelaPalette.TextLo))
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = if (entry.pinned) "取消置顶" else "置顶",
            style = body(13, if (entry.pinned) VelaPalette.Mint else VelaPalette.TextMid),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onTogglePin)
                .padding(horizontal = 8.dp, vertical = 8.dp)
        )
        Text(
            text = "移除",
            style = body(13, VelaPalette.TextLo),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onDelete)
                .padding(horizontal = 8.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun Hairline() {
    HorizontalDivider(thickness = 1.dp, color = VelaPalette.Hair)
}

private fun transportHint(id: String): String =
    if (id == "xms") {
        "通过小米穿戴服务把载荷直接发给手表，推送时手表端需要保持解锁。"
    } else {
        "把同步载荷复制到剪贴板，交给推送工具发给手表。载荷含明文 Secret，用完请清空剪贴板。"
    }

private fun body(size: Int, color: Color, weight: FontWeight = FontWeight.Normal, lineHeight: Int = size + 6): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = lineHeight.sp, color = color, fontWeight = weight)

private fun mono(size: Int, color: Color, weight: FontWeight = FontWeight.Normal): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = (size + 5).sp, color = color, fontWeight = weight, fontFamily = FontFamily.Monospace)
