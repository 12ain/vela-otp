package dev.velaotp.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.velaotp.app.data.AppLock
import dev.velaotp.app.data.BackupManager
import dev.velaotp.app.data.BitwardenImporter
import dev.velaotp.app.data.EntryStore
import dev.velaotp.app.data.QrPayload
import dev.velaotp.app.data.ThemeStore
import dev.velaotp.app.model.EntryFilter
import dev.velaotp.app.model.SyncState
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.model.WatchSnapshot
import dev.velaotp.app.otp.Totp
import dev.velaotp.app.sync.Conflict
import dev.velaotp.app.sync.Reconcile
import dev.velaotp.app.sync.SyncPayload
import dev.velaotp.app.sync.Transports
import dev.velaotp.app.sync.WatchProtocol
import dev.velaotp.app.sync.WatchTransport
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
private const val APP_VERSION = "v0.8.2"

enum class CompanionTab(val label: String) {
    PHONE("验证码"),
    WATCH("手表"),
    SETTINGS("设置")
}

/**
 * Companion root. Two independent data views over separate stores:
 *  - PHONE: entries in the phone's own store (codes, import, edit, push decisions)
 *  - WATCH: the watch vault as last read over velaotp.query (snapshot), with conflict / migration
 * The two views never render each other's data; they meet only through explicit actions and the
 * reconcile pass that runs on every watch read.
 */
