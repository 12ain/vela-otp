package dev.velaotp.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.text.KeyboardOptions
import dev.velaotp.app.data.OtpAuthParser
import dev.velaotp.app.model.SyncState
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.otp.Totp

/**
 * Per-entry sheet: live code + copy, edit every field, toggle watch sync, push just this entry,
 * delete. Opened by tapping a row in the codes list.
 */
@Composable
fun EntrySheet(
    entry: TotpEntry,
    nowMs: Long,
    onDismiss: () -> Unit,
    onSave: (TotpEntry) -> Unit,
    onDelete: () -> Unit,
    onPushSingle: (TotpEntry) -> Unit,
    onCopy: (TotpEntry, String, Int) -> Unit
) {
    var issuer by remember(entry.id) { mutableStateOf(entry.issuer) }
    var account by remember(entry.id) { mutableStateOf(entry.account) }
    var category by remember(entry.id) { mutableStateOf(entry.category) }
    var secret by remember(entry.id) { mutableStateOf(entry.secret) }
    var algorithm by remember(entry.id) { mutableStateOf(entry.algorithm) }
    var digits by remember(entry.id) { mutableStateOf(entry.digits) }
    var periodText by remember(entry.id) { mutableStateOf(entry.period.toString()) }
    var watch by remember(entry.id) { mutableStateOf(entry.watch) }
    var error by remember(entry.id) { mutableStateOf("") }
    var deleteArmed by remember(entry.id) { mutableStateOf(false) }

    // Preview the code from the current (possibly edited) fields so card and sheet always agree.
    val previewSecret = OtpAuthParser.normalizeSecret(secret)
    val period = periodText.toIntOrNull() ?: entry.period
    val previewCode = remember(previewSecret, algorithm, digits, period, nowMs / 1000L) {
        Totp.code(previewSecret, algorithm, digits, period, nowMs)
    }
    val remaining = Totp.remainingSeconds(period, nowMs)
    val expiring = Totp.isExpiring(period, nowMs)

    fun validateAndBuild(): TotpEntry? {
        val cleanIssuer = OtpAuthParser.clip(issuer.trim().ifEmpty { "未命名" }, 64)
        val cleanSecret = OtpAuthParser.normalizeSecret(secret)
        if (!OtpAuthParser.isValidSecret(cleanSecret)) {
            error = "Secret 不是合法 Base32（16–128 位 A–Z、2–7）"
            return null
        }
        val periodValue = periodText.toIntOrNull()
        if (periodValue == null || periodValue !in 15..120) {
            error = "刷新周期需为 15–120 的整数（秒）"
            return null
        }
        if (algorithm != "SHA1" && algorithm != "SHA256" && algorithm != "SHA512") {
            error = "不支持的算法"
            return null
        }
        if (digits != 6 && digits != 8) {
            error = "验证码位数仅支持 6 或 8"
            return null
        }
        error = ""
        return entry.copy(
            issuer = cleanIssuer,
            account = OtpAuthParser.clip(account.trim(), 96),
            category = OtpAuthParser.clip(category.trim().ifEmpty { "默认" }, 32),
            secret = cleanSecret,
            algorithm = algorithm,
            digits = digits,
            period = periodValue,
            watch = watch
        )
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = VelaPalette.Panel,
            border = BorderStroke(1.dp, VelaPalette.Hair),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).imePadding()
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 18.dp)
            ) {
                // Header: title + sync status + close
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.issuer,
                            style = body(19, VelaPalette.TextHi, weight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(3.dp))
                        StatusLine(state = if (watch) entry.syncState else SyncState.LOCAL_ONLY)
                    }
                    Text(
                        text = "关闭",
                        style = body(14, VelaPalette.TextMid),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = Totp.group(previewCode),
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 38.sp,
                                lineHeight = 42.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp,
                                color = if (expiring) VelaPalette.Coral else VelaPalette.TextHi
                            ),
                            maxLines = 1
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "${remaining} 秒后刷新",
                            style = mono(12, if (expiring) VelaPalette.Coral else VelaPalette.TextLo)
                        )
                    }
                    SheetSecondaryButton("复制", onClick = { onCopy(entry, previewCode, remaining) })
                }

                Spacer(Modifier.height(16.dp))
                HorizontalDivider(thickness = 1.dp, color = VelaPalette.Hair)
                Spacer(Modifier.height(14.dp))

                SheetField("名称", issuer, { issuer = it }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                SheetField("账号", account, { account = it }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetField("分类", category, { category = it }, modifier = Modifier.weight(1f))
                    SheetField("周期（秒）", periodText, { periodText = it.filter { ch -> ch.isDigit() } }, modifier = Modifier.width(110.dp), numeric = true)
                }
                Spacer(Modifier.height(8.dp))
                SheetField("Secret（Base32）", secret, { secret = it }, modifier = Modifier.fillMaxWidth(), mono = true)

                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("算法", style = body(13, VelaPalette.TextLo), modifier = Modifier.width(46.dp))
                    Segmented(listOf("SHA1", "SHA256", "SHA512"), algorithm, { algorithm = it }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("位数", style = body(13, VelaPalette.TextLo), modifier = Modifier.width(46.dp))
                    Segmented(listOf("6", "8"), digits.toString(), { digits = it.toInt() }, Modifier.width(120.dp))
                }

                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("同步到手表", style = body(15, VelaPalette.TextHi, weight = FontWeight.Medium))
                        Spacer(Modifier.height(2.dp))
                        Text("关闭后只保留在手机，不随「推送全部」写入手表", style = body(12, VelaPalette.TextLo, lineHeight = 17))
                    }
                    Switch(
                        checked = watch,
                        onCheckedChange = { watch = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = VelaPalette.MintInk,
                            checkedTrackColor = VelaPalette.Mint,
                            uncheckedThumbColor = VelaPalette.TextMid,
                            uncheckedTrackColor = VelaPalette.PanelHi,
                            uncheckedBorderColor = VelaPalette.Hair
                        )
                    )
                }

                if (error.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(error, style = body(13, VelaPalette.Coral, lineHeight = 18))
                }

                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (deleteArmed) "再点一次确认删除" else "删除条目",
                        style = body(14, VelaPalette.Coral, weight = if (deleteArmed) FontWeight.SemiBold else FontWeight.Normal),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (deleteArmed) onDelete() else deleteArmed = true
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    SheetSecondaryButton("推送此条") {
                        val updated = validateAndBuild() ?: return@SheetSecondaryButton
                        onPushSingle(updated)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val updated = validateAndBuild() ?: return@Button
                            onSave(updated)
                        },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = VelaPalette.Mint, contentColor = VelaPalette.MintInk),
                        modifier = Modifier.height(42.dp)
                    ) {
                        Text("保存", style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }
}

