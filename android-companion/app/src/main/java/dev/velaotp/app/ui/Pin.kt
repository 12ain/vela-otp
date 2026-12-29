package dev.velaotp.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    confirmEnabled: Boolean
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
                        shape = RoundedCornerShape(16.dp),
                        color = if (isConfirm) (if (confirmEnabled) VelaPalette.Mint else VelaPalette.PanelHi) else VelaPalette.Panel,
                        border = if (isConfirm) null else BorderStroke(1.dp, VelaPalette.Hair),
                        modifier = Modifier
                            .weight(1f)
                            .height(58.dp)
                            .clip(RoundedCornerShape(16.dp))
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
                                text = label,
                                style = if (isConfirm || isDelete) {
                                    body(16, if (isConfirm) VelaPalette.MintInk else VelaPalette.TextMid, weight = FontWeight.SemiBold)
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

/** Full-screen gate shown before the companion UI when the app lock is enabled. */
@Composable
fun LockScreen(lock: AppLock, onUnlocked: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val pinLen = remember { lock.pinLength() }

    fun submit(value: String) {
        if (lock.verify(value)) {
            onUnlocked()
        } else {
            error = "PIN 不正确，请重试"
            pin = ""
        }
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
            Spacer(Modifier.height(18.dp))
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
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * PIN dialog used by the settings tab: create, change (verify old first) or disable (verify first).
 * Mutates [lock] on success and then calls [onDone]; [onDismiss] leaves the lock untouched.
 */
@Composable
fun PinDialog(mode: PinMode, lock: AppLock, onDismiss: () -> Unit, onDone: () -> Unit) {
    // Steps: verify (only CHANGE/DISABLE) -> new -> confirm (SETUP/CHANGE)
    var step by remember { mutableStateOf(if (mode == PinMode.SETUP) "new" else "verify") }
    var input by remember { mutableStateOf("") }
    var firstPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    val title = when (mode) {
        PinMode.SETUP -> "设置应用 PIN"
        PinMode.CHANGE -> "修改应用 PIN"
        PinMode.DISABLE -> "关闭应用锁"
    }
    val hint = when (step) {
        "verify" -> "输入当前 PIN"
        "new" -> if (mode == PinMode.SETUP) "设置 6–12 位数字 PIN" else "输入新的 6–12 位 PIN"
        else -> "再次输入以确认"
    }
    val dotTotal = when (step) {
        "verify" -> lock.pinLength()
        else -> input.length.coerceAtLeast(6)
    }

    fun submit() {
        when (step) {
            "verify" -> {
                if (lock.verify(input)) {
                    input = ""
                    error = ""
                    step = "new"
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
            else -> {
                if (input != firstPin) {
                    error = "两次输入不一致，请重新输入"
                    input = ""
                    step = "new"
                    return
                }
                lock.setPin(input)
                onDone()
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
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
                Text(hint, style = body(13, VelaPalette.TextMid))
                Spacer(Modifier.height(18.dp))
                PinDots(input.length, dotTotal, error.isNotEmpty())
                Spacer(Modifier.height(10.dp))
                Text(error.ifEmpty { " " }, style = body(13, VelaPalette.Coral), modifier = Modifier.height(20.dp))
                Spacer(Modifier.height(8.dp))
                PinKeypad(
                    onDigit = { ch ->
                        if (input.length < PinCrypto.MAX_LEN) {
                            error = ""
                            input += ch
                            // Auto-submit once the known length is reached (verify step, or the
                            // confirmation step which is always 6–12: wait for 确定 there).
                            if (step == "verify" && input.length == lock.pinLength()) submit()
                        }
                    },
                    onDelete = {
                        if (input.isNotEmpty()) input = input.dropLast(1)
                        error = ""
                    },
                    onConfirm = { if (input.length >= PinCrypto.MIN_LEN) submit() },
                    confirmEnabled = input.length >= PinCrypto.MIN_LEN
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "取消",
                    style = body(14, VelaPalette.TextMid),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}

// Local text helpers mirrored from CompanionScreen.kt keep this file self-contained.
private fun body(size: Int, color: Color, weight: FontWeight = FontWeight.Normal): androidx.compose.ui.text.TextStyle =
    androidx.compose.ui.text.TextStyle(fontSize = size.sp, lineHeight = (size + 6).sp, color = color, fontWeight = weight)

private fun mono(size: Int, color: Color, weight: FontWeight = FontWeight.Normal): androidx.compose.ui.text.TextStyle =
    androidx.compose.ui.text.TextStyle(fontSize = size.sp, lineHeight = (size + 5).sp, color = color, fontWeight = weight, fontFamily = FontFamily.Monospace)