@Composable
fun CompanionApp(lock: AppLock) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val store = remember { EntryStore(context) }
    val transports = remember { Transports.load(context) }
    var entries by remember { mutableStateOf(store.load()) }
    var snapshot by remember { mutableStateOf(store.loadSnapshot()) }
    var transportId by remember { mutableStateOf(transports.first().id) }
    var tab by remember { mutableStateOf(CompanionTab.PHONE) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var editId by remember { mutableStateOf<String?>(null) }
    var importMenu by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var backupMode by remember { mutableStateOf<String?>(null) }
    var pendingExportPass by remember { mutableStateOf<String?>(null) }
    var pendingImportText by remember { mutableStateOf<String?>(null) }

    var incoming by remember { mutableStateOf<String?>(null) }
    var pendingRequestId by remember { mutableStateOf<String?>(null) }
    var pendingSilent by remember { mutableStateOf(false) }
    var listenError by remember { mutableStateOf<String?>(null) }
    var listeningReady by remember { mutableStateOf(false) }
    var pendingPullWhenReady by remember { mutableStateOf(false) }
    val assembler = remember { WatchProtocol.StateAssembler() }
    var refreshTick by remember { mutableStateOf(0) }

    // Time lives in a State that only leaf composables read (code cells, countdowns). The root
    // and the lazy list never recompose on the one-second tick, so scrolling stays smooth.
    val tick = remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L - (System.currentTimeMillis() % 1000L) + 20L)
            tick.value = System.currentTimeMillis()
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

    // ---- watch <-> phone channel -----------------------------------------------------------------

    fun pullWatch(silent: Boolean = false) {
        if (!transport.canReceive) {
            if (!silent) toast("当前通道仅支持发送，无法读取手表数据；请改用「小米穿戴（直连）」")
            return
        }
        if (!listeningReady) {
            pendingPullWhenReady = true
            if (!silent) toast("正在连接手表通道，请稍候…")
            return
        }
        if (pendingRequestId != null) {
            if (!silent) toast("正在与手表通信，请稍候")
            return
        }
        val requestId = "q" + System.currentTimeMillis()
        pendingSilent = silent
        pendingRequestId = requestId
        transport.send(context, WatchProtocol.encodeQuery(requestId)) { ok, text ->
            if (!ok) {
                mainHandler.post {
                    if (pendingRequestId == requestId) pendingRequestId = null
                    toast(text)
                }
            }
        }
    }

    // Listen for velaotp.state replies while a receiving transport is selected.
    DisposableEffect(transportId) {
        listenError = null
        listeningReady = false
        pendingPullWhenReady = false
        assembler.clear()
        if (transport.canReceive) {
            transport.startListening(
                context,
                onMessage = { text -> mainHandler.post { incoming = text } },
                onError = { error ->
                    mainHandler.post {
                        listenError = error
                        listeningReady = false
                    }
                },
                onReady = { mainHandler.post { listeningReady = true } }
            )
        }
        onDispose {
            listeningReady = false
            pendingPullWhenReady = false
            if (transport.canReceive) transport.stopListening(context)
        }
    }

    // A read requested before the listener finished registering runs as soon as it is ready.
    LaunchedEffect(listeningReady) {
        if (listeningReady && pendingPullWhenReady) {
            pendingPullWhenReady = false
            pullWatch()
        }
    }

    // Query / delete timeout.
    LaunchedEffect(pendingRequestId) {
        val requestId = pendingRequestId ?: return@LaunchedEffect
        delay(8000)
        if (pendingRequestId == requestId) {
            pendingRequestId = null
            val wasSilent = pendingSilent
            pendingSilent = false
            if (!wasSilent) toast("未收到手表响应：请确认手表在附近、端上应用在前台并已解锁（需手表端 0.3.0+）")
        }
    }

    // Applies a state message from the watch: saves the snapshot, then reconciles the phone list.
    LaunchedEffect(incoming) {
        val text = incoming ?: return@LaunchedEffect
        incoming = null
        val state = assembler.accept(text) ?: return@LaunchedEffect
        if (pendingRequestId != null && state.requestId != pendingRequestId) return@LaunchedEffect
        val silent = pendingSilent
        pendingRequestId = null
        pendingSilent = false
        if (state.locked) {
            toast("手表端已锁定，请先在手表上解锁后重试")
            return@LaunchedEffect
        }
        val at = System.currentTimeMillis()
        snapshot = WatchSnapshot(state.items, at)
        store.saveSnapshot(state.items, at)
        val rec = Reconcile.merge(entries, state.items)
        if (rec.entries != entries) persist(rec.entries)
        listenError = null
        if (!silent) {
            val extra = when {
                rec.conflicts.isNotEmpty() -> "，其中 ${rec.conflicts.size} 条冲突待处理"
                rec.watchOnly.isNotEmpty() -> "，其中 ${rec.watchOnly.size} 条仅存在于手表"
                else -> ""
            }
            toast("已读取手表 ${state.items.size} 条$extra")
        }
    }

    // After a successful push: refresh the watch snapshot so the watch view reflects reality.
    LaunchedEffect(refreshTick) {
        if (refreshTick == 0) return@LaunchedEffect
        delay(700)
        if (transport.canReceive && listeningReady && pendingRequestId == null) pullWatch(silent = true)
    }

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
                    refreshTick += 1
                }
                // Clipboard export cannot confirm delivery, so entries stay unmarked there.
                toast(text)
            }
        }
    }

    fun pushAll() {
        val scope = entries.filter { it.watch }
        if (scope.isEmpty()) {
            toast("没有可同步到手表的条目")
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

    fun pushSingle(entry: TotpEntry) {
        val payload = SyncPayload.encode(listOf(entry), mode = SyncPayload.MODE_MERGE)
        deliver(payload) {
            val fp = entry.fingerprint()
            persist(entries.map { if (it.id == entry.id) it.copy(synced = fp) else it })
        }
    }

    fun clearWatch() {
        deliver(SyncPayload.encodeClear()) {
            persist(entries.map { it.copy(synced = "") })
            snapshot = WatchSnapshot(emptyList(), System.currentTimeMillis())
            store.saveSnapshot(emptyList())
        }
    }

    fun deleteWatchItem(entryId: String, markLocalOnly: Boolean) {
        if (!transport.canReceive) {
            toast("当前通道无法修改手表条目；请改用「小米穿戴（直连）」")
            return
        }
        if (pendingRequestId != null) {
            toast("正在与手表通信，请稍候")
            return
        }
        val requestId = "d" + System.currentTimeMillis()
        pendingSilent = true
        pendingRequestId = requestId
        if (markLocalOnly) {
            persist(entries.map { if (it.id == entryId) it.copy(watch = false) else it })
        }
        transport.send(context, WatchProtocol.encodeDelete(listOf(entryId), requestId)) { ok, text ->
            if (!ok) {
                mainHandler.post {
                    if (pendingRequestId == requestId) pendingRequestId = null
                    pendingSilent = false
                    if (markLocalOnly) persist(entries.map { if (it.id == entryId) it.copy(watch = true) else it })
                    toast("从手表移除失败：$text")
                }
            }
        }
    }

    // ---- phone-side mutations --------------------------------------------------------------------

    fun copyCode(entry: TotpEntry, code: String, remaining: Int) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText("验证码", code)
        clip.description.extras = PersistableBundle().apply { putBoolean(IS_SENSITIVE, true) }
        clipboard.setPrimaryClip(clip)
        toast("已复制 ${entry.issuer} 的验证码（${remaining} 秒后刷新）")
    }

    fun setLocalOnly(entry: TotpEntry, localOnly: Boolean) {
        persist(entries.map { if (it.id == entry.id) it.copy(watch = !localOnly) else it })
        toast(
            if (localOnly) "已设为仅本机：${entry.issuer}"
            else "已设为同步到手表：${entry.issuer}（待推送）"
        )
    }

    fun useWatchVersion(conflict: Conflict) {
        val w = conflict.watch
        val merged = conflict.phone.copy(
            issuer = w.issuer,
            account = w.account,
            secret = w.secret,
            algorithm = w.algorithm,
            digits = w.digits,
            period = w.period,
            category = w.category,
            pinned = w.pinned,
            watch = true,
            synced = w.fingerprint()
        )
        persist(entries.map { if (it.id == merged.id) merged else it })
        toast("已采用手表版本：${w.issuer}")
    }

    fun keepPhoneVersion(conflict: Conflict) {
        persist(entries.map { if (it.id == conflict.phone.id) it.copy(watch = true, synced = TotpEntry.STALE) else it })
        toast("保留手机版本：条目进入待推送，推送后会覆盖手表")
    }

    fun migrateFromWatch(watchEntry: TotpEntry) {
        if (entries.any { it.id == watchEntry.id }) return
        persist(entries + watchEntry.copy(watch = true, synced = watchEntry.fingerprint()))
        toast("已迁移到手机：${watchEntry.issuer}")
    }

    fun handleScan(text: String): Boolean {
        val parsed = QrPayload.parseOtpAuth(text)
        if (parsed == null) {
            toast("识别到内容，但不是 otpauth:// 验证码链接")
            return false
        }
        if (entries.any { it.id == parsed.id }) {
            toast("条目已存在：${parsed.issuer}")
            return true
        }
        persist(entries + parsed)
        toast("已添加 ${parsed.issuer}（未处理），可在详情里推送到手表")
        return true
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

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val pass = pendingExportPass
        pendingExportPass = null
        if (uri == null || pass == null) return@rememberLauncherForActivityResult
        runCatching {
            val payload = BackupManager.Payload(entries = entries, snapshot = snapshot, themeId = VelaPalette.currentId)
            val text = BackupManager.encode(payload, pass)
            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(text) }
        }.onSuccess { toast("备份已导出") }.onFailure { toast("导出失败：${it.message ?: "无法写入"}") }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        if (text.isNullOrEmpty()) {
            toast("读取备份文件失败")
            return@rememberLauncherForActivityResult
        }
        pendingImportText = text
        backupMode = "import"
    }

    fun applyImport(text: String, pass: String) {
        val payload = BackupManager.decode(text, pass)
        if (payload == null) {
            toast("密码错误或备份文件无效")
            return
        }
        entries = payload.entries
        store.save(payload.entries)
        snapshot = payload.snapshot
        if (payload.snapshot != null) store.saveSnapshot(payload.snapshot.items, payload.snapshot.pulledAt) else store.clearSnapshot()
        payload.themeId?.let { id ->
            ThemeStore.save(context, id)
            VelaPalette.apply(id)
        }
        pendingImportText = null
        backupMode = null
        toast("已导入 ${payload.entries.size} 条")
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

    // ---- derived state ---------------------------------------------------------------------------

    val unhandledCount = entries.count { it.syncState == SyncState.UNHANDLED }
    val syncedCount = entries.count { it.syncState == SyncState.SYNCED }
    val pendingCount = entries.count { it.syncState == SyncState.PENDING }
    val localCount = entries.count { it.syncState == SyncState.LOCAL_ONLY }
    val watchCount = entries.count { it.watch }
    val reconciled = remember(entries, snapshot) { snapshot?.let { Reconcile.merge(entries, it.items) } }

    Surface(modifier = Modifier.fillMaxSize(), color = VelaPalette.Ink) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                when (tab) {
                    CompanionTab.PHONE -> PhoneTab(
                        entries = entries,
                        tick = tick,
                        unhandledCount = unhandledCount,
                        syncedCount = syncedCount,
                        pendingCount = pendingCount,
                        localCount = localCount,
                        onOpenEntry = { detailId = it.id },
                        onCopyEntry = { entry ->
                            val now = System.currentTimeMillis()
                            copyCode(entry, Totp.code(entry, now), Totp.remainingSeconds(entry.period, now))
                        },
                        onOpenImport = { importMenu = true },
                        onAddEntry = { creating = true },
                        onScanQr = { scanning = true },
                        onImportFile = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        onImportClipboard = { importFromClipboard() }
                    )
                    CompanionTab.WATCH -> WatchTab(
                        snapshot = snapshot,
                        reconciled = reconciled,
                        tick = tick,
                        watchCount = watchCount,
                        canReceive = transport.canReceive,
                        listeningReady = listeningReady,
                        pulling = pendingRequestId != null,
                        listenError = listenError,
                        transports = transports,
                        selectedId = transportId,
                        onSelectTransport = { transportId = it },
                        onPull = { pullWatch() },
                        onPushAll = { pushAll() },
                        onClearWatch = { clearWatch() },
                        onMigrate = { migrateFromWatch(it) },
                        onDeleteWatchItem = { id, markLocalOnly -> deleteWatchItem(id, markLocalOnly) },
                        onUseWatch = { useWatchVersion(it) },
                        onKeepPhone = { keepPhoneVersion(it) }
                    )
                    CompanionTab.SETTINGS -> SettingsTab(
                        lock = lock,
                        entryCount = entries.size,
                        onExportBackup = { backupMode = "export" },
                        onImportBackup = { importBackupLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
                        onClearLocal = {
                            persist(emptyList())
                            snapshot = null
                            toast("已清空本机列表")
                        }
                    )
                }
            }
            TabBar(current = tab, pendingCount = pendingCount + unhandledCount, onSelect = { tab = it })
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
            },
            onScan = {
                importMenu = false
                scanning = true
            }
        )
    }

    val newEntryTemplate = remember { TotpEntry(id = "", issuer = "", account = "", secret = "") }
    if (creating) {
        EntryEditorDialog(
            entry = newEntryTemplate,
            isNew = true,
            onDismiss = { creating = false },
            onSave = { created ->
                creating = false
                if (entries.any { it.id == created.id }) {
                    toast("条目已存在：${created.issuer}")
                } else {
                    persist(entries + created)
                    toast("已新增 ${created.issuer}（未处理），可在详情里推送到手表")
                }
            }
        )
    }
    if (scanning) {
        QrScannerDialog(
            onDismiss = { scanning = false },
            onResult = { text ->
                val accepted = handleScan(text)
                if (accepted) scanning = false
                accepted
            }
        )
    }

    // Detail (read-only) -> explicit edit button -> editor dialog.
    val detailed = entries.firstOrNull { it.id == detailId }
    if (detailed != null) {
        EntryDetailSheet(
            entry = detailed,
            tick = tick,
            onDismiss = { detailId = null },
            onCopy = { entry, code, remaining -> copyCode(entry, code, remaining) },
            onEdit = { editId = detailed.id },
            onPush = {
                detailId = null
                pushSingle(detailed)
            },
            onSetLocalOnly = { localOnly -> setLocalOnly(detailed, localOnly) },
            onDelete = {
                persist(entries.filterNot { it.id == detailed.id })
                detailId = null
                toast("已删除 ${detailed.issuer}（手表上的副本可在「手表」页移除）")
            }
        )
    }
    val editing = entries.firstOrNull { it.id == editId }
    if (editing != null) {
        EntryEditorDialog(
            entry = editing,
            onDismiss = { editId = null },
            onSave = { updated ->
                persist(entries.map { if (it.id == updated.id) updated else it })
                editId = null
                toast("已保存 ${updated.issuer}")
            }
        )
    }
    backupMode?.let { mode ->
        PassphraseDialog(
            title = if (mode == "export") "导出加密备份" else "输入备份密码",
            hint = if (mode == "export") "设置至少 6 位密码，导入时需要输入" else "输入导出备份时设置的密码",
            confirmLabel = if (mode == "export") "导出" else "导入",
            onDismiss = {
                backupMode = null
                pendingImportText = null
            },
            onConfirm = { pass ->
                if (mode == "export") {
                    backupMode = null
                    pendingExportPass = pass
                    exportLauncher.launch(BackupManager.suggestedFileName())
                } else {
                    val text = pendingImportText
                    if (text != null) applyImport(text, pass)
                }
            }
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Bottom tab bar
// ---------------------------------------------------------------------------------------------

@Composable
private fun TabBar(current: CompanionTab, pendingCount: Int, onSelect: (CompanionTab) -> Unit) {
    // Capsule dock with round icon bubbles (deliberately not a squared panel).
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(top = 6.dp, bottom = 12.dp)) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = VelaPalette.Panel,
            border = BorderStroke(1.dp, VelaPalette.Hair),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompanionTab.values().forEach { item ->
                    val active = item == current
                    val iconTint = if (active) VelaPalette.MintInk else VelaPalette.TextLo
                    val bubble = if (active) VelaPalette.Mint else Color.Transparent
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(percent = 50))
                            .clickable { onSelect(item) }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                modifier = Modifier.size(32.dp).clip(CircleShape).background(bubble),
                                contentAlignment = Alignment.Center
                            ) {
                                TabIcon(tab = item, tint = iconTint, bg = if (active) VelaPalette.Mint else VelaPalette.Panel, iconSize = 17.dp)
                            }
                            if (item == CompanionTab.WATCH && pendingCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(VelaPalette.Amber)
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            item.label,
                            style = body(10, if (active) VelaPalette.TextHi else VelaPalette.TextLo, weight = if (active) FontWeight.SemiBold else FontWeight.Medium)
                        )
                    }
                }
            }
        }
    }
}

