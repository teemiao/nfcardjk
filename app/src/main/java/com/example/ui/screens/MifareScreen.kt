package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.data.MifareDumpEntity
import com.example.nfc.HexUtils
import com.example.nfc.MifareBlockData
import com.example.nfc.MifareClassicEngine
import com.example.nfc.MifareDumpData
import com.example.ui.components.DeleteDumpDialog
import com.example.ui.components.DumpListItem
import com.example.ui.components.EditMifareBlockDialog
import com.example.ui.components.ImportMctDialog
import com.example.ui.components.MifareActiveOperationCard
import com.example.ui.components.MifareWriteSummaryCard
import com.example.ui.components.RenameDumpDialog
import com.example.ui.components.SectorHexCard
import com.example.ui.theme.MonoSmallStyle
import com.example.viewmodel.MifareUiState
import com.example.viewmodel.MifareWorkMode
import com.example.viewmodel.NfcHardwareState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MifareScreen(
    hardwareState: NfcHardwareState,
    mifareState: MifareUiState,
    dumps: List<MifareDumpEntity>,
    onUpdateKeysText: (String) -> Unit,
    onToggleDefaultKeys: (Boolean) -> Unit,
    onToggleFastRead: (Boolean) -> Unit,
    onArmRead: () -> Unit,
    onArmWrite: (Long) -> Unit,
    onCancelOperation: () -> Unit,
    onSelectDump: (Long?) -> Unit,
    onSetWriteBlock0: (Boolean) -> Unit,
    onSetWriteTrailers: (Boolean) -> Unit,
    onImportMct: (String, String, (Boolean, String) -> Unit) -> Unit,
    onRenameDump: (Long, String) -> Unit,
    onUpdateBlockHex: (Long, Int, Int, String, (Boolean) -> Unit) -> Unit,
    onDeleteDump: (Long) -> Unit,
    onDismissStatus: () -> Unit,
    onOpenNfcSettings: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    var showKeyDict by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<MifareDumpEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<MifareDumpEntity?>(null) }
    var editingBlock by remember { mutableStateOf<Triple<Long, Int, MifareBlockData>?>(null) }

    val selectedDumpEntity = remember(dumps, mifareState.selectedDumpId) {
        dumps.firstOrNull { it.id == mifareState.selectedDumpId }
    }

    // 异步解析 MCT Dump，避免 4K 大转储在主线程阻塞组合
    val parsedSelectedDump by produceState<MifareDumpData?>(
        initialValue = null,
        key1 = selectedDumpEntity?.id,
        key2 = selectedDumpEntity?.mctDumpText
    ) {
        val entity = selectedDumpEntity
        value = if (entity == null) {
            null
        } else {
            withContext(Dispatchers.Default) {
                MifareClassicEngine.parseMctText(entity.mctDumpText, entity.sourceUid, entity.cardTypeLabel)
            }
        }
    }

    val selectedUidByteLength = remember(selectedDumpEntity?.sourceUid) {
        selectedDumpEntity?.sourceUid?.let { HexUtils.fromHex(it)?.size } ?: 4
    }

    val totalKeyCount = remember(mifareState.customKeysText, mifareState.includeDefaultKeys) {
        MifareClassicEngine.countEffectiveKeys(
            mifareState.customKeysText,
            mifareState.includeDefaultKeys
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("mifare_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                Text(
                    text = "MIFARE Classic 读写",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "使用已知密钥认证读取全扇区 Dump，支持编辑十六进制块并写入复制到目标芯片",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (mifareState.workMode != MifareWorkMode.IDLE) {
            item {
                MifareActiveOperationCard(
                    workMode = mifareState.workMode,
                    current = mifareState.progressCurrent,
                    total = mifareState.progressTotal,
                    selectedDumpTitle = selectedDumpEntity?.title,
                    onCancel = onCancelOperation,
                    modifier = Modifier.widthIn(max = 600.dp)
                )
            }
        }

        mifareState.statusMessage?.let { msg ->
            item {
                Card(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (mifareState.isStatusError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (mifareState.isStatusError) Icons.Filled.ErrorOutline else Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = if (mifareState.isStatusError) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            }
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (mifareState.isStatusError) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onDismissStatus) {
                            Icon(imageVector = Icons.Filled.Close, contentDescription = "关闭提示")
                        }
                    }
                }
            }
        }

        mifareState.lastWriteSummary?.let { summary ->
            item {
                MifareWriteSummaryCard(
                    summary = summary,
                    onDismiss = onDismissStatus,
                    modifier = Modifier.widthIn(max = 600.dp)
                )
            }
        }

        // Primary Actions
        item {
            Row(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        when (hardwareState) {
                            NfcHardwareState.READY -> onArmRead()
                            NfcHardwareState.DISABLED -> onOpenNfcSettings()
                            NfcHardwareState.UNSUPPORTED -> onShowMessage("当前设备无 NFC 硬件，无法贴卡读取")
                        }
                    },
                    enabled = mifareState.workMode == MifareWorkMode.IDLE,
                    modifier = Modifier
                        .weight(1.3f)
                        .height(50.dp)
                        .testTag("mifare_read_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Nfc,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (hardwareState == NfcHardwareState.DISABLED) "开启 NFC 后读卡" else "读取卡片扇区"
                    )
                }

                FilledTonalButton(
                    onClick = { showImportDialog = true },
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("mifare_import_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.FileUpload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("导入 MCT")
                }
            }
        }

        // Key Dictionary & Fast-Read Collapsible Card
        item {
            Surface(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showKeyDict = !showKeyDict }
                            .testTag("mifare_keys_header"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "密钥字典 (Key A / Key B)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "当前生效 $totalKeyCount 个密钥 · " +
                                        if (mifareState.fastReadKeyAOnly) "快速模式" else "双密钥深度探测",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Icon(
                            imageVector = if (showKeyDict) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = "展开密钥字典"
                        )
                    }

                    AnimatedVisibility(visible = showKeyDict) {
                        Column(modifier = Modifier.padding(top = 12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "包含内置 ${MifareClassicEngine.DEFAULT_STANDARD_KEYS.size} 个出厂标准密钥",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Switch(
                                    checked = mifareState.includeDefaultKeys,
                                    onCheckedChange = onToggleDefaultKeys
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "快速读卡（命中 Key A 跳过冗余 Key B）",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "显著缩短贴卡时间、降低断联率；如需补全独立 Key B 可关闭",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = mifareState.fastReadKeyAOnly,
                                    onCheckedChange = onToggleFastRead,
                                    modifier = Modifier.testTag("mifare_toggle_fast_read")
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = mifareState.customKeysText,
                                onValueChange = onUpdateKeysText,
                                label = { Text("自定义密钥列表（每行 12 位 HEX）") },
                                textStyle = MonoSmallStyle,
                                minLines = 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("mifare_keys_input")
                            )
                        }
                    }
                }
            }
        }

        // Saved Dumps Header
        item {
            Row(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "已保存的 Dump (${dumps.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                if (selectedDumpEntity != null) {
                    TextButton(onClick = { onSelectDump(null) }) {
                        Text("收起详情")
                    }
                }
            }
        }

        if (dumps.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Memory,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "尚未保存 MIFARE 扇区 Dump",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "点击“读取卡片扇区”后将 MIFARE Classic 卡片贴近手机背部，或点击“导入 MCT”粘贴已有 Dump 数据。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(dumps, key = { it.id }) { dump ->
                val isSelected = dump.id == mifareState.selectedDumpId
                DumpListItem(
                    dump = dump,
                    isSelected = isSelected,
                    onSelect = { onSelectDump(if (isSelected) null else dump.id) },
                    onCopyMct = {
                        clipboard.setText(AnnotatedString(dump.mctDumpText))
                        onShowMessage("已复制 MCT 文本到剪贴板")
                    },
                    onRename = { renameTarget = dump },
                    onDelete = { deleteTarget = dump },
                    modifier = Modifier.widthIn(max = 600.dp)
                )
            }
        }

        // Selected Dump Clone Panel & Hex Inspector
        val dumpData = parsedSelectedDump
        if (selectedDumpEntity != null && dumpData != null) {
            item {
                Surface(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "写入复制到目标 NFC 芯片",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "默认仅写入普通数据块，保障目标卡安全；如需完整克隆请按需开启下方高级项。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "写入 0 扇区 0 块 (UID/厂商块)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "仅 CUID / Gen2 可改写 0 块卡有效，写入前自动校验 4B/7B 厂商块",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = mifareState.writeBlock0Cuid,
                                onCheckedChange = onSetWriteBlock0,
                                modifier = Modifier.testTag("mifare_toggle_block0")
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "写入扇区控制块 (Key A / Access Bits / Key B)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "自动校验 Access Bits 补码规则，并跳过含未知密钥 (----) 的控制块",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = mifareState.writeSectorTrailers,
                                onCheckedChange = onSetWriteTrailers,
                                modifier = Modifier.testTag("mifare_toggle_trailers")
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Button(
                            onClick = {
                                when (hardwareState) {
                                    NfcHardwareState.READY -> onArmWrite(selectedDumpEntity.id)
                                    NfcHardwareState.DISABLED -> onOpenNfcSettings()
                                    NfcHardwareState.UNSUPPORTED -> onShowMessage("当前设备无 NFC 硬件，无法贴卡写入")
                                }
                            },
                            enabled = mifareState.workMode == MifareWorkMode.IDLE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("mifare_arm_write_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Nfc,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("准备贴卡写入此 Dump")
                        }
                    }
                }
            }

            item {
                Text(
                    text = "扇区十六进制视图（点击任意块可编辑 16 字节 HEX）",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
                )
            }

            items(dumpData.sectors, key = { "sec_${selectedDumpEntity.id}_${it.sectorIndex}" }) { sector ->
                SectorHexCard(
                    sector = sector,
                    onClickBlock = { block ->
                        editingBlock = Triple(selectedDumpEntity.id, sector.sectorIndex, block)
                    },
                    modifier = Modifier.widthIn(max = 600.dp)
                )
            }
        }
    }

    if (showImportDialog) {
        ImportMctDialog(
            onDismiss = { showImportDialog = false },
            onImport = onImportMct,
            onSuccessMessage = onShowMessage
        )
    }

    renameTarget?.let { target ->
        RenameDumpDialog(
            target = target,
            onDismiss = { renameTarget = null },
            onConfirm = onRenameDump
        )
    }

    deleteTarget?.let { target ->
        DeleteDumpDialog(
            target = target,
            onDismiss = { deleteTarget = null },
            onConfirm = onDeleteDump
        )
    }

    editingBlock?.let { (dumpId, sectorIndex, block) ->
        EditMifareBlockDialog(
            dumpId = dumpId,
            sectorIndex = sectorIndex,
            block = block,
            uidByteLength = selectedUidByteLength,
            onDismiss = { editingBlock = null },
            onSave = onUpdateBlockHex,
            onSuccessMessage = onShowMessage
        )
    }
}
