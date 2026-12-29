package dev.velaotp.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import dev.velaotp.app.data.AppLock
import dev.velaotp.app.data.PinCrypto

enum class PinMode { SETUP, CHANGE, DISABLE }

@Composable
private fun PinDots(filled: Int, total: Int, error: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(total.coerceAtLeast(6).coerceAtMost(12)) { index ->
            val isFilled = index < filled
            Surface(
                shape = CircleShape,
                color = when {
                    error -> VelaPalette.Coral
                    isFilled -> VelaPalette.Mint
                    else -> VelaPalette.Hair
                },
                modifier = Modifier.size(if (isFilled) 12.dp else 10.dp)
            ) {}
        }
    }
}

@Composable
private fun PinKeypad(
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean,
    confirmLabel: String = "确定"
) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("删除", "0", "确定"))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { label ->
                    val isConfirm = label == "确定"
                    val isDelete = label == "删除"
                    val enabled = !isConfirm || confirmEnabled
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isConfirm) (if (confirmEnabled) VelaPalette.Mint else VelaPalette.PanelHi) else VelaPalette.Panel,
                        border = if (isConfirm) null else BorderStroke(1.dp, VelaPalette.Hair),
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .then(
                                if (enabled) Modifier.clickable {
                                    when {
                                        isDelete -> onDelete()
                                        isConfirm -> onConfirm()
                                        else -> onDigit(label[0])
                                    }
                                } else Modifier
                            )
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = if (isConfirm) confirmLabel else label,
                                style = if (isConfirm) {
                                    body(if (confirmLabel.length > 2) 14 else 16, if (confirmEnabled) VelaPalette.MintInk else VelaPalette.TextMid, weight = FontWeight.SemiBold)
                                } else if (isDelete) {
                                    body(16, VelaPalette.TextMid, weight = FontWeight.SemiBold)
                                } else {
                                    mono(24, VelaPalette.TextHi, weight = FontWeight.SemiBold)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** How many digits are entered / the maximum for the free-length steps: "已输入 7 位 · 最多 12 位". */
private fun pinProgressLabel(filled: Int, confirmed: Int? = null): String =
    if (confirmed != null) "已输入 $filled / $confirmed 位" else "已输入 $filled 位 · 最多 ${PinCrypto.MAX_LEN} 位"

/** Status line under the PIN dots: error first, otherwise live length feedback. */
private fun pinStepStatus(input: String, error: String, confirmTarget: Int? = null): String = when {
    error.isNotEmpty() -> error
    confirmTarget != null -> pinProgressLabel(input.length, confirmTarget)
    input.isEmpty() -> "6–${PinCrypto.MAX_LEN} 位数字，输完点「确定」"
    else -> pinProgressLabel(input.length)
}

/** Confirm-key label that states the length being submitted, so 6 digits never looks like the max. */
private fun confirmKeyLabel(input: String): String =
    if (input.length >= PinCrypto.MIN_LEN) "确定·${input.length}位" else "确定"

/** Modal that resets the lock with a recovery code, then shows a fresh recovery code. */
@Composable
private fun RecoveryDialog(lock: AppLock, onDismiss: () -> Unit, onReset: () -> Unit) {
    val context = LocalContext.current
    var step by remember { mutableStateOf("code") }
    var codeInput by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var firstPin by remember { mutableStateOf("") }
    var newRecovery by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    fun submitCode() {
        if (lock.verifyRecovery(codeInput)) {
            error = ""
            codeInput = ""
            pin = ""
            step = "new"
        } else {
            error = "恢复代码不正确"
            codeInput = ""
        }
    }

    fun submitPin() {
        if (step == "new") {
            if (!PinCrypto.isValidPin(pin)) {
                error = "新 PIN 需为 6–12 位数字"
                return
            }
            firstPin = pin
            pin = ""
            error = ""
            step = "confirm"
            return
        }
        if (pin != firstPin) {
            error = "两次输入不一致，请重新输入"
            pin = ""
            firstPin = ""
            step = "new"
            return
        }
        newRecovery = lock.setPin(pin)
        error = ""
        step = "shown"
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = VelaPalette.Panel,
            border = BorderStroke(1.dp, VelaPalette.Hair),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (step) {
                    "code" -> {
                        Text("使用恢复代码", style = body(18, VelaPalette.TextHi, weight = FontWeight.SemiBold))
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "输入设置 PIN 时保存的 12 位恢复代码，可重置 PIN。",
                            style = body(13, VelaPalette.TextMid, lineHeight = 19),
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(16.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(VelaPalette.Ink)
                                .padding(horizontal = 14.dp, vertical = 14.dp)
                        ) {
                            if (codeInput.isEmpty()) {
                                Text("XXXX-XXXX-XXXX", style = mono(17, VelaPalette.TextLo))
                            }
                            BasicTextField(
                                value = codeInput,
                                onValueChange = { codeInput = it.uppercase().take(16) },
                                singleLine = true,
                                cursorBrush = SolidColor(VelaPalette.Mint),
                                textStyle = mono(17, VelaPalette.TextHi, weight = FontWeight.SemiBold),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(error.ifEmpty { " " }, style = body(12, VelaPalette.Coral), modifier = Modifier.height(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            DialogAction("取消", Modifier.weight(1f), onClick = onDismiss)
                            DialogAction("验证", Modifier.weight(1f), enabled = PinCrypto.isValidRecovery(codeInput), onClick = { submitCode() })
                        }
                    }
                    "new", "confirm" -> {
                        Text(if (step == "new") "设置新 PIN" else "再次输入新 PIN", style = body(18, VelaPalette.TextHi, weight = FontWeight.SemiBold))
                        Spacer(Modifier.height(6.dp))
                        Text("6–12 位数字，输完点「确定」。重置后会生成新的恢复代码。", style = body(13, VelaPalette.TextMid), textAlign = TextAlign.Center)
                        Spacer(Modifier.height(14.dp))
                        PinDots(pin.length, if (step == "confirm") firstPin.length else PinCrypto.MAX_LEN, error.isNotEmpty())
                        Spacer(Modifier.height(8.dp))
                        Text(
                            pinStepStatus(pin, error, if (step == "confirm") firstPin.length else null),
                            style = body(12, if (error.isNotEmpty()) VelaPalette.Coral else VelaPalette.TextLo),
                            modifier = Modifier.height(18.dp)
                        )
                        PinKeypad(
                            onDigit = { ch ->
                                if (pin.length < PinCrypto.MAX_LEN) {
                                    error = ""
                                    pin += ch
                                    if (step == "confirm" && pin.length == firstPin.length) submitPin()
                                }
                            },
                            onDelete = {
                                if (pin.isNotEmpty()) pin = pin.dropLast(1)
                                error = ""
                            },
                            onConfirm = { if (pin.length >= PinCrypto.MIN_LEN) submitPin() },
                            confirmEnabled = pin.length >= PinCrypto.MIN_LEN,
                            confirmLabel = confirmKeyLabel(pin)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "取消",
                            style = body(14, VelaPalette.TextMid),
                            modifier = Modifier.clip(RoundedCornerShape(3.dp)).clickable(onClick = onDismiss).padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    else -> {
                        Text("新的恢复代码", style = body(18, VelaPalette.TextHi, weight = FontWeight.SemiBold))
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "请立即保存。忘记 PIN 时凭此代码重置，仅显示这一次。",
                            style = body(13, VelaPalette.TextMid, lineHeight = 19),
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            newRecovery,
                            style = mono(21, VelaPalette.Mint, weight = FontWeight.SemiBold),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(VelaPalette.Ink)
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "复制到剪贴板",
                            style = body(13, VelaPalette.Mint),
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .clickable {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("recovery code", newRecovery))
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        DialogAction("我已保存，解锁", Modifier.fillMaxWidth(), onClick = onReset)
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogAction(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (enabled) VelaPalette.Mint else VelaPalette.PanelHi,
        modifier = modifier.height(48.dp).clip(RoundedCornerShape(6.dp)).clickable(enabled = enabled, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(label, style = body(15, if (enabled) VelaPalette.MintInk else VelaPalette.TextLo, weight = FontWeight.SemiBold))
        }
    }
}

@Composable
private fun FingerprintIcon(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
        fun arc(l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float, alpha: Float = 1f) {
            drawArc(
                color = color.copy(alpha = alpha),
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(w * l, h * t),
                size = Size(w * (r - l), h * (b - t)),
                style = stroke
            )
        }
        arc(0.10f, 0.06f, 0.90f, 0.86f, 195f, 150f)
        arc(0.24f, 0.20f, 0.76f, 0.76f, 200f, 140f, 0.9f)
        arc(0.38f, 0.34f, 0.62f, 0.66f, 205f, 130f, 0.8f)
        drawCircle(color, radius = 0.8.dp.toPx(), center = Offset(w * 0.5f, h * 0.70f))
    }
}

/** Full-screen gate shown before the companion UI when the app lock is enabled. */
@Composable
fun LockScreen(lock: AppLock, onUnlocked: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var recoveryOpen by remember { mutableStateOf(false) }
    val pinLen = remember { lock.pinLength() }
    var bioOn by remember { mutableStateOf(lock.biometricEnabled()) }
    var bioBusy by remember { mutableStateOf(false) }

    fun launchBiometric() {
        val act = activity ?: return
        if (!bioOn || bioBusy) return
        val blob = lock.biometricBlob()
        if (blob == null) {
            bioOn = false
            return
        }
        bioBusy = true
        error = ""
        BiometricGate.promptUnlock(act, blob) { outcome ->
            bioBusy = false
            when (outcome) {
                is BioOutcome.Success -> {
                    if (lock.verifyBiometric(outcome.cipher)) {
                        onUnlocked()
                    } else {
                        error = "生物识别解锁失败，请使用 PIN"
                    }
                }
                BioOutcome.Invalidated -> {
                    lock.disableBiometric()
                    bioOn = false
                    error = "指纹信息已变更，请用 PIN 解锁后重新开启"
                }
                is BioOutcome.Failed -> error = outcome.message
                BioOutcome.Cancelled -> Unit
            }
        }
    }

    fun submit(value: String) {
        if (lock.verify(value)) {
            onUnlocked()
        } else {
            error = "PIN 不正确，请重试"
            pin = ""
        }
    }

    LaunchedEffect(Unit) {
        // Offer the system prompt right away when biometric unlock is enabled; the PIN keypad
        // stays visible behind it as the fallback.
        if (bioOn) {
            kotlinx.coroutines.delay(180)
            launchBiometric()
        }
    }

    if (recoveryOpen) {
        RecoveryDialog(
            lock = lock,
            onDismiss = { recoveryOpen = false },
            onReset = {
                recoveryOpen = false
                onUnlocked()
            }
        )
    }

    Surface(color = VelaPalette.Ink, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = VelaPalette.Mint, modifier = Modifier.size(8.dp)) {}
                Spacer(Modifier.width(9.dp))
                Text("腕上验证器", style = body(20, VelaPalette.TextHi, weight = FontWeight.SemiBold))
            }
            Spacer(Modifier.height(8.dp))
            Text("应用已锁定", style = body(14, VelaPalette.TextMid))
            Spacer(Modifier.height(24.dp))
            PinDots(pin.length, pinLen, error.isNotEmpty())
            Spacer(Modifier.height(12.dp))
            Text(
                text = error.ifEmpty { " " },
                style = body(13, VelaPalette.Coral),
                modifier = Modifier.height(20.dp)
            )
            Spacer(Modifier.height(if (bioOn) 8.dp else 18.dp))
            if (bioOn) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = VelaPalette.PanelHi,
                    border = BorderStroke(1.dp, VelaPalette.Mint.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = !bioBusy) { launchBiometric() }
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FingerprintIcon(if (bioBusy) VelaPalette.TextMid else VelaPalette.Mint)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (bioBusy) "等待系统验证…" else "指纹 / 图案解锁",
                            style = body(15, if (bioBusy) VelaPalette.TextMid else VelaPalette.Mint, weight = FontWeight.SemiBold)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            PinKeypad(
                onDigit = { ch ->
                    if (pin.length < PinCrypto.MAX_LEN) {
                        val next = pin + ch
                        error = ""
                        pin = next
                        if (next.length == pinLen) submit(next)
                    }
                },
                onDelete = {
                    if (pin.isNotEmpty()) pin = pin.dropLast(1)
                    error = ""
                },
                onConfirm = { if (pin.length >= PinCrypto.MIN_LEN) submit(pin) },
                confirmEnabled = pin.length >= PinCrypto.MIN_LEN
            )
            Spacer(Modifier.height(8.dp))
            if (lock.hasRecovery()) {
                Text(
                    "忘记 PIN？",
                    style = body(13, VelaPalette.TextMid),
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { recoveryOpen = true }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * PIN dialog used by the settings tab: create, change (verify old first) or disable (verify first).
 * After a successful set/change it shows the one-time recovery code before calling [onDone].
 */
@Composable
fun PinDialog(mode: PinMode, lock: AppLock, onDismiss: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    // Steps: verify (only CHANGE/DISABLE) -> new -> confirm (SETUP/CHANGE) -> recovery
    var step by remember { mutableStateOf(if (mode == PinMode.SETUP) "new" else "verify") }
    var input by remember { mutableStateOf("") }
    var firstPin by remember { mutableStateOf("") }
    var recoveryCode by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    val title = when (step) {
        "recovery" -> "保存恢复代码"
        else -> when (mode) {
            PinMode.SETUP -> "设置应用 PIN"
            PinMode.CHANGE -> "修改应用 PIN"
            PinMode.DISABLE -> "关闭应用锁"
        }
    }
    val hint = when (step) {
        "verify" -> "输入当前 PIN"
        "new" -> if (mode == PinMode.SETUP) "输入 6–12 位数字，输完点「确定」" else "输入新的 6–12 位 PIN，输完点「确定」"
        "confirm" -> "再次输入以确认"
        else -> "忘记 PIN 时凭此代码重置，仅显示这一次"
    }
    // Verify knows the exact length; new / confirm show all 12 slots so the limit is visible.
    val dotTotal = when (step) {
        "verify" -> lock.pinLength()
        else -> PinCrypto.MAX_LEN
    }

    fun submit() {
        when (step) {
            "verify" -> {
                if (lock.verify(input)) {
                    input = ""
                    error = ""
                    if (mode == PinMode.DISABLE) {
                        lock.disable()
                        onDone()
                    } else {
                        step = "new"
                    }
                } else {
                    error = "当前 PIN 不正确"
                    input = ""
                }
            }
            "new" -> {
                if (!PinCrypto.isValidPin(input)) {
                    error = "PIN 需为 6–12 位数字"
                    input = ""
                    return
                }
                firstPin = input
                input = ""
                error = ""
                step = "confirm"
            }
            "confirm" -> {
                if (input != firstPin) {
                    error = "两次输入不一致，请重新输入"
                    input = ""
                    step = "new"
                    return
                }
                recoveryCode = lock.setPin(input)
                input = ""
                error = ""
                step = "recovery"
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = VelaPalette.Panel,
            border = BorderStroke(1.dp, VelaPalette.Hair),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(title, style = body(18, VelaPalette.TextHi, weight = FontWeight.SemiBold))
                Spacer(Modifier.height(6.dp))
                Text(hint, style = body(13, VelaPalette.TextMid), textAlign = TextAlign.Center)
                if (step == "recovery") {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        recoveryCode,
                        style = mono(21, VelaPalette.Mint, weight = FontWeight.SemiBold),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(VelaPalette.Ink)
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "复制到剪贴板",
                        style = body(13, VelaPalette.Mint),
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("recovery code", recoveryCode))
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                    Spacer(Modifier.height(14.dp))
                    DialogAction("我已保存", Modifier.fillMaxWidth(), onClick = onDone)
                    Spacer(Modifier.height(6.dp))
                } else {
                    Spacer(Modifier.height(18.dp))
                    PinDots(input.length, dotTotal, error.isNotEmpty())
                    Spacer(Modifier.height(10.dp))
                    val status = if (step == "verify") {
                        error.ifEmpty { " " }
                    } else {
                        pinStepStatus(input, error, if (step == "confirm") firstPin.length else null)
                    }
                    Text(
                        status,
                        style = body(13, if (error.isNotEmpty()) VelaPalette.Coral else VelaPalette.TextLo),
                        modifier = Modifier.height(20.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    PinKeypad(
                        onDigit = { ch ->
                            if (input.length < PinCrypto.MAX_LEN) {
                                error = ""
                                input += ch
                                // Auto-submit once the known length is reached (verify step, or the
                                // confirmation step when it matches the first PIN's length).
                                if (step == "verify" && input.length == lock.pinLength()) submit()
                                if (step == "confirm" && firstPin.isNotEmpty() && input.length == firstPin.length) submit()
                            }
                        },
                        onDelete = {
                            if (input.isNotEmpty()) input = input.dropLast(1)
                            error = ""
                        },
                        onConfirm = { if (input.length >= PinCrypto.MIN_LEN) submit() },
                        confirmEnabled = input.length >= PinCrypto.MIN_LEN,
                        confirmLabel = if (step == "verify") "确定" else confirmKeyLabel(input)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "取消",
                        style = body(14, VelaPalette.TextMid),
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

private fun body(size: Int, color: Color, weight: FontWeight = FontWeight.Normal, lineHeight: Int = size + 6): androidx.compose.ui.text.TextStyle =
    androidx.compose.ui.text.TextStyle(fontSize = size.sp, lineHeight = lineHeight.sp, color = color, fontWeight = weight)

private fun mono(size: Int, color: Color, weight: FontWeight = FontWeight.Normal): androidx.compose.ui.text.TextStyle =
    androidx.compose.ui.text.TextStyle(fontSize = size.sp, lineHeight = (size + 5).sp, color = color, fontWeight = weight, fontFamily = FontFamily.Monospace)