/** Hand-drawn line icons (no icon dependency): otp card, wrist watch, sliders. */
@Composable
private fun TabIcon(tab: CompanionTab, tint: Color, bg: Color, iconSize: androidx.compose.ui.unit.Dp = 22.dp) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val w = size.width
        val h = size.height
        val thin = 1.8.dp.toPx()
        val stroke = Stroke(width = thin, cap = StrokeCap.Round)
        when (tab) {
            CompanionTab.PHONE -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.12f),
                    size = Size(w * 0.72f, h * 0.76f),
                    cornerRadius = CornerRadius(w * 0.16f),
                    style = stroke
                )
                listOf(0.35f to 0.36f, 0.57f to 0.36f, 0.35f to 0.56f, 0.57f to 0.56f).forEach { (x, y) ->
                    drawCircle(color = tint, radius = w * 0.055f, center = Offset(w * x, h * y))
                }
                drawLine(tint, Offset(w * 0.36f, h * 0.77f), Offset(w * 0.64f, h * 0.77f), thin, StrokeCap.Round)
            }
            CompanionTab.WATCH -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.26f, h * 0.26f),
                    size = Size(w * 0.48f, h * 0.48f),
                    cornerRadius = CornerRadius(w * 0.12f),
                    style = stroke
                )
                val strap = 2.2.dp.toPx()
                drawLine(tint, Offset(w * 0.38f, h * 0.26f), Offset(w * 0.38f, h * 0.1f), strap, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.62f, h * 0.26f), Offset(w * 0.62f, h * 0.1f), strap, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.74f), Offset(w * 0.38f, h * 0.9f), strap, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.62f, h * 0.74f), Offset(w * 0.62f, h * 0.9f), strap, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.5f, h * 0.37f), thin, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.61f, h * 0.56f), thin, StrokeCap.Round)
            }
            CompanionTab.SETTINGS -> {
                val ys = listOf(0.24f, 0.5f, 0.76f)
                val knobs = listOf(0.34f, 0.66f, 0.44f)
                for (i in ys.indices) {
                    val y = h * ys[i]
                    drawLine(tint, Offset(w * 0.12f, y), Offset(w * 0.88f, y), thin, StrokeCap.Round)
                    val center = Offset(w * knobs[i], y)
                    drawCircle(color = bg, radius = w * 0.11f, center = center)
                    drawCircle(color = tint, radius = w * 0.095f, center = center, style = Stroke(1.8.dp.toPx()))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Tab 1: phone view (the phone's own entries)
// ---------------------------------------------------------------------------------------------

@Composable
private fun PhoneTab(
    entries: List<TotpEntry>,
    tick: State<Long>,
    unhandledCount: Int,
    syncedCount: Int,
    pendingCount: Int,
    localCount: Int,
    onOpenEntry: (TotpEntry) -> Unit,
    onCopyEntry: (TotpEntry) -> Unit,
    onOpenImport: () -> Unit,
    onAddEntry: () -> Unit,
    onScanQr: () -> Unit,
    onImportFile: () -> Unit,
    onImportClipboard: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf<SyncState?>(null) }
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    val categories = remember(entries) {
        entries.map { it.category }.filter { it.isNotBlank() }.distinct()
    }
    val visible = remember(entries, query, statusFilter, categoryFilter) {
        EntryFilter.apply(entries, query, statusFilter, categoryFilter)
    }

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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AddPill(onClick = onAddEntry)
                    Spacer(Modifier.width(8.dp))
                    ImportPill(onClick = onOpenImport)
                }
            }
        }

        if (entries.isEmpty()) {
            item {
                Spacer(Modifier.height(4.dp))
                EmptyState(
                    onImportFile = onImportFile,
                    onImportClipboard = onImportClipboard,
                    onAddEntry = onAddEntry,
                    onScanQr = onScanQr
                )
            }
        } else {
            item {
                Spacer(Modifier.height(12.dp))
                SearchField(value = query, onChange = { query = it })
                Spacer(Modifier.height(10.dp))
            }
            item {
                StatusSegments(
                    all = entries.size,
                    unhandled = unhandledCount,
                    synced = syncedCount,
                    pending = pendingCount,
                    local = localCount,
                    selected = statusFilter,
                    onSelect = { statusFilter = it }
                )
            }
            if (categories.size > 1) {
                item {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CategoryChip("全部分类", categoryFilter == null) { categoryFilter = null }
                        categories.forEach { cat ->
                            CategoryChip(cat, categoryFilter == cat) { categoryFilter = if (categoryFilter == cat) null else cat }
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                Text(
                    "点按复制验证码 · 长按查看详情",
                    style = body(11, VelaPalette.TextLo),
                    modifier = Modifier.padding(start = 2.dp)
                )
                Spacer(Modifier.height(8.dp))
            }

            if (visible.isEmpty()) {
                item {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text("没有匹配的条目", style = body(15, VelaPalette.TextHi, weight = FontWeight.Medium))
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "调整搜索或筛选条件，或点此清除",
                            style = body(13, VelaPalette.TextLo),
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .clickable {
                                    query = ""
                                    statusFilter = null
                                    categoryFilter = null
                                }
                                .padding(vertical = 6.dp)
                        )
                    }
                }
            } else {
                items(visible, key = { it.id }, contentType = { "entry" }) { entry ->
                    EntryCard(
                        entry = entry,
                        tick = tick,
                        onCopy = { onCopyEntry(entry) },
                        onOpenDetail = { onOpenEntry(entry) }
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(6.dp), color = VelaPalette.Panel, border = BorderStroke(1.dp, VelaPalette.Hair), modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                cursorBrush = SolidColor(VelaPalette.Mint),
                textStyle = TextStyle(fontSize = 15.sp, color = VelaPalette.TextHi),
                modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text("搜索名称、账号或分类", style = body(15, VelaPalette.TextLo))
                        }
                        inner()
                    }
                }
            )
            if (value.isNotEmpty()) {
                Text(
                    "清除",
                    style = body(13, VelaPalette.Mint),
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .clickable { onChange("") }
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                )
            }
        }
    }
}

