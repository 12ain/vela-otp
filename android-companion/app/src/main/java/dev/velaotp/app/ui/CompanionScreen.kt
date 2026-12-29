package dev.velaotp.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.velaotp.app.data.AppLock
import dev.velaotp.app.data.BitwardenImporter
import dev.velaotp.app.data.EntryStore
import dev.velaotp.app.model.SyncState
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.otp.Totp
import dev.velaotp.app.sync.SyncPayload
import dev.velaotp.app.sync.Transports
import dev.velaotp.app.sync.WatchTransport
import kotlinx.coroutines.delay

private const val IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
private const val APP_VERSION = "v0.3.0"

enum class CompanionTab(val label: String) {
    CODES("验证码"),
    WATCH("手表"),
    SETTINGS("设置")
}

/**
 * Companion root: three tabs (codes / watch / settings) over one entry list.
 * The list is the local authenticator; the watch tab owns delivery state. Push success marks the
 * pushed entries with their fingerprint so "synced vs pending vs local-only" stays accurate.
 */
@Composable
fun CompanionApp(lock: AppLock) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val store = remember { EntryStore(context) }
    val transports = remember { Transports.load(context) }
    var entries by remember { mutableStateOf(store.load()) }
    var transportId by remember { mutableStateOf(transports.first().id) }
    var tab by remember { mutableStateOf(CompanionTab.CODES) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var importMenu by remember { mutableStateOf(false) }

    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L - (System.currentTimeMillis() % 1000L) + 20L)
            nowMs = System.currentTimeMillis()
        }
    }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    fun persist(next: List<TotpEntry>) {
        entries = next
        store.save(next)
    }

    val transport: WatchTransport = transports.firstOrNull { it.id == transportId } ?: transports.first()

    /** Sends payload and runs [onDelivered] only when the watch transport confirmed delivery. */
    fun deliver(payload: String, onDelivered: (() -> Unit)? = null) {
        transport.send(context, payload) { ok, text ->
            mainHandler.post {
                if (!ok) {
                    toast("推送失败：$text")
                    return@post
                }
                if (transport.id == "xms") {
                    onDelivered?.invoke()
                }
                // Clipboard export cannot confirm delivery, so entries stay marked as pending there.
                toast(text)
            }
        }
    }

    fun pushAll() {
        val scope = entries.filter { it.watch }
        if (scope.isEmpty()) {
            toast("没有已勾选「同步到手表」的条目")
            return
        }
        val payload = try {
            SyncPayload.encode(scope, mode = SyncPayload.MODE_REPLACE)
        } catch (error: Exception) {
            toast("推送失败：${error.message ?: "条目过多"}")
            return
        }
        deliver(payload) {
            val pushed = scope.map { it.id }.toHashSet()
            persist(
                entries.map {
                    if (it.id in pushed) it.copy(synced = it.fingerprint()) else it.copy(synced = "")
                }
            )
        }
    }

    fun pushSingle(updated: TotpEntry) {
        persist(entries.map { if (it.id == updated.id) updated else it })
        val payload = SyncPayload.encode(listOf(updated), mode = SyncPayload.MODE_MERGE)
        deliver(payload) {
            val fp = updated.fingerprint()
            persist(entries.map { if (it.id == updated.id) it.copy(synced = fp) else it })
        }
    }

    fun clearWatch() {
        deliver(SyncPayload.encodeClear()) {
            persist(entries.map { it.copy(synced = "") })
        }
    }

    fun copyCode(entry: TotpEntry, code: String, remaining: Int) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText("验证码", code)
        clip.description.extras = PersistableBundle().apply { putBoolean(IS_SENSITIVE, true) }
        clipboard.setPrimaryClip(clip)
        toast("已复制 ${entry.issuer} 的验证码（${remaining} 秒后刷新）")
    }

    fun importText(text: String) {
        runCatching {
            if (text.trimStart().startsWith("{")) BitwardenImporter.importJson(text) else BitwardenImporter.importLines(text)
        }.fold(
            onSuccess = { result ->
                persist(BitwardenImporter.merge(entries, result.entries))
                val detail = if (result.skipped.isEmpty()) "" else "，跳过 ${result.skipped.size} 条"
                toast("导入 ${result.entries.size} 条$detail")
            },
            onFailure = { error -> toast("导入失败：${error.message ?: "未知错误"}") }
        )
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        if (text.isNullOrEmpty()) {
            toast("读取文件失败（空文件或无权限）")
            return@rememberLauncherForActivityResult
        }
        importText(text)
    }

    fun importFromClipboard() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        if (text.isNullOrBlank()) {
            toast("剪贴板里没有可导入的文本")
            return
        }
        importText(text)
    }

    val syncedCount = entries.count { it.syncState == SyncState.SYNCED }
    val pendingCount = entries.count { it.syncState == SyncState.PENDING }
    val localCount = entries.count { it.syncState == SyncState.LOCAL_ONLY }
    val watchCount = entries.count { it.watch }

    Surface(modifier = Modifier.fillMaxSize(), color = VelaPalette.Ink) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                when (tab) {
                    CompanionTab.CODES -> CodesTab(
                        entries = entries,
                        nowMs = nowMs,
                        syncedCount = syncedCount,
                        pendingCount = pendingCount,
                        localCount = localCount,
                        onOpenEntry = { editingId = it.id },
                        onOpenImport = { importMenu = true },
                        onImportFile = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        onImportClipboard = { importFromClipboard() }
                    )
                    CompanionTab.WATCH -> WatchTab(
                        syncedCount = syncedCount,
                        pendingCount = pendingCount,
                        localCount = localCount,
                        watchCount = watchCount,
                        transports = transports,
                        selectedId = transportId,
                        onSelectTransport = { transportId = it },
                        onPushAll = { pushAll() },
                        onClearWatch = { clearWatch() }
                    )
                    CompanionTab.SETTINGS -> SettingsTab(
                        lock = lock,
                        entryCount = entries.size,
                        onClearLocal = {
                            persist(emptyList())
                            toast("已清空本机列表（不影响手表上已同步的条目）")
                        }
                    )
                }
            }
            TabBar(current = tab, pendingCount = pendingCount, onSelect = { tab = it })
        }
    }

    if (importMenu) {
        ImportDialog(
            onDismiss = { importMenu = false },
            onFile = {
                importMenu = false
                picker.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            onClipboard = {
                importMenu = false
                importFromClipboard()
            }
        )
    }

    val editing = entries.firstOrNull { it.id == editingId }
    if (editing != null) {
        EntrySheet(
            entry = editing,
            nowMs = nowMs,
            onDismiss = { editingId = null },
            onSave = { updated ->
                persist(entries.map { if (it.id == updated.id) updated else it })
                editingId = null
                toast("已保存 ${updated.issuer}")
            },
            onDelete = {
                persist(entries.filterNot { it.id == editing.id })
                editingId = null
                toast("已删除 ${editing.issuer}（手表端需重新推送后更新）")
            },
            onPushSingle = { updated ->
                editingId = null
                pushSingle(updated)
            },
            onCopy = { entry, code, remaining -> copyCode(entry, code, remaining) }
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Bottom tab bar
// ---------------------------------------------------------------------------------------------

@Composable
private fun TabBar(current: CompanionTab, pendingCount: Int, onSelect: (CompanionTab) -> Unit) {
    Surface(color = VelaPalette.Ink) {
        Column {
            Hairline()
            Row(modifier = Modifier.fillMaxWidth().height(58.dp), verticalAlignment = Alignment.CenterVertically) {
                CompanionTab.values().forEach { item ->
                    val active = item == current
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { onSelect(item) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = item.label,
                                style = body(14, if (active) VelaPalette.Mint else VelaPalette.TextLo, weight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                            )
                            if (item == CompanionTab.WATCH && pendingCount > 0) {
                                Spacer(Modifier.width(5.dp))
                                Surface(shape = CircleShape, color = VelaPalette.Amber, modifier = Modifier.size(6.dp)) {}
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        Surface(
                            shape = RoundedCornerShape(2.dp),
                            color = if (active) VelaPalette.Mint else Color.Transparent,
                            modifier = Modifier.width(16.dp).height(2.dp)
                        ) {}
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Tab 1: codes
// ---------------------------------------------------------------------------------------------

@Composable
private fun CodesTab(
    entries: List<TotpEntry>,
    nowMs: Long,
    syncedCount: Int,
    pendingCount: Int,
    localCount: Int,
    onOpenEntry: (TotpEntry) -> Unit,
    onOpenImport: () -> Unit,
    onImportFile: () -> Unit,
    onImportClipboard: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 20.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("验证码", style = TextStyle(fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = VelaPalette.TextHi))
                    Spacer(Modifier.width(10.dp))
                    Text(entries.size.toString(), style = mono(15, VelaPalette.TextLo), modifier = Modifier.padding(bottom = 4.dp))
                }
                ImportPill(onClick = onOpenImport)
            }
        }

        if (entries.isNotEmpty()) {
            item {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    SummaryChip("已同步 $syncedCount", VelaPalette.Mint)
                    SummaryChip("待推送 $pendingCount", if (pendingCount > 0) VelaPalette.Amber else VelaPalette.TextLo)
                    SummaryChip("仅本机 $localCount", VelaPalette.TextLo)
                }
                Spacer(Modifier.height(16.dp))
            }
            items(entries, key = { it.id }) { entry ->
                EntryCard(entry = entry, nowMs = nowMs, onClick = { onOpenEntry(entry) })
                Spacer(Modifier.height(10.dp))
            }
        } else {
            item {
                Spacer(Modifier.height(4.dp))
                EmptyState(onImportFile = onImportFile, onImportClipboard = onImportClipboard)
            }
        }
    }
}

@Composable
private fun ImportPill(onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = VelaPalette.Panel,
        border = BorderStroke(1.dp, VelaPalette.Hair),
        modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("导入", style = body(14, VelaPalette.Mint, weight = FontWeight.SemiBold))
        }
    }
}

@Composable
private fun SummaryChip(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(3.dp), color = color, modifier = Modifier.width(6.dp).height(6.dp)) {}
        Spacer(Modifier.width(5.dp))
        Text(label, style = body(12, color))
    }
}

@Composable
private fun EntryCard(entry: TotpEntry, nowMs: Long, onClick: () -> Unit) {
    val code = remember(entry.secret, entry.algorithm, entry.digits, entry.period, nowMs / 1000L) {
        Totp.code(entry, nowMs)
    }
    val remaining = Totp.remainingSeconds(entry.period, nowMs)
    val fraction = Totp.remainingFraction(entry.period, nowMs)
    val expiring = Totp.isExpiring(entry.period, nowMs)
    val accent = if (expiring) VelaPalette.Coral else VelaPalette.Mint
    val meta = metaText(entry)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = VelaPalette.Panel,
        border = BorderStroke(1.dp, VelaPalette.Hair),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.pinned) {
                        Surface(shape = CircleShape, color = VelaPalette.Mint, modifier = Modifier.size(5.dp)) {}
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = entry.issuer,
                        style = TextStyle(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = VelaPalette.TextHi),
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
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CardStatus(entry.syncState)
                    if (meta.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text(text = meta, style = mono(11, VelaPalette.TextLo), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = Totp.group(code),
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 29.sp,
                        lineHeight = 33.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp,
                        color = if (expiring) VelaPalette.Coral else VelaPalette.TextHi
                    ),
                    maxLines = 1
                )
                Spacer(Modifier.height(7.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .width(72.dp)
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
                    Text(text = "${remaining}s", style = mono(12, if (expiring) VelaPalette.Coral else VelaPalette.TextLo))
                }
            }
        }
    }
}

