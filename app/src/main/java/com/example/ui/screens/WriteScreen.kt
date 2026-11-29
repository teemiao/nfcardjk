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
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContactPage
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.nfc.NdefWriteType
import com.example.nfc.NfcWriteResult
import com.example.nfc.WifiAuthMode
import com.example.ui.theme.MonoSmallStyle
import com.example.viewmodel.NfcHardwareState
import com.example.viewmodel.WriteUiState

@Composable
fun WriteScreen(
    hardwareState: NfcHardwareState,
    writeState: WriteUiState,
    onUpdateWriteState: ((WriteUiState) -> WriteUiState) -> Unit,
    onArmWrite: () -> Unit,
    onCancelWrite: () -> Unit,
    onDismissResult: () -> Unit,
    onOpenNfcSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (previewByteCount, previewHex) = remember(
        writeState.selectedType,
        writeState.urlInput,
        writeState.textInput,
        writeState.textLang,
        writeState.wifiSsid,
        writeState.wifiPassword,
        writeState.wifiAuthMode,
        writeState.vcardName,
        writeState.vcardPhone,
        writeState.vcardEmail,
        writeState.vcardOrg,
        writeState.appPackageInput
    ) {
        writeState.buildPayloadPreview()
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("write_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.write_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.write_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Write Result Feedback Banner
        writeState.lastResult?.let { result ->
            item {
                val isSuccess = result is NfcWriteResult.Success
                Card(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSuccess) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isSuccess) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = if (isSuccess) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = when (result) {
                                is NfcWriteResult.Success ->
                                    "写入成功！已向标签 ${result.uid} 写入 ${result.bytesWritten} 字节 NDEF 数据。"
                                is NfcWriteResult.Failure -> result.reason
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isSuccess) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            },
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onDismissResult) {
                            Icon(imageVector = Icons.Filled.Close, contentDescription = "关闭提示")
                        }
                    }
                }
            }
        }

        // Active Armed Waiting Card
        if (writeState.isArmed) {
            item {
                Card(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .testTag("write_waiting_card"),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.Nfc,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.write_waiting_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.write_waiting_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = onCancelWrite,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cancel_write_button")
                        ) {
                            Text(text = stringResource(R.string.write_cancel_button))
                        }
                    }
                }
            }
        }

        // Record Type Selector Chips
        item {
            Row(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NdefWriteType.entries.forEach { type ->
                    val icon = when (type) {
                        NdefWriteType.URL -> Icons.Filled.Link
                        NdefWriteType.TEXT -> Icons.Filled.TextFields
                        NdefWriteType.WIFI -> Icons.Filled.Wifi
                        NdefWriteType.VCARD -> Icons.Filled.ContactPage
                        NdefWriteType.APP -> Icons.Filled.Apps
                    }
                    FilterChip(
                        selected = writeState.selectedType == type,
                        onClick = {
                            onUpdateWriteState { it.copy(selectedType = type, isArmed = false) }
                        },
                        label = { Text(type.title) },
                        leadingIcon = {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.testTag("write_type_${type.name.lowercase()}")
                    )
                }
            }
        }

        // Dynamic Form Card
        item {
            Surface(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (writeState.selectedType) {
                        NdefWriteType.URL -> {
                            OutlinedTextField(
                                value = writeState.urlInput,
                                onValueChange = { v -> onUpdateWriteState { it.copy(urlInput = v) } },
                                label = { Text("目标网址 / URI") },
                                placeholder = { Text("https://example.com 或 tel:13800138000") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("write_url_input")
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("https://", "tel:", "mailto:").forEach { prefix ->
                                    FilterChip(
                                        selected = writeState.urlInput.startsWith(prefix),
                                        onClick = {
                                            onUpdateWriteState { it.copy(urlInput = prefix) }
                                        },
                                        label = { Text(prefix) }
                                    )
                                }
                            }
                        }

                        NdefWriteType.TEXT -> {
                            OutlinedTextField(
                                value = writeState.textLang,
                                onValueChange = { v -> onUpdateWriteState { it.copy(textLang = v.take(5)) } },
                                label = { Text("语言代码 (ISO 639)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = writeState.textInput,
                                onValueChange = { v -> onUpdateWriteState { it.copy(textInput = v) } },
                                label = { Text("文本内容 (UTF-8)") },
                                placeholder = { Text("输入要写入 NFC 标签的文字备忘或设备编号…") },
                                minLines = 3,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("write_text_input")
                            )
                        }

                        NdefWriteType.WIFI -> {
                            OutlinedTextField(
                                value = writeState.wifiSsid,
                                onValueChange = { v -> onUpdateWriteState { it.copy(wifiSsid = v) } },
                                label = { Text("Wi-Fi 名称 (SSID)") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("write_wifi_ssid_input")
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                WifiAuthMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = writeState.wifiAuthMode == mode,
                                        onClick = { onUpdateWriteState { it.copy(wifiAuthMode = mode) } },
                                        label = { Text(mode.label) }
                                    )
                                }
                            }
                            if (writeState.wifiAuthMode != WifiAuthMode.OPEN) {
                                OutlinedTextField(
                                    value = writeState.wifiPassword,
                                    onValueChange = { v -> onUpdateWriteState { it.copy(wifiPassword = v) } },
                                    label = { Text("Wi-Fi 密码") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("write_wifi_pwd_input")
                                )
                            }
                        }

                        NdefWriteType.VCARD -> {
                            OutlinedTextField(
                                value = writeState.vcardName,
                                onValueChange = { v -> onUpdateWriteState { it.copy(vcardName = v) } },
                                label = { Text("姓名") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = writeState.vcardPhone,
                                onValueChange = { v -> onUpdateWriteState { it.copy(vcardPhone = v) } },
                                label = { Text("手机号码") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = writeState.vcardEmail,
                                onValueChange = { v -> onUpdateWriteState { it.copy(vcardEmail = v) } },
                                label = { Text("电子邮箱") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = writeState.vcardOrg,
                                onValueChange = { v -> onUpdateWriteState { it.copy(vcardOrg = v) } },
                                label = { Text("公司 / 组织") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        NdefWriteType.APP -> {
                            OutlinedTextField(
                                value = writeState.appPackageInput,
                                onValueChange = { v -> onUpdateWriteState { it.copy(appPackageInput = v) } },
                                label = { Text("Android 应用包名 (AAR)") },
                                placeholder = { Text("例如 com.android.settings") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }

        // Live NDEF Byte & Hex Payload Preview
        item {
            Surface(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.write_payload_preview),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "$previewByteCount Bytes",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (previewHex.isNotEmpty()) previewHex else "填写上方字段后将实时生成标准 NDEF 十六进制报文…",
                        style = MonoSmallStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (previewByteCount > 0) {
                        Spacer(modifier = Modifier.height(8.dp))
                        val tagHint = when {
                            previewByteCount <= 137 -> "适配标签：NTAG213 (144B) / NTAG215 / NTAG216"
                            previewByteCount <= 492 -> "适配标签：NTAG215 (504B) / NTAG216 (888B)"
                            previewByteCount <= 868 -> "适配标签：NTAG216 (888B)"
                            else -> "报文较大，请使用大容量 NDEF 标签或精简内容"
                        }
                        Text(
                            text = tagHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Primary Write CTA
        item {
            Column(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                when (hardwareState) {
                    NfcHardwareState.READY -> {
                        Button(
                            onClick = { if (writeState.isArmed) onCancelWrite() else onArmWrite() },
                            enabled = previewByteCount > 0,
                            colors = if (writeState.isArmed) {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                )
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("arm_write_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Nfc,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (writeState.isArmed) {
                                    stringResource(R.string.write_cancel_button)
                                } else {
                                    stringResource(R.string.write_arm_button)
                                }
                            )
                        }
                    }

                    NfcHardwareState.DISABLED -> {
                        Button(
                            onClick = onOpenNfcSettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                        ) {
                            Text(text = stringResource(R.string.nfc_open_settings))
                        }
                    }

                    NfcHardwareState.UNSUPPORTED -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "当前设备无 NFC 写入硬件，以上 NDEF 报文预览可供开发调试使用。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