/** Single-row segmented status filter; counts sit under each label so five segments always fit. */
@Composable
private fun StatusSegments(
    all: Int,
    unhandled: Int,
    synced: Int,
    pending: Int,
    local: Int,
    selected: SyncState?,
    onSelect: (SyncState?) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = VelaPalette.Panel,
        border = BorderStroke(1.dp, VelaPalette.Hair),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusSegment("全部", all, selected == null, VelaPalette.Mint) { onSelect(null) }
            StatusSegment("未处理", unhandled, selected == SyncState.UNHANDLED, VelaPalette.Sky) {
                onSelect(if (selected == SyncState.UNHANDLED) null else SyncState.UNHANDLED)
            }
            StatusSegment("已同步", synced, selected == SyncState.SYNCED, VelaPalette.Mint) {
                onSelect(if (selected == SyncState.SYNCED) null else SyncState.SYNCED)
            }
            StatusSegment("待推送", pending, selected == SyncState.PENDING, VelaPalette.Amber) {
                onSelect(if (selected == SyncState.PENDING) null else SyncState.PENDING)
            }
            StatusSegment("仅本机", local, selected == SyncState.LOCAL_ONLY, VelaPalette.TextMid) {
                onSelect(if (selected == SyncState.LOCAL_ONLY) null else SyncState.LOCAL_ONLY)
            }
        }
    }
}

@Composable
private fun RowScope.StatusSegment(label: String, count: Int, active: Boolean, accent: Color, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) VelaPalette.Mint else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            label,
            style = body(
                12,
                if (active) VelaPalette.MintInk else VelaPalette.TextMid,
                weight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                lineHeight = 15
            ),
            maxLines = 1
        )
        Text(
            count.toString(),
            style = TextStyle(
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) VelaPalette.MintInk.copy(alpha = 0.72f) else accent
            ),
            maxLines = 1
        )
    }
}

@Composable
private fun CategoryChip(label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(percent = 50),
        color = if (active) VelaPalette.Mint.copy(alpha = 0.14f) else VelaPalette.Panel,
        border = BorderStroke(1.dp, if (active) VelaPalette.Mint.copy(alpha = 0.55f) else VelaPalette.Hair),
        modifier = Modifier.clip(RoundedCornerShape(percent = 50)).clickable(onClick = onClick)
    ) {
        Text(
            label,
            style = body(12, if (active) VelaPalette.TextHi else VelaPalette.TextMid, weight = if (active) FontWeight.SemiBold else FontWeight.Normal, lineHeight = 15),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun AddPill(onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = VelaPalette.Mint,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("＋ 新增", style = body(14, VelaPalette.MintInk, weight = FontWeight.SemiBold))
        }
    }
}

@Composable
private fun ImportPill(onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = VelaPalette.Panel,
        border = BorderStroke(1.dp, VelaPalette.Hair),
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("导入", style = body(14, VelaPalette.Mint, weight = FontWeight.SemiBold))
        }
    }
}

