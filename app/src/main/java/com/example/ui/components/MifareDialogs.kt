package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.MifareDumpEntity
import com.example.nfc.HexUtils
import com.example.nfc.MifareBlockData
import com.example.nfc.MifareClassicEngine
import com.example.ui.theme.AmberChip
import com.example.ui.theme.MonoSmallStyle

@Composable
fun ImportMctDialog(
    onDismiss: () -> Unit,
    onImport: (title: String, rawText: String, onDone: (Boolean, String) -> Unit) -> Unit,
    onSuccessMessage: (String) -> Unit
) {
    var titleInput by remember { mutableStateOf("") }
    var mctInput by remember { mutableStateOf("") }
    var importErr by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入 MCT 标准 Dump 文本") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    label = { Text("Dump 名称（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = mctInput,
                    onValueChange = {
                        mctInput = it
                        importErr = null
                    },
                    label = { Text("粘贴 +Sector: 0 开头的十六进制文本") },
                    textStyle = MonoSmallStyle,
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                if (importErr != null) {
                    Text(
                        text = importErr!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onImport(titleInput, mctInput) { ok, msg ->
                        if (ok) {
                            onDismiss()
                            onSuccessMessage("已成功导入 MIFARE Dump")
                        } else {
                            importErr = msg
                        }
                    }
                }
            ) {
                Text("导入")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
fun RenameDumpDialog(
    target: MifareDumpEntity,
    onDismiss: () -> Unit,
    onConfirm: (Long, String) -> Unit
) {
    var newName by remember(target.id) { mutableStateOf(target.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名 Dump") },
        text = {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                label = { Text("名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(target.id, newName)
                    onDismiss()
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
fun DeleteDumpDialog(
    target: MifareDumpEntity,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除 MIFARE Dump") },
        text = { Text("确认删除“${target.title}”？此操作不可撤销。") },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(target.id)
                    onDismiss()
                }
            ) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
fun EditMifareBlockDialog(
    dumpId: Long,
    sectorIndex: Int,
    block: MifareBlockData,
    uidByteLength: Int,
    onDismiss: () -> Unit,
    onSave: (Long, Int, Int, String, (Boolean) -> Unit) -> Unit,
    onSuccessMessage: (String) -> Unit
) {
    var hexInput by remember(block) {
        mutableStateOf(
            block.hexData?.replace("-", "0") ?: "00000000000000000000000000000000"
        )
    }
    val cleaned = remember(hexInput) { HexUtils.stripNonHex(hexInput).uppercase() }
    val parsedBytes = remember(cleaned) {
        if (cleaned.length == 32) HexUtils.fromHex(cleaned) else null
    }
    val warningText = when {
        cleaned.length != 32 -> "需正好 32 个十六进制字符（16 字节），当前 ${cleaned.length}/32"
        block.isManufacturerBlock && parsedBytes != null && !MifareClassicEngine.isValidBlock0(parsedBytes, uidByteLength) ->
            "警告：Block 0 厂商块校验不匹配！"
        block.isTrailerBlock && parsedBytes != null && !MifareClassicEngine.isValidAccessBits(parsedBytes) ->
            "警告：第 6~8 字节 Access Bits 校验无效，禁止写入此控制块！"
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("编辑 扇区 $sectorIndex · 块 ${block.blockIndexInSector}")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { hexInput = it },
                    label = { Text("16 字节 HEX (32 位)") },
                    textStyle = MonoSmallStyle,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                if (warningText != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = null,
                            tint = AmberChip,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = warningText,
                            style = MaterialTheme.typography.bodySmall,
                            color = AmberChip
                        )
                    }
                } else if (parsedBytes != null) {
                    Text(
                        text = "ASCII: ${HexUtils.toAsciiSafe(parsedBytes)}",
                        style = MonoSmallStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = cleaned.length == 32,
                onClick = {
                    onSave(dumpId, sectorIndex, block.blockIndexInSector, cleaned) { ok ->
                        if (ok) {
                            onDismiss()
                            onSuccessMessage("已更新块数据")
                        }
                    }
                }
            ) { Text("保存修改") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