@Composable
private fun CardStatus(state: SyncState) {
    val (label, color) = when (state) {
        SyncState.SYNCED -> "已同步" to VelaPalette.Mint
        SyncState.PENDING -> "待推送" to VelaPalette.Amber
        SyncState.LOCAL_ONLY -> "仅本机" to VelaPalette.TextLo
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(3.dp), color = color, modifier = Modifier.width(5.dp).height(5.dp)) {}
        Spacer(Modifier.width(5.dp))
        Text(label, style = body(12, color, weight = FontWeight.Medium))
    }
}

@Composable
private fun EmptyState(onImportFile: () -> Unit, onImportClipboard: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 26.dp)) {
        Text("还没有验证码", style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = VelaPalette.TextHi))
        Spacer(Modifier.height(8.dp))
        Text(
            "导入 Bitwarden 未加密导出或 otpauth 文本后，条目会显示在这里：本机直接算码，也可以推送到手表。",
            style = body(14, VelaPalette.TextMid, lineHeight = 21)
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("导入文件", Modifier.weight(1f), onImportFile)
            SecondaryButton("从剪贴板导入", Modifier.weight(1f), onImportClipboard)
        }
    }
}

@Composable
private fun ImportDialog(onDismiss: () -> Unit, onFile: () -> Unit, onClipboard: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = VelaPalette.Panel,
            border = BorderStroke(1.dp, VelaPalette.Hair),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp)
        ) {
            Column(modifier = Modifier.padding(vertical = 16.dp)) {
                Text(
                    "导入条目",
                    style = body(16, VelaPalette.TextHi, weight = FontWeight.SemiBold),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )
                DialogOption("从文件导入", "Bitwarden 未加密导出（.json）或 otpauth 文本", onFile)
                DialogOption("从剪贴板导入", "粘贴 JSON 或每行一个 otpauth:// 链接", onClipboard)
                Spacer(Modifier.height(4.dp))
                Text(
                    "取消",
                    style = body(14, VelaPalette.TextMid),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun DialogOption(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Text(title, style = body(15, VelaPalette.TextHi, weight = FontWeight.Medium))
        Spacer(Modifier.height(2.dp))
        Text(subtitle, style = body(12, VelaPalette.TextLo, lineHeight = 17))
    }
}

// ---------------------------------------------------------------------------------------------
// Tab 2: watch
// ---------------------------------------------------------------------------------------------

@Composable
private fun WatchTab(
    syncedCount: Int,
    pendingCount: Int,
    localCount: Int,
    watchCount: Int,
    transports: List<WatchTransport>,
    selectedId: String,
    onSelectTransport: (String) -> Unit,
    onPushAll: () -> Unit,
    onClearWatch: () -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp)
    ) {
        item { TabHeader(title = "手表", subtitle = "Redmi Watch 6 · 协议 v1") }

        item {
            Spacer(Modifier.height(18.dp))
            Surface(shape = RoundedCornerShape(18.dp), color = VelaPalette.Panel, border = BorderStroke(1.dp, VelaPalette.Hair), modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatColumn(syncedCount, "已同步", VelaPalette.Mint)
                    StatColumn(pendingCount, "待推送", if (pendingCount > 0) VelaPalette.Amber else VelaPalette.TextLo)
                    StatColumn(localCount, "仅本机", VelaPalette.TextLo)
                }
            }
        }

        item {
            Spacer(Modifier.height(22.dp))
            SectionLabel("传输通道")
            Spacer(Modifier.height(10.dp))
            TransportList(transports = transports, selectedId = selectedId, onSelect = onSelectTransport)
            Spacer(Modifier.height(8.dp))
            Text(transportHint(selectedId), style = body(12, VelaPalette.TextLo, lineHeight = 18))
        }

        item {
            Spacer(Modifier.height(22.dp))
            PushAllButton(enabled = watchCount > 0, count = watchCount, onClick = onPushAll)
            Spacer(Modifier.height(8.dp))
            Text(
                "推送全部会把勾选「同步到手表」的条目整体覆盖到手表：手机上已删除、或改为「仅本机」的条目，手表上也会一并移除。",
                style = body(12, VelaPalette.TextLo, lineHeight = 18)
            )
        }

        item {
            Spacer(Modifier.height(20.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("清空手表上的条目", style = body(14, VelaPalette.Coral, weight = FontWeight.Medium))
                    Spacer(Modifier.height(2.dp))
                    Text("保留手表的 PIN 与设置，不删除手机端列表", style = body(12, VelaPalette.TextLo, lineHeight = 17))
                }
                Text(
                    text = "清空",
                    style = body(14, VelaPalette.Coral, weight = FontWeight.SemiBold),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { confirmClear = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = VelaPalette.Panel,
            titleContentColor = VelaPalette.TextHi,
            textContentColor = VelaPalette.TextMid,
            title = { Text("清空手表上的条目？", style = body(17, VelaPalette.TextHi, weight = FontWeight.SemiBold)) },
            text = { Text("手表上的验证码会全部删除，PIN 与设置保留。手机端列表不受影响。", style = body(14, VelaPalette.TextMid, lineHeight = 21)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearWatch()
                }) { Text("清空", style = body(14, VelaPalette.Coral, weight = FontWeight.SemiBold)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消", style = body(14, VelaPalette.TextMid)) }
            }
        )
    }
}

@Composable
private fun StatColumn(value: Int, label: String, color: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(value.toString(), style = mono(26, VelaPalette.TextHi, weight = FontWeight.Bold))
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(3.dp), color = color, modifier = Modifier.width(6.dp).height(6.dp)) {}
            Spacer(Modifier.width(5.dp))
            Text(label, style = body(12, VelaPalette.TextLo))
        }
    }
}

