package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.MifareDumpEntity
import com.example.nfc.HexUtils
import com.example.nfc.MifareBlockData
import com.example.nfc.MifareClassicEngine
import com.example.nfc.MifareSectorData
import com.example.nfc.MifareWriteSummary
import com.example.ui.theme.AmberChip
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanPulse
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoSmallStyle
import com.example.viewmodel.MifareWorkMode

@Composable
fun MifareActiveOperationCard(
    workMode: MifareWorkMode,
    current: Int,
    total: Int,
    selectedDumpTitle: String?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isWrite = workMode == MifareWorkMode.ARMED_WRITE || workMode == MifareWorkMode.WRITING
    val title = when (workMode) {
        MifareWorkMode.ARMED_READ -> "等待贴近 MIFARE Classic 卡片…"
        MifareWorkMode.READING -> "正在读取扇区 ($current / $total)…"
        MifareWorkMode.ARMED_WRITE -> "等待贴近目标芯片以写入“${selectedDumpTitle.orEmpty()}”…"
        MifareWorkMode.WRITING -> "正在写入扇区 ($current / $total)，请勿移开卡片…"
        MifareWorkMode.IDLE -> ""
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isWrite) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            }
        ),
        border = BorderStroke(
            1.5.dp,
            if (isWrite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isWrite) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                }
            )
            Spacer(modifier = Modifier.height(10.dp))
            if (total > 0 && current > 0) {
                LinearProgressIndicator(
                    progress = { (current.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors()
            ) {
                Text("取消当前操作")
            }
        }
    }
}

@Composable
fun MifareWriteSummaryCard(
    summary: MifareWriteSummary,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasOverallErr = summary.overallError != null
    val sectorErrors = remember(summary) { summary.sectorReports.filter { it.error != null } }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = if (hasOverallErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(
            1.dp,
            if (hasOverallErr) CoralAlert else EmeraldSignal
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (hasOverallErr) "写入未完全完成" else "芯片写入完成",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (hasOverallErr) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
                )
                IconButton(onClick = onDismiss) {
                    Icon(imageVector = Icons.Filled.Close, contentDescription = "关闭报告")
                }
            }
            Text(
                text = "目标 UID: ${summary.targetUid} · 成功写入 ${summary.totalBlocksWritten} 块 · 跳过 ${summary.totalBlocksSkipped} 块" +
                    if (summary.block0Written) " · Block 0 已写入" else "",
                style = MaterialTheme.typography.bodySmall,
                color = if (hasOverallErr) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
            )
            if (sectorErrors.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                sectorErrors.take(5).forEach { rep ->
                    Text(
                        text = "• 扇区 ${rep.sectorIndex}: ${rep.error}",
                        style = MonoSmallStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun DumpListItem(
    dump: MifareDumpEntity,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onCopyMct: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val timeText = remember(dump.updatedAt) {
        HexUtils.formatShortTimestamp(dump.updatedAt)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onSelect)
            .testTag("mifare_dump_item_${dump.id}"),
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = dump.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "UID: ${dump.sourceUid} · ${dump.authenticatedSectors}/${dump.sectorCount} 扇区可读",
                    style = MonoSmallStyle,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${dump.cardTypeLabel} · $timeText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            IconButton(onClick = onCopyMct) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = "复制 MCT 文本",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onRename) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = "重命名",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "删除",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun SectorHexCard(
    sector: MifareSectorData,
    onClickBlock: (MifareBlockData) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Sector ${sector.sectorIndex}",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!sector.authenticated) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = "未认证",
                            tint = CoralAlert,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "密钥未知 (已跳过)",
                            style = MaterialTheme.typography.labelSmall,
                            color = CoralAlert
                        )
                    } else {
                        Text(
                            text = "已认证 (${sector.blocks.size} 块)",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldSignal
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(6.dp))

            sector.blocks.forEach { block ->
                val tagLabel = when {
                    block.isManufacturerBlock -> "B0 UID"
                    block.isTrailerBlock -> "TRAIL"
                    else -> "B${block.blockIndexInSector}"
                }
                val accentColor = when {
                    block.isManufacturerBlock -> AmberChip
                    block.isTrailerBlock -> CyanPulse
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val hasPartialUnknown = block.hexData?.contains('-') == true

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onClickBlock(block) }
                        .padding(vertical = 5.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(54.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(accentColor.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tagLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = accentColor
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = block.hexData ?: MifareClassicEngine.UNKNOWN_BLOCK_HEX,
                        style = MonoSmallStyle,
                        color = when {
                            block.hexData == null -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            hasPartialUnknown -> AmberChip
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
