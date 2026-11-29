package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CardEntity
import com.example.nfc.HexUtils
import com.example.nfc.Iso7816Parser
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoSmallStyle
import com.example.viewmodel.ApduConsoleState
import com.example.viewmodel.NfcHardwareCapabilities
import com.example.viewmodel.NfcHardwareState

@Composable
fun ToolsScreen(
    hardwareState: NfcHardwareState,
    capabilities: NfcHardwareCapabilities,
    recentCards: List<CardEntity>,
    uidInput: String,
    uidResult: HexUtils.UidConversionResult?,
    apduState: ApduConsoleState,
    onUidInputChange: (String) -> Unit,
    onApduInputChange: (String) -> Unit,
    onAppendApduPreset: (String) -> Unit,
    onArmApdu: () -> Unit,
    onCancelApdu: () -> Unit,
    onClearApduLogs: () -> Unit,
    onOpenNfcSettings: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("tools_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.tools_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "硬件能力诊断、门禁卡号字节序换算与原生 APDU 调试",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 1. Hardware Diagnostics Card
        item {
            ToolSectionCard(
                icon = Icons.Filled.DeveloperBoard,
                title = stringResource(R.string.tools_hardware_title),
                modifier = Modifier.widthIn(max = 600.dp)
            ) {
                CapabilityRow("NFC 控制器芯片", capabilities.hasNfcHardware)
                CapabilityRow("系统 NFC 开关已启用", capabilities.isNfcEnabled)
                CapabilityRow("HCE 主机卡模拟 (ISO-DEP)", capabilities.hasHceSupport)
                CapabilityRow("HCE-F (FeliCa 卡模拟)", capabilities.hasHceFelicaSupport)

                if (hardwareState == NfcHardwareState.DISABLED) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onOpenNfcSettings,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.nfc_open_settings))
                    }
                }
            }
        }

        // 2. Real UID Byte-Order & Access Card Number Converter
        item {
            ToolSectionCard(
                icon = Icons.Filled.SwapHoriz,
                title = stringResource(R.string.tools_uid_converter_title),
                modifier = Modifier.widthIn(max = 600.dp)
            ) {
                OutlinedTextField(
                    value = uidInput,
                    onValueChange = onUidInputChange,
                    label = { Text("输入十六进制 UID (例如 04:A1:2B:3C)") },
                    singleLine = true,
                    textStyle = MonoSmallStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("uid_converter_input")
                )

                if (recentCards.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        recentCards.take(4).forEach { card ->
                            AssistChip(
                                onClick = { onUidInputChange(card.uid) },
                                label = { Text("${card.displayName.take(8)} (${card.uid})") }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (uidResult != null) {
                    ConversionRow(
                        label = "标准大端 HEX (${uidResult.byteLength}B)",
                        value = uidResult.normalizedColonHex,
                        onCopy = {
                            clipboard.setText(AnnotatedString(uidResult.normalizedColonHex))
                            onShowMessage("已复制大端 HEX")
                        }
                    )
                    ConversionRow(
                        label = "字节反转小端 HEX",
                        value = uidResult.reversedColonHex,
                        onCopy = {
                            clipboard.setText(AnnotatedString(uidResult.reversedColonHex))
                            onShowMessage("已复制小端 HEX")
                        }
                    )
                    ConversionRow(
                        label = "正序 10 位十进制卡号",
                        value = uidResult.bigEndianDec,
                        onCopy = {
                            clipboard.setText(AnnotatedString(uidResult.bigEndianDec))
                            onShowMessage("已复制正序十进制卡号")
                        }
                    )
                    ConversionRow(
                        label = "反序 10 位十进制卡号 (门禁常用)",
                        value = uidResult.littleEndianDec,
                        onCopy = {
                            clipboard.setText(AnnotatedString(uidResult.littleEndianDec))
                            onShowMessage("已复制反序十进制卡号")
                        }
                    )
                    uidResult.wiegand26?.let { wg26 ->
                        ConversionRow(
                            label = "韦根 Wiegand 26 (区码,卡号)",
                            value = wg26,
                            onCopy = {
                                clipboard.setText(AnnotatedString(wg26))
                                onShowMessage("已复制 Wiegand 26")
                            }
                        )
                    }
                    uidResult.wiegand34?.let { wg34 ->
                        ConversionRow(
                            label = "韦根 Wiegand 34",
                            value = wg34,
                            onCopy = {
                                clipboard.setText(AnnotatedString(wg34))
                                onShowMessage("已复制 Wiegand 34")
                            }
                        )
                    }
                } else {
                    Text(
                        text = "输入任意 1~10 字节偶数位十六进制 UID，实时换算门禁系统常用的正序/反序十进制卡号与 Wiegand 编码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 3. Real ISO-DEP APDU Command Console
        item {
            ToolSectionCard(
                icon = Icons.Filled.Terminal,
                title = stringResource(R.string.tools_apdu_console_title),
                modifier = Modifier.widthIn(max = 600.dp)
            ) {
                Text(
                    text = "快捷预设指令（点击追加到队列）：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Iso7816Parser.APDU_PRESETS.forEach { preset ->
                        AssistChip(
                            onClick = { onAppendApduPreset(preset.commandHex) },
                            label = { Text(preset.name) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = apduState.commandInput,
                    onValueChange = onApduInputChange,
                    label = { Text("APDU 十六进制队列（每行一条指令）") },
                    textStyle = MonoSmallStyle,
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("apdu_console_input")
                )
                Spacer(modifier = Modifier.height(12.dp))

                if (apduState.isArmed) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "已进入 APDU 贴卡执行模式，请将 ISO-DEP 智能卡贴近背部感应区…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { if (apduState.isArmed) onCancelApdu() else onArmApdu() },
                        enabled = hardwareState == NfcHardwareState.READY && apduState.commandInput.isNotBlank(),
                        colors = if (apduState.isArmed) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("apdu_arm_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Nfc,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (apduState.isArmed) {
                                stringResource(R.string.tools_apdu_cancel)
                            } else {
                                stringResource(R.string.tools_apdu_arm)
                            }
                        )
                    }

                    if (apduState.logs.isNotEmpty()) {
                        OutlinedButton(onClick = onClearApduLogs) {
                            Icon(
                                imageVector = Icons.Filled.DeleteSweep,
                                contentDescription = "清空日志",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                if (apduState.logs.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    apduState.lastCardUid?.let { uid ->
                        Text(
                            text = "执行目标卡片 UID: $uid",
                            style = MonoSmallStyle,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            apduState.logs.forEachIndexed { idx, log ->
                                if (idx > 0) HorizontalDivider()
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = log.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "SW=${log.swHex} · ${HexUtils.describeStatusWord(log.swHex)}",
                                            style = MonoSmallStyle,
                                            color = if (log.isSuccess) EmeraldSignal else CoralAlert
                                        )
                                    }
                                    if (log.commandHex.isNotEmpty()) {
                                        Text(
                                            text = ">> ${log.commandHex}",
                                            style = MonoSmallStyle,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = "<< ${log.responseHex}",
                                        style = MonoSmallStyle,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolSectionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun CapabilityRow(label: String, supported: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (supported) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (supported) EmeraldSignal else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (supported) "支持" else "未支持",
                style = MaterialTheme.typography.labelMedium,
                color = if (supported) EmeraldSignal else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ConversionRow(
    label: String,
    value: String,
    onCopy: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MonoSmallStyle,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        IconButton(onClick = onCopy) {
            Icon(
                imageVector = Icons.Filled.ContentCopy,
                contentDescription = "复制 $label",
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