@Composable
private fun TransportList(transports: List<WatchTransport>, selectedId: String, onSelect: (String) -> Unit) {
    val only = transports.singleOrNull()
    if (only != null) {
        Surface(shape = RoundedCornerShape(14.dp), color = VelaPalette.Panel, border = BorderStroke(1.dp, VelaPalette.Hair), modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = VelaPalette.Mint, modifier = Modifier.size(7.dp)) {}
                Spacer(Modifier.width(10.dp))
                Text(only.displayName, style = body(15, VelaPalette.TextHi, weight = FontWeight.Medium))
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        transports.forEach { item ->
            val selected = item.id == selectedId
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (selected) VelaPalette.PanelHi else VelaPalette.Panel,
                border = BorderStroke(1.dp, if (selected) VelaPalette.Mint.copy(alpha = 0.6f) else VelaPalette.Hair),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onSelect(item.id) }
            ) {
                Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape, color = if (selected) VelaPalette.Mint else VelaPalette.Hair, modifier = Modifier.size(7.dp)) {}
                    Spacer(Modifier.width(10.dp))
                    Text(
                        item.displayName,
                        style = body(15, if (selected) VelaPalette.TextHi else VelaPalette.TextMid, weight = FontWeight.Medium),
                        modifier = Modifier.weight(1f)
                    )
                    if (selected) Text("当前", style = body(12, VelaPalette.Mint, weight = FontWeight.Medium))
                }
            }
        }
    }
}