@Composable
private fun SummaryChip(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(1.dp), color = color, modifier = Modifier.width(6.dp).height(6.dp)) {}
        Spacer(Modifier.width(5.dp))
        Text(label, style = body(12, color))
    }
}

/**
 * Tap copies the current code (the high-frequency action); long-press opens the read-only detail
 * sheet, matching the tap-to-copy convention of authenticator apps.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryCard(entry: TotpEntry, tick: State<Long>, onCopy: () -> Unit, onOpenDetail: () -> Unit) {
    val meta = metaText(entry)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(VelaPalette.Panel, RoundedCornerShape(8.dp))
            .border(1.dp, VelaPalette.Hair, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                onClickLabel = "复制验证码",
                onLongClickLabel = "查看详情",
                onClick = onCopy,
                onLongClick = onOpenDetail
            )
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
            EntryCode(entry = entry, tick = tick)
        }
    }
}

/** The only part of a card that changes every second: reads [tick] itself so just this leaf recomposes. */
@Composable
private fun EntryCode(entry: TotpEntry, tick: State<Long>) {
    val nowMs = tick.value
    val code = remember(entry.secret, entry.algorithm, entry.digits, entry.period, nowMs / 1000L) {
        Totp.code(entry, nowMs)
    }
    val remaining = Totp.remainingSeconds(entry.period, nowMs)
    val fraction = Totp.remainingFraction(entry.period, nowMs)
    val expiring = Totp.isExpiring(entry.period, nowMs)
    val accent = if (expiring) VelaPalette.Coral else VelaPalette.Mint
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
                    .clip(RoundedCornerShape(1.dp))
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

@Composable
private fun CardStatus(state: SyncState) {
    val (label, color) = when (state) {
        SyncState.SYNCED -> "已同步" to VelaPalette.Mint
        SyncState.PENDING -> "待推送" to VelaPalette.Amber
        SyncState.UNHANDLED -> "未处理" to VelaPalette.Sky
        SyncState.LOCAL_ONLY -> "仅本机" to VelaPalette.TextLo
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(1.dp), color = color, modifier = Modifier.width(5.dp).height(5.dp)) {}
        Spacer(Modifier.width(5.dp))
        Text(label, style = body(12, color, weight = FontWeight.Medium))
    }
}

@Composable
private fun EmptyState(
    onImportFile: () -> Unit,
    onImportClipboard: () -> Unit,
    onAddEntry: () -> Unit,
    onScanQr: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 26.dp)) {
        Text("还没有验证码", style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = VelaPalette.TextHi))
        Spacer(Modifier.height(8.dp))
        Text(
            "扫码、手动新增或导入 bitwarden 未加密导出后，条目会显示在这里：本机直接算码，也可以推送到手表。",
            style = body(14, VelaPalette.TextMid, lineHeight = 21)
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("扫一扫", Modifier.weight(1f), onScanQr)
            SecondaryButton("手动新增", Modifier.weight(1f), onAddEntry)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("导入文件", Modifier.weight(1f), onImportFile)
            SecondaryButton("从剪贴板导入", Modifier.weight(1f), onImportClipboard)
        }
    }
}

