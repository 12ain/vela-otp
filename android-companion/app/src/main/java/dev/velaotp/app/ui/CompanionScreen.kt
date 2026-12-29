package dev.velaotp.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.LaunchedEffect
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
import dev.velaotp.app.otp.Totp
import dev.velaotp.app.sync.SyncPayload
import dev.velaotp.app.sync.Transports
import dev.velaotp.app.sync.WatchTransport
import kotlinx.coroutines.delay

private const val TONE_IDLE = "idle"
private const val TONE_OK = "ok"
private const val TONE_ERR = "err"
private const val IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

/**
 * One screen, two jobs: a local TOTP viewer (codes tick in place, tap to copy) and the sync
 * source for the watch (push button pinned to the bottom so it never hides behind a long list).
 * Edge-to-edge with WindowInsets.safeDrawing so content never sits under the status or nav bar.
 */
@Composable
fun CompanionScreen() {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val store = remember { EntryStore(context) }
    var entries by remember { mutableStateOf(store.load()) }
    var message by remember {
        mutableStateOf("导入 Bitwarden 未加密导出或 otpauth 文本后，可直接在本机查看验证码，也可推送到手表")
    }
    var tone by remember { mutableStateOf(TONE_IDLE) }
    val transports = remember { Transports.load(context) }
    var transportId by remember { mutableStateOf(transports.first().id) }

    // One tick per wall-clock second, aligned so the countdown flips when the code does.
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L - (System.currentTimeMillis() % 1000L) + 20L)
            nowMs = System.currentTimeMillis()
        }
    }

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

    fun copyCode(entry: TotpEntry, code: String, remaining: Int) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText("验证码", code)
        // Mark as sensitive so Android 13+ hides the code in the clipboard preview.
        clip.description.extras = PersistableBundle().apply { putBoolean(IS_SENSITIVE, true) }
        clipboard.setPrimaryClip(clip)
        tone = TONE_OK
        message = "已复制 ${entry.issuer} 的验证码（${remaining} 秒后刷新）"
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
            tone = TONE_IDLE
            message = "已取消选择文件"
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

    val pickFile: () -> Unit = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) }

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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 22.dp)
            ) {
                item { BrandBar() }

                item {
                    Spacer(Modifier.height(26.dp))
                    Header(
                        count = entries.size,
                        showLinks = entries.isNotEmpty(),
                        onPickFile = pickFile,
                        onClipboard = { importFromClipboard() }
                    )
                    Spacer(Modifier.height(10.dp))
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
                    Spacer(Modifier.height(16.dp))
                    Hairline()
                }

                if (entries.isEmpty()) {
                    item {
                        EmptyState(onPickFile = pickFile, onClipboard = { importFromClipboard() })
                    }
                } else {
                    items(entries, key = { it.id }) { entry ->
                        EntryRow(
                            entry = entry,
                            nowMs = nowMs,
                            onCopy = { code, remaining -> copyCode(entry, code, remaining) },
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
                    Spacer(Modifier.height(22.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (entries.isNotEmpty()) {
                            Text(
                                "清空本机列表",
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
                        } else {
                            Spacer(Modifier.width(1.dp))
                        }
                        Text(
                            "清空手表上的条目",
                            style = body(13, VelaPalette.Coral),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { push(SyncPayload.encodeClear()) }
                                .padding(horizontal = 6.dp, vertical = 6.dp)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = transportHint(transportId),
                        style = body(12, VelaPalette.TextLo, lineHeight = 18)
                    )
                }
            }

            SyncFooter(
                transports = transports,
                selectedId = transportId,
                onSelect = { transportId = it },
                enabled = entries.isNotEmpty(),
                count = entries.size,
                onPush = { push(SyncPayload.encode(entries)) }
            )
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
            Text("腕上验证器", style = body(16, VelaPalette.TextHi, weight = FontWeight.SemiBold))
            Spacer(Modifier.width(8.dp))
            Text("手机端", style = body(13, VelaPalette.TextMid))
        }
        Text("v0.2.0", style = mono(12, VelaPalette.TextLo))
    }
}

@Composable
private fun Header(count: Int, showLinks: Boolean, onPickFile: () -> Unit, onClipboard: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                "验证码",
                style = TextStyle(fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = VelaPalette.TextHi)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                count.toString(),
                style = mono(15, VelaPalette.TextLo),
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        if (showLinks) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeaderLink("导入文件", onPickFile)
                Spacer(Modifier.width(4.dp))
                HeaderLink("剪贴板", onClipboard)
            }
        }
    }
}

@Composable
private fun HeaderLink(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        style = body(13, VelaPalette.TextMid, weight = FontWeight.Medium),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    )
}