@Composable
private fun PushAllButton(enabled: Boolean, count: Int, onClick: () -> Unit) {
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
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("推送全部", style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold))
            Text(
                text = if (count == 0) "无条目" else "$count 条",
                style = mono(14, LocalContentColor.current.copy(alpha = 0.72f), weight = FontWeight.SemiBold)
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Tab 3: settings
// ---------------------------------------------------------------------------------------------

@Composable
private fun SettingsTab(lock: AppLock, entryCount: Int, onClearLocal: () -> Unit) {
    val context = LocalContext.current
    var lockEnabled by remember { mutableStateOf(lock.isEnabled()) }
    var pinDialog by remember { mutableStateOf<PinMode?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp)
    ) {
        item { TabHeader(title = "设置") }

        item {
            Spacer(Modifier.height(20.dp))
            SectionLabel("应用锁")
            Spacer(Modifier.height(8.dp))
            SettingsCard {
                Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启动时要求 PIN", style = body(15, VelaPalette.TextHi, weight = FontWeight.Medium))
                        Spacer(Modifier.height(3.dp))
                        Text("打开应用、或离开超过 1 分钟返回时，先输入 PIN", style = body(12, VelaPalette.TextLo, lineHeight = 17))
                    }
                    Switch(
                        checked = lockEnabled,
                        onCheckedChange = { want ->
                            pinDialog = if (want) PinMode.SETUP else PinMode.DISABLE
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = VelaPalette.MintInk,
                            checkedTrackColor = VelaPalette.Mint,
                            uncheckedThumbColor = VelaPalette.TextMid,
                            uncheckedTrackColor = VelaPalette.PanelHi,
                            uncheckedBorderColor = VelaPalette.Hair
                        )
                    )
                }
                if (lockEnabled) {
                    Hairline()
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { pinDialog = PinMode.CHANGE }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("修改 PIN", style = body(15, VelaPalette.TextHi), modifier = Modifier.weight(1f))
                        Text("›", style = body(18, VelaPalette.TextLo))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "PIN 用于界面解锁：只保存加盐 PBKDF2 哈希；条目本身仍保存在应用私有目录中，不随 PIN 加密。",
                style = body(12, VelaPalette.TextLo, lineHeight = 18)
            )
        }

        item {
            Spacer(Modifier.height(22.dp))
            SectionLabel("数据")
            Spacer(Modifier.height(8.dp))
            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { confirmClear = true }.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("清空本机列表", style = body(15, VelaPalette.Coral, weight = FontWeight.Medium))
                        Spacer(Modifier.height(3.dp))
                        Text("不影响手表上已同步的条目", style = body(12, VelaPalette.TextLo))
                    }
                    Text("›", style = body(18, VelaPalette.TextLo))
                }
            }
        }

        item {
            Spacer(Modifier.height(22.dp))
            SectionLabel("关于")
            Spacer(Modifier.height(8.dp))
            SettingsCard {
                InfoRow("版本", APP_VERSION)
                Hairline()
                InfoRow("协议", "v1 · 条目库 $entryCount 条")
                Hairline()
                InfoRow("包名", "dev.velaotp.app")
            }
        }
    }

    pinDialog?.let { mode ->
        PinDialog(
            mode = mode,
            lock = lock,
            onDismiss = { pinDialog = null },
            onDone = {
                pinDialog = null
                lockEnabled = lock.isEnabled()
                val text = when (mode) {
                    PinMode.SETUP -> "应用锁已开启"
                    PinMode.CHANGE -> "PIN 已更新"
                    PinMode.DISABLE -> "应用锁已关闭"
                }
                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = VelaPalette.Panel,
            titleContentColor = VelaPalette.TextHi,
            textContentColor = VelaPalette.TextMid,
            title = { Text("清空本机列表？", style = body(17, VelaPalette.TextHi, weight = FontWeight.SemiBold)) },
            text = { Text("手机上的 $entryCount 条记录会被删除；手表上已同步的条目不受影响。", style = body(14, VelaPalette.TextMid, lineHeight = 21)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearLocal()
                }) { Text("清空", style = body(14, VelaPalette.Coral, weight = FontWeight.SemiBold)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消", style = body(14, VelaPalette.TextMid)) }
            }
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = VelaPalette.Panel, border = BorderStroke(1.dp, VelaPalette.Hair), modifier = Modifier.fillMaxWidth()) {
        Column { content() }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = body(14, VelaPalette.TextMid), modifier = Modifier.weight(1f))
        Text(value, style = mono(13, VelaPalette.TextHi))
    }
}

// ---------------------------------------------------------------------------------------------
// Shared bits
// ---------------------------------------------------------------------------------------------

@Composable
private fun TabHeader(title: String, subtitle: String? = null) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(title, style = TextStyle(fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = VelaPalette.TextHi))
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = body(13, VelaPalette.TextLo))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = body(13, VelaPalette.TextLo, weight = FontWeight.Medium))
}