@Composable
fun StatusLine(state: SyncState, modifier: Modifier = Modifier) {
    val (label, color) = when (state) {
        SyncState.SYNCED -> "已同步到手表" to VelaPalette.Mint
        SyncState.PENDING -> "待推送" to VelaPalette.Amber
        SyncState.LOCAL_ONLY -> "仅本机，不推送" to VelaPalette.TextLo
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Surface(shape = RoundedCornerShape(4.dp), color = color, modifier = Modifier.width(6.dp).height(6.dp)) {}
        Spacer(Modifier.width(6.dp))
        Text(label, style = body(12, color, weight = FontWeight.Medium))
    }
}

@Composable
private fun SheetField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    numeric: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, style = body(12, VelaPalette.TextLo)) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        textStyle = TextStyle(
            fontSize = 15.sp,
            color = VelaPalette.TextHi,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            letterSpacing = if (mono) 0.5.sp else 0.sp
        ),
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = VelaPalette.Mint,
            unfocusedBorderColor = VelaPalette.Hair,
            focusedLabelColor = VelaPalette.Mint,
            unfocusedLabelColor = VelaPalette.TextLo,
            cursorColor = VelaPalette.Mint,
            focusedContainerColor = VelaPalette.Ink,
            unfocusedContainerColor = VelaPalette.Ink,
            focusedTextColor = VelaPalette.TextHi,
            unfocusedTextColor = VelaPalette.TextHi
        ),
        modifier = modifier
    )
}

@Composable
private fun Segmented(options: List<String>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = modifier) {
        options.forEach { option ->
            val active = option == selected
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (active) VelaPalette.PanelHi else VelaPalette.Ink,
                border = BorderStroke(1.dp, if (active) VelaPalette.Mint.copy(alpha = 0.6f) else VelaPalette.Hair),
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(option) }
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Text(
                        text = option,
                        style = if (option.length > 2) mono(12, if (active) VelaPalette.TextHi else VelaPalette.TextMid, weight = FontWeight.Medium)
                        else mono(15, if (active) VelaPalette.TextHi else VelaPalette.TextMid, weight = FontWeight.Medium),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetSecondaryButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, VelaPalette.Hair),
        contentPadding = PaddingValues(horizontal = 14.dp),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = VelaPalette.PanelHi, contentColor = VelaPalette.TextHi),
        modifier = Modifier.height(42.dp)
    ) {
        Text(label, style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

private fun body(size: Int, color: Color, weight: FontWeight = FontWeight.Normal, lineHeight: Int = size + 6): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = lineHeight.sp, color = color, fontWeight = weight)

private fun mono(size: Int, color: Color, weight: FontWeight = FontWeight.Normal): TextStyle =
    TextStyle(fontSize = size.sp, lineHeight = (size + 5).sp, color = color, fontWeight = weight, fontFamily = FontFamily.Monospace)