@Composable
private fun ImportDialog(onDismiss: () -> Unit, onFile: () -> Unit, onClipboard: () -> Unit, onScan: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(10.dp),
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
                DialogOption("扫一扫二维码", "扫描验证器里的 otpauth:// 二维码，本地解析生成条目", onScan)
                DialogOption("从剪贴板导入", "粘贴 JSON 或每行一个 otpauth:// 链接", onClipboard)
                Spacer(Modifier.height(4.dp))
                Text(
                    "取消",
                    style = body(14, VelaPalette.TextMid),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(3.dp))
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
// Tab 2: watch view (snapshot read from the watch, separate from phone data)
// ---------------------------------------------------------------------------------------------

@Composable
private fun WatchTab(
    snapshot: WatchSnapshot?,
    reconciled: dev.velaotp.app.sync.ReconcileResult?,
    tick: State<Long>,
    watchCount: Int,
    canReceive: Boolean,
    listeningReady: Boolean,
    pulling: Boolean,
    listenError: String?,
    transports: List<WatchTransport>,
    selectedId: String,
    onSelectTransport: (String) -> Unit,
    onPull: () -> Unit,
    onPushAll: () -> Unit,
    onClearWatch: () -> Unit,
    onMigrate: (TotpEntry) -> Unit,
    onDeleteWatchItem: (String, Boolean) -> Unit,
    onUseWatch: (Conflict) -> Unit,
    onKeepPhone: (Conflict) -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }

    val conflicts = reconciled?.conflicts ?: emptyList()
    val watchOnly = reconciled?.watchOnly ?: emptyList()
    val localOnlyOnWatch = reconciled?.localOnlyOnWatch ?: emptyList()
    val localOnlyIds = localOnlyOnWatch.map { it.id }.toHashSet()
    val conflictIds = conflicts.map { it.phone.id }.toHashSet()
    val watchOnlyIds = watchOnly.map { it.id }.toHashSet()
    val consistent = (snapshot?.items ?: emptyList()).filter {
        it.id !in watchOnlyIds && it.id !in conflictIds && it.id !in localOnlyIds
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp)
    ) {
        item { TabHeader(title = "手表", subtitle = "Redmi Watch 6 · 独立视图") }

        item {
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val pullable = canReceive && listeningReady && !pulling
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (pullable) VelaPalette.Mint else VelaPalette.PanelHi,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable(enabled = pullable) { onPull() }
                ) {
                    Text(
                        text = when {
                            pulling -> "读取中…"
                            canReceive && !listeningReady -> "连接中…"
                            else -> "读取手表"
                        },
                        style = body(14, if (pullable) VelaPalette.MintInk else VelaPalette.TextLo, weight = FontWeight.SemiBold),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
                Text(
                    text = snapshot?.let { "上次读取 " + formatTime(it.pulledAt) } ?: "尚未读取",
                    style = mono(12, VelaPalette.TextLo)
                )
            }
        }

        item {
            Spacer(Modifier.height(12.dp))
            TransportList(transports = transports, selectedId = selectedId, onSelect = onSelectTransport)
            if (!canReceive) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "当前通道只支持向手表发送，无法读取或修改手表数据。切换到「小米穿戴（直连）」后才能使用手表视图的双向同步。",
                    style = body(12, VelaPalette.Amber, lineHeight = 18)
                )
            } else if (listenError != null) {
                Spacer(Modifier.height(8.dp))
                Text(listenError, style = body(12, VelaPalette.Coral, lineHeight = 18))
            }
        }

        if (snapshot == null) {
            item {
                Spacer(Modifier.height(16.dp))
                Surface(shape = RoundedCornerShape(8.dp), color = VelaPalette.Panel, border = BorderStroke(1.dp, VelaPalette.Hair), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text("还没有读取过手表", style = body(16, VelaPalette.TextHi, weight = FontWeight.SemiBold))
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "读取手表当前条目并在此展示，不改动本机列表。",
                            style = body(13, VelaPalette.TextMid, lineHeight = 19)
                        )
                    }
                }
            }
        } else {
            item {
                Spacer(Modifier.height(16.dp))
                Surface(shape = RoundedCornerShape(8.dp), color = VelaPalette.Panel, border = BorderStroke(1.dp, VelaPalette.Hair), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatColumn(snapshot.items.size, "手表上", VelaPalette.Mint)
                        StatColumn(conflicts.size, "冲突", if (conflicts.size > 0) VelaPalette.Amber else VelaPalette.TextLo)
                        StatColumn(watchOnly.size, "仅手表", if (watchOnly.size > 0) VelaPalette.Sky else VelaPalette.TextLo)
                    }
                }
            }

            if (localOnlyOnWatch.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "${localOnlyOnWatch.size} 条已设为仅本机但仍在手表，下次推送全部会移除。",
                        style = body(12, VelaPalette.TextLo, lineHeight = 18)
                    )
                }
            }

            if (conflicts.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(18.dp))
                    SectionLabel("冲突 ${conflicts.size} 条 · 同一 id 内容不同，请选择保留哪一边")
                    Spacer(Modifier.height(8.dp))
                }
                items(conflicts, key = { "c-" + it.phone.id }, contentType = { "conflict" }) { conflict ->
                    ConflictCard(
                        conflict = conflict,
                        tick = tick,
                        onKeepPhone = { onKeepPhone(conflict) },
                        onUseWatch = { onUseWatch(conflict) },
                        onRemoveFromWatch = { onDeleteWatchItem(conflict.watch.id, true) }
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }

            if (watchOnly.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(16.dp))
                    SectionLabel("仅手表 ${watchOnly.size} 条 · 手机上还没有，可迁移到手机")
                    Spacer(Modifier.height(8.dp))
                }
                items(watchOnly, key = { "w-" + it.id }, contentType = { "watchOnly" }) { item ->
                    WatchOnlyCard(
                        item = item,
                        tick = tick,
                        onMigrate = { onMigrate(item) },
                        onRemove = { onDeleteWatchItem(item.id, false) }
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }

            if (consistent.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(16.dp))
                    SectionLabel("与手机一致 ${consistent.size} 条")
                    Spacer(Modifier.height(4.dp))
                }
                items(consistent, key = { "s-" + it.id }, contentType = { "consistent" }) { item ->
                    ConsistentRow(item = item, tick = tick)
                    Hairline()
                }
            }
        }

        item {
            Spacer(Modifier.height(22.dp))
            PushAllButton(enabled = watchCount > 0, count = watchCount, onClick = onPushAll)
            Spacer(Modifier.height(8.dp))
            Text(
                "用本机标记为「同步到手表」的条目覆盖手表。",
                style = body(12, VelaPalette.TextLo, lineHeight = 18)
            )
        }

        item {
            Spacer(Modifier.height(16.dp))
            Hairline()
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("清空手表上的条目", style = body(14, VelaPalette.Coral, weight = FontWeight.Medium))
                    Spacer(Modifier.height(2.dp))
                    Text("保留手表 PIN 与设置", style = body(12, VelaPalette.TextLo, lineHeight = 17))
                }
                Text(
                    text = "清空",
                    style = body(14, VelaPalette.Coral, weight = FontWeight.SemiBold),
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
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
            text = { Text("将删除手表全部验证码，PIN 与设置保留。", style = body(14, VelaPalette.TextMid, lineHeight = 21)) },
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
private fun ConflictCard(
    conflict: Conflict,
    tick: State<Long>,
    onKeepPhone: () -> Unit,
    onUseWatch: () -> Unit,
    onRemoveFromWatch: () -> Unit
) {
    val phone = conflict.phone
    val watch = conflict.watch
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = VelaPalette.Panel,
        border = BorderStroke(1.dp, VelaPalette.Amber.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    phone.issuer,
                    style = body(16, VelaPalette.TextHi, weight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text("冲突", style = body(12, VelaPalette.Amber, weight = FontWeight.Medium))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "手机：${phone.issuer} · ${phone.account.ifEmpty { "—" }} · ${metaText(phone).ifEmpty { "SHA1·6位·30秒" }}",
                style = body(12, VelaPalette.TextMid, lineHeight = 18),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "手表：${watch.issuer} · ${watch.account.ifEmpty { "—" }} · ${metaText(watch).ifEmpty { "SHA1·6位·30秒" }}",
                style = body(12, VelaPalette.TextMid, lineHeight = 18),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            val nowMs = tick.value
            val phoneCode = Totp.code(phone, nowMs)
            val watchCode = Totp.code(watch, nowMs)
            Text(
                "当前验证码：手机 ${Totp.group(phoneCode)} · 手表 ${Totp.group(watchCode)}",
                style = mono(12, if (phoneCode == watchCode) VelaPalette.TextLo else VelaPalette.Amber)
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                SmallAction("保留手机", emphasized = false, onClick = onKeepPhone)
                Spacer(Modifier.width(8.dp))
                SmallAction("采用手表", emphasized = true, onClick = onUseWatch)
                Spacer(Modifier.weight(1f))
                Text(
                    "从手表移除",
                    style = body(12, VelaPalette.Coral),
                    modifier = Modifier.clip(RoundedCornerShape(3.dp)).clickable(onClick = onRemoveFromWatch).padding(horizontal = 8.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun WatchOnlyCard(item: TotpEntry, tick: State<Long>, onMigrate: () -> Unit, onRemove: () -> Unit) {
    val nowMs = tick.value
    val code = remember(item.secret, item.algorithm, item.digits, item.period, nowMs / 1000L) { Totp.code(item, nowMs) }
    Surface(shape = RoundedCornerShape(6.dp), color = VelaPalette.Panel, border = BorderStroke(1.dp, VelaPalette.Sky.copy(alpha = 0.35f)), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.issuer, style = body(16, VelaPalette.TextHi, weight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (item.account.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(item.account, style = mono(13, VelaPalette.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("仅手表", style = body(12, VelaPalette.Sky, weight = FontWeight.Medium))
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    Totp.group(code),
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = VelaPalette.TextHi),
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallAction("迁移到手机", emphasized = true, onClick = onMigrate)
                Spacer(Modifier.weight(1f))
                Text(
                    "从手表删除",
                    style = body(12, VelaPalette.Coral),
                    modifier = Modifier.clip(RoundedCornerShape(3.dp)).clickable(onClick = onRemove).padding(horizontal = 8.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun ConsistentRow(item: TotpEntry, tick: State<Long>) {
    val nowMs = tick.value
    val code = remember(item.secret, item.algorithm, item.digits, item.period, nowMs / 1000L) { Totp.code(item, nowMs) }
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(item.issuer, style = body(15, VelaPalette.TextHi, weight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.account.isNotEmpty()) {
                Text(item.account, style = mono(12, VelaPalette.TextLo), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(Totp.group(code), style = mono(18, VelaPalette.TextHi, weight = FontWeight.Medium))
        Spacer(Modifier.width(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(1.dp), color = VelaPalette.Mint, modifier = Modifier.width(5.dp).height(5.dp)) {}
            Spacer(Modifier.width(4.dp))
            Text("一致", style = body(11, VelaPalette.Mint))
        }
    }
}

@Composable
private fun SmallAction(label: String, emphasized: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = if (emphasized) VelaPalette.Mint else VelaPalette.PanelHi,
        border = if (emphasized) null else BorderStroke(1.dp, VelaPalette.Hair),
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick)
    ) {
        Text(
            label,
            style = body(13, if (emphasized) VelaPalette.MintInk else VelaPalette.TextHi, weight = FontWeight.SemiBold),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun StatColumn(value: Int, label: String, color: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(value.toString(), style = mono(26, VelaPalette.TextHi, weight = FontWeight.Bold))
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(1.dp), color = color, modifier = Modifier.width(6.dp).height(6.dp)) {}
            Spacer(Modifier.width(5.dp))
            Text(label, style = body(12, VelaPalette.TextLo))
        }
    }
}

@Composable
private fun TransportList(transports: List<WatchTransport>, selectedId: String, onSelect: (String) -> Unit) {
    val only = transports.singleOrNull()
    if (only != null) {
        Surface(shape = RoundedCornerShape(6.dp), color = VelaPalette.Panel, border = BorderStroke(1.dp, VelaPalette.Hair), modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = VelaPalette.Mint, modifier = Modifier.size(7.dp)) {}
                Spacer(Modifier.width(10.dp))
                Text(only.displayName, style = body(14, VelaPalette.TextHi, weight = FontWeight.Medium))
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        transports.forEach { item ->
            val selected = item.id == selectedId
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (selected) VelaPalette.PanelHi else VelaPalette.Panel,
                border = BorderStroke(1.dp, if (selected) VelaPalette.Mint.copy(alpha = 0.6f) else VelaPalette.Hair),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { onSelect(item.id) }
            ) {
                Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape, color = if (selected) VelaPalette.Mint else VelaPalette.Hair, modifier = Modifier.size(7.dp)) {}
                    Spacer(Modifier.width(10.dp))
                    Text(
                        item.displayName,
                        style = body(14, if (selected) VelaPalette.TextHi else VelaPalette.TextMid, weight = FontWeight.Medium),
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
        shape = RoundedCornerShape(8.dp),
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
private fun SettingsTab(
    lock: AppLock,
    entryCount: Int,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onClearLocal: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    var lockEnabled by remember { mutableStateOf(lock.isEnabled()) }
    var bioEnabled by remember { mutableStateOf(lock.biometricEnabled()) }
    var pinDialog by remember { mutableStateOf<PinMode?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var themePage by remember { mutableStateOf(false) }

    fun toggleBiometric(want: Boolean) {
        if (!want) {
            lock.disableBiometric()
            bioEnabled = false
            Toast.makeText(context, "已关闭指纹 / 图案解锁", Toast.LENGTH_SHORT).show()
            return
        }
        val act = activity
        if (act == null) {
            Toast.makeText(context, "当前环境不支持系统身份验证", Toast.LENGTH_SHORT).show()
            return
        }
        if (BiometricGate.canAuthenticate(context) != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(context, BiometricGate.unavailableMessage(context), Toast.LENGTH_LONG).show()
            return
        }
        BiometricGate.promptEnable(act) { outcome ->
            when (outcome) {
                is BioOutcome.Success -> {
                    if (lock.enableBiometric(outcome.cipher)) {
                        bioEnabled = true
                        Toast.makeText(context, "已开启指纹 / 图案解锁", Toast.LENGTH_SHORT).show()
                    } else {
                        bioEnabled = false
                        Toast.makeText(context, "开启失败，请重试", Toast.LENGTH_SHORT).show()
                    }
                }
                BioOutcome.Invalidated -> {
                    bioEnabled = false
                    Toast.makeText(context, "本机密钥已失效，请重试", Toast.LENGTH_SHORT).show()
                }
                is BioOutcome.Failed -> Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
                BioOutcome.Cancelled -> Unit
            }
        }
    }

    if (themePage) {
        BackHandler { themePage = false }
        ThemePage(onBack = { themePage = false })
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp)
    ) {
        item { TabHeader(title = "设置") }

        item {
            Spacer(Modifier.height(20.dp))
            SectionLabel("外观")
            Spacer(Modifier.height(8.dp))
            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { themePage = true }.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ThemeSwatch(VelaPalette.themeSpec)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("主题", style = body(15, VelaPalette.TextHi, weight = FontWeight.Medium))
                        Spacer(Modifier.height(2.dp))
                        val groupLabel = if (VelaPalette.isDark) "深色" else "浅色"
                        val themeSub = if (VelaPalette.currentLabel == groupLabel) "当前：${VelaPalette.currentLabel}" else "当前：${VelaPalette.currentLabel} · $groupLabel"
                        Text(themeSub, style = body(12, VelaPalette.TextLo))
                    }
                    Text("›", style = body(18, VelaPalette.TextLo))
                }
            }
        }

        item {
            Spacer(Modifier.height(20.dp))
            SectionLabel("应用锁")
            Spacer(Modifier.height(8.dp))
            SettingsCard {
                Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启动时要求 PIN", style = body(15, VelaPalette.TextHi, weight = FontWeight.Medium))
                        Spacer(Modifier.height(3.dp))
                        Text("启动或离开 1 分钟后需输入 PIN", style = body(12, VelaPalette.TextLo, lineHeight = 17))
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text("修改 PIN", style = body(15, VelaPalette.TextHi))
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (lock.hasRecovery()) "会重新生成恢复代码" else "更换 PIN 时生成恢复代码",
                                style = body(12, VelaPalette.TextLo)
                            )
                        }
                        Text("›", style = body(18, VelaPalette.TextLo))
                    }
                    Hairline()
                    Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("指纹 / 图案解锁", style = body(15, VelaPalette.TextHi, weight = FontWeight.Medium))
                            Spacer(Modifier.height(3.dp))
                            Text("通过系统指纹、锁屏图案或密码解锁，PIN 仍可用", style = body(12, VelaPalette.TextLo, lineHeight = 17))
                        }
                        Switch(
                            checked = bioEnabled,
                            onCheckedChange = { want -> toggleBiometric(want) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = VelaPalette.MintInk,
                                checkedTrackColor = VelaPalette.Mint,
                                uncheckedThumbColor = VelaPalette.TextMid,
                                uncheckedTrackColor = VelaPalette.PanelHi,
                                uncheckedBorderColor = VelaPalette.Hair
                            )
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "PIN 参与加密本机数据，忘记可在锁屏页用恢复代码重置。指纹 / 图案解锁仅在本机有效，更换指纹后需用 PIN 解锁并重新开启。",
                style = body(12, VelaPalette.TextLo, lineHeight = 18)
            )
        }

        item {
            Spacer(Modifier.height(22.dp))
            SectionLabel("数据")
            Spacer(Modifier.height(8.dp))
            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onExportBackup).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("导出加密备份", style = body(15, VelaPalette.TextHi))
                        Spacer(Modifier.height(3.dp))
                        Text("条目、状态与主题，需设置密码", style = body(12, VelaPalette.TextLo))
                    }
                    Text("›", style = body(18, VelaPalette.TextLo))
                }
                Hairline()
                Row(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onImportBackup).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("导入加密备份", style = body(15, VelaPalette.TextHi))
                        Spacer(Modifier.height(3.dp))
                        Text("从备份文件恢复（新手机同样适用）", style = body(12, VelaPalette.TextLo))
                    }
                    Text("›", style = body(18, VelaPalette.TextLo))
                }
                Hairline()
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { confirmClear = true }.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("清空本机列表", style = body(15, VelaPalette.Coral, weight = FontWeight.Medium))
                        Spacer(Modifier.height(3.dp))
                        Text("不影响手表", style = body(12, VelaPalette.TextLo))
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
                bioEnabled = lock.biometricEnabled()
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
            text = { Text("将删除本机 $entryCount 条记录；不影响手表。", style = body(14, VelaPalette.TextMid, lineHeight = 21)) },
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
private fun PassphraseDialog(
    title: String,
    hint: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var pass by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = VelaPalette.Panel,
            border = BorderStroke(1.dp, VelaPalette.Hair),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(title, style = body(18, VelaPalette.TextHi, weight = FontWeight.SemiBold))
                Spacer(Modifier.height(6.dp))
                Text(hint, style = body(13, VelaPalette.TextMid, lineHeight = 19))
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(VelaPalette.Ink)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    if (pass.isEmpty()) Text("至少 6 位", style = body(15, VelaPalette.TextLo))
                    BasicTextField(
                        value = pass,
                        onValueChange = { pass = it.take(64) },
                        singleLine = true,
                        cursorBrush = SolidColor(VelaPalette.Mint),
                        textStyle = TextStyle(fontSize = 15.sp, color = VelaPalette.TextHi),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    val enabled = pass.length >= BackupManager.MIN_PASSPHRASE
                    Text(
                        "取消",
                        style = body(14, VelaPalette.TextMid),
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = if (enabled) VelaPalette.Mint else VelaPalette.PanelHi,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(enabled = enabled) { onConfirm(pass) }
                    ) {
                        Text(
                            confirmLabel,
                            style = body(15, if (enabled) VelaPalette.MintInk else VelaPalette.TextLo, weight = FontWeight.SemiBold),
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

/** Small palette chip: theme background + accent bar + surface dot. */
@Composable
private fun ThemeSwatch(spec: ThemeSpec, size: Dp = 30.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(spec.ink)
            .border(1.dp, VelaPalette.Hair, RoundedCornerShape(6.dp))
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = size * 0.16f)
                .width(size * 0.44f)
                .height(size * 0.14f)
                .clip(RoundedCornerShape(2.dp))
                .background(spec.mint)
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = size * 0.14f)
                .size(size * 0.24f)
                .clip(CircleShape)
                .background(spec.panel)
        )
    }
}

/** Dedicated theme picker page: two-column preview grid grouped by light / dark. */
@Composable
private fun ThemePage(onBack: () -> Unit) {
    val context = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("主题", style = TextStyle(fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = VelaPalette.TextHi))
                    Spacer(Modifier.height(4.dp))
                    Text("点按即可预览并应用", style = body(13, VelaPalette.TextLo))
                }
                Surface(
                    shape = RoundedCornerShape(percent = 50),
                    color = VelaPalette.Panel,
                    border = BorderStroke(1.dp, VelaPalette.Hair),
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .clickable(onClick = onBack)
                ) {
                    Text(
                        "返回",
                        style = body(13, VelaPalette.TextMid, weight = FontWeight.Medium),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }
        listOf("浅色" to Themes.lightThemes, "深色" to Themes.darkThemes).forEach { (title, list) ->
            item {
                Spacer(Modifier.height(20.dp))
                SectionLabel(title)
                Spacer(Modifier.height(8.dp))
            }
            items(list.chunked(2)) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { spec ->
                        ThemePreviewCard(
                            spec = spec,
                            selected = VelaPalette.currentId == spec.id,
                            modifier = Modifier.weight(1f)
                        ) {
                            ThemeStore.save(context, spec.id)
                            VelaPalette.apply(spec)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewCard(spec: ThemeSpec, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(VelaPalette.Panel)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) VelaPalette.Mint else VelaPalette.Hair, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(10.dp)
    ) {
        // Miniature app preview rendered with the candidate palette itself.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(spec.ink)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(9.dp)) {
                Box(Modifier.width(46.dp).height(5.dp).clip(RoundedCornerShape(2.dp)).background(spec.panel))
                Spacer(Modifier.height(7.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(38.dp).height(9.dp).clip(RoundedCornerShape(2.dp)).background(spec.mint))
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(7.dp).clip(CircleShape).background(spec.coral))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.weight(1f).height(15.dp).clip(RoundedCornerShape(3.dp)).background(spec.panel))
                    Box(Modifier.weight(1f).height(15.dp).clip(RoundedCornerShape(3.dp)).background(spec.panel))
                    Box(Modifier.weight(1f).height(15.dp).clip(RoundedCornerShape(3.dp)).background(spec.panelHi))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                spec.label,
                style = body(14, if (selected) VelaPalette.TextHi else VelaPalette.TextMid, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            if (selected) {
                Canvas(modifier = Modifier.size(16.dp)) {
                    drawCircle(VelaPalette.Mint)
                    val w = size.width
                    val h = size.height
                    val check = Path().apply {
                        moveTo(w * 0.28f, h * 0.52f)
                        lineTo(w * 0.44f, h * 0.68f)
                        lineTo(w * 0.73f, h * 0.34f)
                    }
                    drawPath(check, VelaPalette.MintInk, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            } else {
                Text(if (spec.dark) "深色" else "浅色", style = body(11, VelaPalette.TextLo))
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(8.dp), color = VelaPalette.Panel, border = BorderStroke(1.dp, VelaPalette.Hair), modifier = Modifier.fillMaxWidth()) {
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
        shape = RoundedCornerShape(6.dp),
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

private fun formatTime(ts: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))

private fun body(size: Int, color: Color, weight: FontWeight = FontWeight.Normal, lineHeight: Int = size + 6): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = lineHeight.sp, color = color, fontWeight = weight)

private fun mono(size: Int, color: Color, weight: FontWeight = FontWeight.Normal): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = (size + 5).sp, color = color, fontWeight = weight, fontFamily = FontFamily.Monospace)