@Composable
private fun SecondaryButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        border = BorderStroke(1.dp, VelaPalette.Hair),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = VelaPalette.Panel, contentColor = VelaPalette.TextHi)
    ) {
        Text(label, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
private fun Hairline() {
    HorizontalDivider(thickness = 1.dp, color = VelaPalette.Hair)
}

/** Non-default algorithm / digits / period / category only. */
private fun metaText(entry: TotpEntry): String {
    val parts = ArrayList<String>(4)
    if (entry.algorithm != "SHA1") parts.add(entry.algorithm)
    if (entry.digits != 6) parts.add("${entry.digits}位")
    if (entry.period != 30) parts.add("${entry.period}秒")
    if (entry.category.isNotEmpty() && entry.category != "默认") parts.add(entry.category)
    return parts.joinToString("·")
}

private fun transportHint(id: String): String =
    if (id == "xms") {
        "经小米穿戴服务直连手表；推送时手表端需要保持解锁。条目状态在推送成功后才会变为「已同步」。"
    } else {
        "把同步载荷复制到剪贴板，交给推送工具发给手表。载荷含明文 Secret，用完请清空剪贴板；此通道无法确认送达，条目不会标记为已同步。"
    }

private fun body(size: Int, color: Color, weight: FontWeight = FontWeight.Normal, lineHeight: Int = size + 6): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = lineHeight.sp, color = color, fontWeight = weight)

private fun mono(size: Int, color: Color, weight: FontWeight = FontWeight.Normal): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = (size + 5).sp, color = color, fontWeight = weight, fontFamily = FontFamily.Monospace)