@Composable
private fun EntryRow(
    entry: TotpEntry,
    nowMs: Long,
    onCopy: (String, Int) -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    // Recompute once per second per entry; the code is a pure function of (secret, second).
    val code = remember(entry.secret, entry.algorithm, entry.digits, entry.period, nowMs / 1000L) {
        Totp.code(entry, nowMs)
    }
    val remaining = Totp.remainingSeconds(entry.period, nowMs)
    val fraction = Totp.remainingFraction(entry.period, nowMs)
    val expiring = Totp.isExpiring(entry.period, nowMs)
    val accent = if (expiring) VelaPalette.Coral else VelaPalette.Mint
    val meta = metaText(entry)

    Column(modifier = Modifier.fillMaxWidth().padding(top = 11.dp, bottom = 5.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { onCopy(code, remaining) },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.pinned) {
                        Surface(shape = CircleShape, color = VelaPalette.Mint, modifier = Modifier.size(5.dp)) {}
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = entry.issuer,
                        style = TextStyle(fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = VelaPalette.TextHi),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (entry.account.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = entry.account,
                        style = mono(13, VelaPalette.TextMid),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(text = meta, style = mono(12, VelaPalette.TextLo), maxLines = 1)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = Totp.group(code),
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 30.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp,
                        color = if (expiring) VelaPalette.Coral else VelaPalette.TextHi
                    )
                )
                Spacer(Modifier.height(7.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .width(84.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(VelaPalette.Hair)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction)
                                .background(accent)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${remaining}s",
                        style = mono(12, if (expiring) VelaPalette.Coral else VelaPalette.TextLo)
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (entry.pinned) "取消置顶" else "置顶",
                style = body(12, if (entry.pinned) VelaPalette.Mint else VelaPalette.TextLo),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onTogglePin)
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "移除",
                style = body(12, VelaPalette.TextLo),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onDelete)
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun EmptyState(onPickFile: () -> Unit, onClipboard: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 30.dp)) {
        Text("还没有验证码", style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = VelaPalette.TextHi))
        Spacer(Modifier.height(8.dp))
        Text(
            "导入 Bitwarden 未加密导出或 otpauth 文本后，条目会显示在这里：本机直接算码，也可以推送到手表。",
            style = body(14, VelaPalette.TextMid, lineHeight = 21)
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("导入文件", Modifier.weight(1f), onPickFile)
            SecondaryButton("从剪贴板导入", Modifier.weight(1f), onClipboard)
        }
    }
}

@Composable
private fun SyncFooter(
    transports: List<WatchTransport>,
    selectedId: String,
    onSelect: (String) -> Unit,
    enabled: Boolean,
    count: Int,
    onPush: () -> Unit
) {
    Surface(color = VelaPalette.Ink, modifier = Modifier.fillMaxWidth()) {
        Column {
            Hairline()
            Column(modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 14.dp)) {
                if (transports.size > 1) {
                    TransportPicker(transports = transports, selectedId = selectedId, onSelect = onSelect)
                    Spacer(Modifier.height(10.dp))
                }
                PushButton(enabled = enabled, count = count, onClick = onPush)
            }
        }
    }
}

@Composable
private fun PushButton(enabled: Boolean, count: Int, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(56.dp),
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
private fun TransportPicker(transports: List<WatchTransport>, selectedId: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        transports.forEach { transport ->
            val selected = transport.id == selectedId
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (selected) VelaPalette.PanelHi else VelaPalette.Panel,
                border = BorderStroke(1.dp, if (selected) VelaPalette.Mint.copy(alpha = 0.55f) else VelaPalette.Hair),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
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
private fun Hairline() {
    HorizontalDivider(thickness = 1.dp, color = VelaPalette.Hair)
}

/** Non-default algorithm / digits / period / category only; a plain SHA-1 6-digit 30s entry shows nothing. */
private fun metaText(entry: TotpEntry): String {
    val parts = ArrayList<String>(4)
    if (entry.algorithm != "SHA1") parts.add(entry.algorithm)
    if (entry.digits != 6) parts.add("${entry.digits} 位")
    if (entry.period != 30) parts.add("${entry.period} 秒")
    if (entry.category.isNotEmpty() && entry.category != "默认") parts.add(entry.category)
    return parts.joinToString(" · ")
}

private fun transportHint(id: String): String =
    if (id == "xms") {
        "经小米穿戴服务直连手表；推送时手表端需要保持解锁。清空手表不影响本机列表。"
    } else {
        "把同步载荷复制到剪贴板，交给推送工具发给手表。载荷含明文 Secret，用完请清空剪贴板。"
    }

private fun body(size: Int, color: Color, weight: FontWeight = FontWeight.Normal, lineHeight: Int = size + 6): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = lineHeight.sp, color = color, fontWeight = weight)

private fun mono(size: Int, color: Color, weight: FontWeight = FontWeight.Normal): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = (size + 5).sp, color = color, fontWeight = weight, fontFamily = FontFamily.Monospace)
