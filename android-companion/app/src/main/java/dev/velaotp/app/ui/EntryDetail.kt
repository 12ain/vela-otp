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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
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
import dev.velaotp.app.data.OtpAuthParser
import dev.velaotp.app.model.SyncState
import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.otp.Totp

/**
 * Read-only detail view opened by tapping a list item. Never edits: mutation happens only through
 * the explicit 「编辑」 button (EntryEditorDialog) or the dedicated action buttons below.
 */
@Composable
fun EntryDetailSheet(
    entry: TotpEntry,
    tick: State<Long>,
    onDismiss: () -> Unit,
    onCopy: (TotpEntry, String, Int) -> Unit,
    onEdit: () -> Unit,
    onPush: () -> Unit,
    onSetLocalOnly: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    var deleteArmed by remember(entry.id) { mutableStateOf(false) }
    val nowMs = tick.value
    val code = remember(entry.secret, entry.algorithm, entry.digits, entry.period, nowMs / 1000L) {
        Totp.code(entry, nowMs)
    }
    val remaining = Totp.remainingSeconds(entry.period, nowMs)
    val expiring = Totp.isExpiring(entry.period, nowMs)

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
                    .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.issuer,
                            style = body(19, VelaPalette.TextHi, weight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(3.dp))
                        StatusLine(state = entry.syncState)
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
                            text = Totp.group(code),
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 40.sp,
                                lineHeight = 44.sp,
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
                    SheetSecondaryButton("复制", onClick = { onCopy(entry, code, remaining) })
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(thickness = 1.dp, color = VelaPalette.Hair)
                Spacer(Modifier.height(10.dp))
                DetailRow("账号", entry.account.ifEmpty { "（无）" })
                DetailRow("分类", entry.category)
                DetailRow("算法", "${entry.algorithm} · ${entry.digits} 位 · ${entry.period} 秒")

                Spacer(Modifier.height(10.dp))
                Text("同步设置", style = body(13, VelaPalette.TextLo, weight = FontWeight.Medium))
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SyncChoice(
                        label = "同步到手表",
                        active = entry.watch,
                        activeColor = VelaPalette.Mint,
                        modifier = Modifier.weight(1f),
                        onClick = { if (!entry.watch) onSetLocalOnly(false) }
                    )
                    SyncChoice(
                        label = "仅本机",
                        active = !entry.watch,
                        activeColor = VelaPalette.Amber,
                        modifier = Modifier.weight(1f),
                        onClick = { if (entry.watch) onSetLocalOnly(true) }
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (entry.watch) {
                        "「同步到手表」：会出现在「推送全部」里。想只留在手机，点「仅本机」。"
                    } else {
                        "「仅本机」：明确不推送到手表；下次「推送全部」会把它从手表移除。"
                    },
                    style = body(12, VelaPalette.TextLo, lineHeight = 17)
                )

                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    SheetSecondaryButton("编辑", onClick = onEdit)
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onPush,
                        enabled = entry.watch,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VelaPalette.Mint,
                            contentColor = VelaPalette.MintInk,
                            disabledContainerColor = VelaPalette.PanelHi,
                            disabledContentColor = VelaPalette.TextLo
                        ),
                        modifier = Modifier.height(42.dp)
                    ) {
                        Text(if (entry.watch) "推送此条" else "仅本机不可推送", style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (deleteArmed) "再点一次确认删除" else "删除条目",
                    style = body(13, VelaPalette.Coral, weight = if (deleteArmed) FontWeight.SemiBold else FontWeight.Normal),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { if (deleteArmed) onDelete() else deleteArmed = true }
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun SyncChoice(label: String, active: Boolean, activeColor: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (active) activeColor.copy(alpha = 0.16f) else VelaPalette.Ink,
        border = BorderStroke(1.dp, if (active) activeColor else VelaPalette.Hair),
        modifier = modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (active) {
                Surface(shape = RoundedCornerShape(3.dp), color = activeColor, modifier = Modifier.width(6.dp).height(6.dp)) {}
                Spacer(Modifier.width(6.dp))
            }
            Text(
                label,
                style = body(14, if (active) VelaPalette.TextHi else VelaPalette.TextMid, weight = if (active) FontWeight.SemiBold else FontWeight.Normal),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = body(13, VelaPalette.TextLo), modifier = Modifier.width(52.dp))
        Text(value, style = body(14, VelaPalette.TextHi), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/**
 * Edit form only (opened explicitly from the detail view). Saving keeps id / synced / watch so the
 * derived sync state reacts to the content change automatically.
 */
@Composable
fun EntryEditorDialog(entry: TotpEntry, onDismiss: () -> Unit, onSave: (TotpEntry) -> Unit, isNew: Boolean = false) {
    var issuer by remember(entry.id) { mutableStateOf(entry.issuer) }
    var account by remember(entry.id) { mutableStateOf(entry.account) }
    var category by remember(entry.id) { mutableStateOf(entry.category) }
    var secret by remember(entry.id) { mutableStateOf(entry.secret) }
    var algorithm by remember(entry.id) { mutableStateOf(entry.algorithm) }
    var digits by remember(entry.id) { mutableStateOf(entry.digits) }
    var periodText by remember(entry.id) { mutableStateOf(entry.period.toString()) }
    var error by remember(entry.id) { mutableStateOf("") }

    fun build(): TotpEntry? {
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
        val cleanAccount = OtpAuthParser.clip(account.trim(), 96)
        val base = entry.copy(
            issuer = cleanIssuer,
            account = cleanAccount,
            category = OtpAuthParser.clip(category.trim().ifEmpty { "默认" }, 32),
            secret = cleanSecret,
            algorithm = algorithm,
            digits = digits,
            period = periodValue
        )
        // New entries get the protocol's deterministic id and start as UNHANDLED (watch=true, synced="").
        return if (isNew) {
            base.copy(
                id = OtpAuthParser.computeId(cleanIssuer, cleanAccount, cleanSecret),
                watch = true,
                synced = "",
                pinned = false
            )
        } else {
            base
        }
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
                    .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 16.dp)
            ) {
                Text(if (isNew) "新增条目" else "编辑条目", style = body(18, VelaPalette.TextHi, weight = FontWeight.SemiBold))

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

                if (error.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(error, style = body(13, VelaPalette.Coral, lineHeight = 18))
                }

                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    SheetSecondaryButton("取消", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val updated = build() ?: return@Button
                            onSave(updated)
                        },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp),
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
        SyncState.SYNCED -> "已同步" to VelaPalette.Mint
        SyncState.PENDING -> "待推送" to VelaPalette.Amber
        SyncState.UNHANDLED -> "未处理" to VelaPalette.Sky
        SyncState.LOCAL_ONLY -> "仅本机" to VelaPalette.TextLo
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
