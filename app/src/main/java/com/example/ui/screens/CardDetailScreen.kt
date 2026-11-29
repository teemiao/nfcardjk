package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CardEntity
import com.example.data.CardTransactionEntity
import com.example.nfc.HexUtils
import com.example.nfc.NdefCodec
import com.example.ui.components.SmartCardArtwork
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoSmallStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardDetailScreen(
    card: CardEntity?,
    transactions: List<CardTransactionEntity>,
    onBack: () -> Unit,
    onToggleFavorite: (String, Boolean) -> Unit,
    onUpdateAliasAndNotes: (String, String, String) -> Unit,
    onDeleteCard: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    var showEditDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.testTag("card_detail_screen"),
        topBar = {
            TopAppBar(
                title = { Text(card?.displayName ?: stringResource(R.string.detail_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("detail_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.detail_back)
                        )
                    }
                },
                actions = {
                    if (card != null) {
                        IconButton(
                            onClick = { showEditDialog = true },
                            modifier = Modifier.testTag("detail_edit_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = stringResource(R.string.detail_edit_alias)
                            )
                        }
                        IconButton(
                            onClick = { showDeleteDialog = true },
                            modifier = Modifier.testTag("detail_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = stringResource(R.string.detail_delete_card)
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        if (card == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "卡片记录不存在或已被删除",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Scaffold
        }

        val ndefRecords = remember(card.ndefRecordsSerialized) {
            NdefCodec.deserializeRecords(card.ndefRecordsSerialized)
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                SmartCardArtwork(
                    card = card,
                    onToggleFavorite = { onToggleFavorite(card.uid, card.isFavorite) },
                    modifier = Modifier.widthIn(max = 600.dp)
                )
            }

            // Personal Notes if present
            if (card.notes.isNotBlank()) {
                item {
                    DetailSectionCard(
                        title = stringResource(R.string.detail_notes_label),
                        modifier = Modifier.widthIn(max = 600.dp)
                    ) {
                        Text(
                            text = card.notes,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Transit / Smart Card Balance, Card Number & Validity Section
            if (card.balanceCents != null || card.cardNumber != null || card.issueDate != null || card.expiryDate != null) {
                item {
                    DetailSectionCard(
                        title = stringResource(R.string.detail_balance),
                        modifier = Modifier.widthIn(max = 600.dp)
                    ) {
                        if (card.balanceCents != null) {
                            Text(
                                text = HexUtils.formatCurrencyYuan(card.balanceCents),
                                style = MaterialTheme.typography.displaySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                        if (card.cardNumber != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "完整卡号",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f, fill = false)
                                ) {
                                    Text(
                                        text = card.cardNumber,
                                        style = MonoSmallStyle,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(card.cardNumber.replace(" ", "")))
                                            onShowMessage("已复制完整卡号")
                                        },
                                        modifier = Modifier.testTag("detail_copy_card_number_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ContentCopy,
                                            contentDescription = "复制完整卡号",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (card.issueDate != null) {
                            KeyValueRow("启用日期", card.issueDate, isMono = true)
                        }
                        if (card.expiryDate != null) {
                            KeyValueRow("有效截止", card.expiryDate, isMono = true)
                        }
                    }
                }
            }

            // Transaction History
            if (transactions.isNotEmpty()) {
                item {
                    Text(
                        text = "${stringResource(R.string.detail_transactions)} (${transactions.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
                    )
                }
                items(transactions, key = { it.id }) { tx ->
                    Surface(
                        modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (tx.isCredit) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
                                contentDescription = tx.typeLabel,
                                tint = if (tx.isCredit) EmeraldSignal else CoralAlert,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tx.typeLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${tx.timestampText} · 终端 ${tx.terminalId}",
                                    style = MonoSmallStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = (if (tx.isCredit) "+" else "-") + HexUtils.formatCurrencyYuan(tx.amountCents),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (tx.isCredit) EmeraldSignal else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // NDEF Records
            if (ndefRecords.isNotEmpty()) {
                item {
                    DetailSectionCard(
                        title = "${stringResource(R.string.detail_ndef_records)} (${ndefRecords.size})",
                        modifier = Modifier.widthIn(max = 600.dp)
                    ) {
                        card.ndefCapacityInfo?.let { cap ->
                            Text(
                                text = cap,
                                style = MonoSmallStyle,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                        ndefRecords.forEachIndexed { idx, rec ->
                            if (idx > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${rec.typeLabel} · ${rec.byteSize}B",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Row {
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(rec.content))
                                            onShowMessage("已复制 NDEF 内容")
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ContentCopy,
                                            contentDescription = "复制记录",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    if (rec.isUri) {
                                        IconButton(
                                            onClick = {
                                                if (!HexUtils.isSafeExternalUri(rec.content)) {
                                                    onShowMessage("已拦截不安全的链接协议，仅支持打开网页、电话或邮件链接")
                                                    return@IconButton
                                                }
                                                try {
                                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rec.content.trim()))
                                                    context.startActivity(intent)
                                                } catch (_: Exception) {
                                                    onShowMessage("无法打开该链接")
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                                contentDescription = "打开链接",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = rec.content,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Low-Level Chip Specs
            item {
                DetailSectionCard(
                    title = stringResource(R.string.detail_chip_specs),
                    modifier = Modifier.widthIn(max = 600.dp)
                ) {
                    KeyValueRow("UID", card.uid, isMono = true)
                    KeyValueRow("支持技术栈", card.techList.joinToString(", "), isMono = true)
                    card.atqaHex?.let { KeyValueRow("ATQA", it, isMono = true) }
                    card.sakHex?.let { KeyValueRow("SAK", it, isMono = true) }
                    KeyValueRow("累计识别次数", "${card.scanCount} 次", isMono = false)
                    if (card.chipInfo.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = card.chipInfo,
                                style = MonoSmallStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }

            // Raw APDU Log Trace
            if (card.apduLogRaw.isNotBlank()) {
                item {
                    DetailSectionCard(
                        title = stringResource(R.string.detail_apdu_trace),
                        action = {
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(card.apduLogRaw))
                                    onShowMessage("已复制 APDU 原始报文")
                                }
                            ) {
                                Text("复制报文")
                            }
                        },
                        modifier = Modifier.widthIn(max = 600.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = card.apduLogRaw,
                                style = MonoSmallStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }

        if (showEditDialog) {
            var aliasInput by remember(card.customAlias) { mutableStateOf(card.customAlias) }
            var notesInput by remember(card.notes) { mutableStateOf(card.notes) }
            AlertDialog(
                onDismissRequest = { showEditDialog = false },
                title = { Text(stringResource(R.string.detail_edit_alias)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = aliasInput,
                            onValueChange = { aliasInput = it },
                            label = { Text(stringResource(R.string.detail_alias_label)) },
                            placeholder = { Text(card.defaultName) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = notesInput,
                            onValueChange = { notesInput = it },
                            label = { Text(stringResource(R.string.detail_notes_label)) },
                            placeholder = { Text("例如：公司门禁、地铁通勤备用卡…") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onUpdateAliasAndNotes(card.uid, aliasInput, notesInput)
                            showEditDialog = false
                            onShowMessage("已保存卡片备注")
                        }
                    ) {
                        Text(stringResource(R.string.detail_save))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showEditDialog = false }) {
                        Text(stringResource(R.string.detail_cancel))
                    }
                }
            )
        }

        if (showDeleteDialog) {
            AlertDialog(
                onDismissRequest = { showDeleteDialog = false },
                title = { Text(stringResource(R.string.detail_delete_confirm_title)) },
                text = { Text(stringResource(R.string.detail_delete_confirm_msg)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDeleteDialog = false
                            onDeleteCard(card.uid)
                            onBack()
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.detail_confirm),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteDialog = false }) {
                        Text(stringResource(R.string.detail_cancel))
                    }
                }
            )
        }
    }
}

@Composable
private fun DetailSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                action?.invoke()
            }
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun KeyValueRow(label: String, value: String, isMono: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = if (isMono) MonoSmallStyle else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
