package com.example.viewmodel

import android.app.Application
import android.content.pm.PackageManager
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CardEntity
import com.example.data.CardRepository
import com.example.data.CardTransactionEntity
import com.example.data.MifareDumpEntity
import com.example.data.NfCardDatabase
import com.example.nfc.ApduLogEntry
import com.example.nfc.CardCategory
import com.example.nfc.HexUtils
import com.example.nfc.MifareClassicEngine
import com.example.nfc.MifareWriteOptions
import com.example.nfc.MifareWriteSummary
import com.example.nfc.NdefCodec
import com.example.nfc.NdefWriteType
import com.example.nfc.NfcHardwareCapabilities as CoreNfcHardwareCapabilities
import com.example.nfc.NfcHardwareState as CoreNfcHardwareState
import com.example.nfc.NfcTagReader
import com.example.nfc.NfcWriteResult
import com.example.nfc.WifiAuthMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

typealias NfcHardwareState = CoreNfcHardwareState
typealias NfcHardwareCapabilities = CoreNfcHardwareCapabilities

enum class NfcOperationMode {
    READ,
    WRITE_NDEF,
    APDU_CONSOLE,
    MIFARE_READ_DUMP,
    MIFARE_WRITE_DUMP
}

enum class MifareWorkMode {
    IDLE,
    ARMED_READ,
    READING,
    ARMED_WRITE,
    WRITING
}

data class MifareUiState(
    val customKeysText: String = "# 每行一个 12 位十六进制密钥（6 字节）\nFFFFFFFFFFFF\nA0A1A2A3A4A5\nD3F7D3F7D3F7",
    val includeDefaultKeys: Boolean = true,
    val fastReadKeyAOnly: Boolean = true,
    val workMode: MifareWorkMode = MifareWorkMode.IDLE,
    val progressCurrent: Int = 0,
    val progressTotal: Int = 0,
    val selectedDumpId: Long? = null,
    val writeBlock0Cuid: Boolean = false,
    val writeSectorTrailers: Boolean = false,
    val statusMessage: String? = null,
    val isStatusError: Boolean = false,
    val lastWriteSummary: MifareWriteSummary? = null
)

sealed interface ScanUiState {
    data object Idle : ScanUiState
    data object Reading : ScanUiState
    data class Scanned(
        val card: CardEntity,
        val recentTxCount: Int,
        val ndefRecordCount: Int
    ) : ScanUiState
    data class Error(val message: String) : ScanUiState
}

enum class CardFilter(val label: String) {
    ALL("全部"),
    FAVORITE("已收藏"),
    TRANSIT("交通卡"),
    NDEF("NDEF 标签"),
    CHIP("门禁/芯片")
}

data class WriteUiState(
    val selectedType: NdefWriteType = NdefWriteType.URL,
    val urlInput: String = "https://",
    val textInput: String = "",
    val textLang: String = "zh",
    val wifiSsid: String = "",
    val wifiPassword: String = "",
    val wifiAuthMode: WifiAuthMode = WifiAuthMode.WPA2_PSK,
    val vcardName: String = "",
    val vcardPhone: String = "",
    val vcardEmail: String = "",
    val vcardOrg: String = "",
    val appPackageInput: String = "com.android.settings",
    val isArmed: Boolean = false,
    val lastResult: NfcWriteResult? = null
) {
    fun buildMessage(): NdefMessage? = when (selectedType) {
        NdefWriteType.URL -> NdefCodec.buildUrlMessage(urlInput)
        NdefWriteType.TEXT -> NdefCodec.buildTextMessage(textInput, textLang)
        NdefWriteType.WIFI -> NdefCodec.buildWifiMessage(wifiSsid, wifiPassword, wifiAuthMode)
        NdefWriteType.VCARD -> NdefCodec.buildVCardMessage(vcardName, vcardPhone, vcardEmail, vcardOrg)
        NdefWriteType.APP -> NdefCodec.buildAppLaunchMessage(appPackageInput)
    }

    fun buildPayloadPreview(): Pair<Int, String> {
        val bytes = buildMessage()?.toByteArray() ?: return 0 to ""
        return bytes.size to HexUtils.toSpaceHex(bytes)
    }
}

data class ApduConsoleState(
    val commandInput: String = "00A4040008A000000632010105\n805C000204",
    val isArmed: Boolean = false,
    val lastCardUid: String? = null,
    val logs: List<ApduLogEntry> = emptyList()
)

class NfCardViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: CardRepository

    init {
        val db = NfCardDatabase.getInstance(application)
        repository = CardRepository(db.cardDao(), db.mifareDumpDao())
    }

    private val _hardwareState = MutableStateFlow(NfcHardwareState.UNSUPPORTED)
    val hardwareState: StateFlow<NfcHardwareState> = _hardwareState.asStateFlow()

    private val _hardwareCapabilities = MutableStateFlow(NfcHardwareCapabilities())
    val hardwareCapabilities: StateFlow<NfcHardwareCapabilities> = _hardwareCapabilities.asStateFlow()

    private val _operationMode = MutableStateFlow(NfcOperationMode.READ)
    val operationMode: StateFlow<NfcOperationMode> = _operationMode.asStateFlow()

    private val _scanUiState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val scanUiState: StateFlow<ScanUiState> = _scanUiState.asStateFlow()

    private val _writeUiState = MutableStateFlow(WriteUiState())
    val writeUiState: StateFlow<WriteUiState> = _writeUiState.asStateFlow()

    private val _apduConsoleState = MutableStateFlow(ApduConsoleState())
    val apduConsoleState: StateFlow<ApduConsoleState> = _apduConsoleState.asStateFlow()

    private val _mifareUiState = MutableStateFlow(MifareUiState())
    val mifareUiState: StateFlow<MifareUiState> = _mifareUiState.asStateFlow()

    val mifareDumps: StateFlow<List<MifareDumpEntity>> = repository.allMifareDumps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFilter = MutableStateFlow(CardFilter.ALL)
    val selectedFilter: StateFlow<CardFilter> = _selectedFilter.asStateFlow()

    private val isTagBusy = AtomicBoolean(false)

    private val _uidInput = MutableStateFlow("")
    val uidInput: StateFlow<String> = _uidInput.asStateFlow()

    val uidConversionResult: StateFlow<HexUtils.UidConversionResult?> = _uidInput
        .map { HexUtils.convertUid(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val allCards: StateFlow<List<CardEntity>> = repository.allCards
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredCards: StateFlow<List<CardEntity>> = combine(
        repository.allCards,
        _searchQuery,
        _selectedFilter
    ) { cards, query, filter ->
        val trimmed = query.trim().lowercase()
        cards.filter { card ->
            val matchesFilter = when (filter) {
                CardFilter.ALL -> true
                CardFilter.FAVORITE -> card.isFavorite
                CardFilter.TRANSIT -> card.category == CardCategory.TRANSIT
                CardFilter.NDEF -> card.category == CardCategory.NDEF_TAG
                CardFilter.CHIP -> card.category == CardCategory.ACCESS_CHIP || card.category == CardCategory.SMART_CARD
            }
            val matchesQuery = trimmed.isEmpty() ||
                card.displayName.lowercase().contains(trimmed) ||
                card.uid.lowercase().contains(trimmed) ||
                (card.cardNumber?.lowercase()?.contains(trimmed) == true) ||
                card.techListCsv.lowercase().contains(trimmed)
            matchesFilter && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun syncHardwareState(
        state: NfcHardwareState,
        capabilities: NfcHardwareCapabilities
    ) {
        _hardwareState.value = state
        _hardwareCapabilities.value = capabilities
    }

    fun refreshNfcHardwareState() {
        val context = getApplication<Application>()
        val pm = context.packageManager
        val adapter = NfcAdapter.getDefaultAdapter(context)
        val hasNfc = adapter != null || pm.hasSystemFeature(PackageManager.FEATURE_NFC)
        val isEnabled = adapter?.isEnabled == true
        val hasHce = pm.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)
        val hasHceF = pm.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION_NFCF)

        syncHardwareState(
            state = when {
                !hasNfc || adapter == null -> NfcHardwareState.UNSUPPORTED
                !isEnabled -> NfcHardwareState.DISABLED
                else -> NfcHardwareState.READY
            },
            capabilities = NfcHardwareCapabilities(
                hasNfcHardware = hasNfc,
                isNfcEnabled = isEnabled,
                hasHceSupport = hasHce,
                hasHceFelicaSupport = hasHceF
            )
        )
    }

    fun onTagDiscovered(tag: Tag) {
        // 防止贴卡手抖重连或后台回调并发进入，避免多个协程抢占同一 NFC 标签
        if (!isTagBusy.compareAndSet(false, true)) return
        when (_operationMode.value) {
            NfcOperationMode.WRITE_NDEF -> handleWriteTag(tag)
            NfcOperationMode.APDU_CONSOLE -> handleCustomApduTag(tag)
            NfcOperationMode.MIFARE_READ_DUMP -> handleMifareReadDump(tag)
            NfcOperationMode.MIFARE_WRITE_DUMP -> handleMifareWriteDump(tag)
            NfcOperationMode.READ -> handleReadTag(tag)
        }
    }

    private fun handleReadTag(tag: Tag) {
        viewModelScope.launch {
            _scanUiState.value = ScanUiState.Reading
            try {
                val parsed = withContext(Dispatchers.IO) {
                    NfcTagReader.readTag(tag)
                }
                val saved = withContext(Dispatchers.IO) {
                    repository.recordScannedTag(parsed)
                }
                _scanUiState.value = ScanUiState.Scanned(
                    card = saved,
                    recentTxCount = parsed.transactions.size,
                    ndefRecordCount = parsed.ndefRecords.size
                )
            } catch (e: Exception) {
                _scanUiState.value = ScanUiState.Error(
                    e.message ?: "读取卡片时连接中断，请将卡片稳定贴近背部感应区重试"
                )
            } finally {
                isTagBusy.set(false)
            }
        }
    }

    private fun handleWriteTag(tag: Tag) {
        val message = _writeUiState.value.buildMessage()
        if (message == null) {
            _writeUiState.update {
                it.copy(
                    isArmed = false,
                    lastResult = NfcWriteResult.Failure("报文内容为空或格式无效，请检查后重试")
                )
            }
            _operationMode.value = NfcOperationMode.READ
            isTagBusy.set(false)
            return
        }

        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    NfcTagReader.writeNdefMessage(tag, message)
                }
                _writeUiState.update {
                    it.copy(
                        isArmed = false,
                        lastResult = result
                    )
                }
                _operationMode.value = NfcOperationMode.READ
            } finally {
                isTagBusy.set(false)
            }
        }
    }

    private fun handleCustomApduTag(tag: Tag) {
        val commands = _apduConsoleState.value.commandInput
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }

        if (commands.isEmpty()) {
            _apduConsoleState.update { it.copy(isArmed = false) }
            _operationMode.value = NfcOperationMode.READ
            isTagBusy.set(false)
            return
        }

        viewModelScope.launch {
            try {
                val (uid, logs) = withContext(Dispatchers.IO) {
                    NfcTagReader.executeCustomApdus(tag, commands)
                }
                _apduConsoleState.update {
                    it.copy(
                        isArmed = false,
                        lastCardUid = uid,
                        logs = logs
                    )
                }
                _operationMode.value = NfcOperationMode.READ
            } finally {
                isTagBusy.set(false)
            }
        }
    }

    // Write tab actions
    fun updateWriteState(transform: (WriteUiState) -> WriteUiState) {
        _writeUiState.update { transform(it).copy(lastResult = null) }
    }

    fun armNdefWrite() {
        if (_writeUiState.value.buildMessage() == null) {
            _writeUiState.update {
                it.copy(lastResult = NfcWriteResult.Failure("请先填写有效的写入内容"))
            }
            return
        }
        _apduConsoleState.update { it.copy(isArmed = false) }
        _mifareUiState.update { it.copy(workMode = MifareWorkMode.IDLE) }
        _writeUiState.update { it.copy(isArmed = true, lastResult = null) }
        _operationMode.value = NfcOperationMode.WRITE_NDEF
    }

    fun cancelNdefWrite() {
        _writeUiState.update { it.copy(isArmed = false) }
        if (_operationMode.value == NfcOperationMode.WRITE_NDEF) {
            _operationMode.value = NfcOperationMode.READ
        }
    }

    fun dismissWriteResult() {
        _writeUiState.update { it.copy(lastResult = null) }
    }

    // Cards history actions
    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun updateFilter(filter: CardFilter) {
        _selectedFilter.value = filter
    }

    fun observeCardDetail(uid: String): Flow<CardEntity?> = repository.observeCard(uid)

    fun observeCardTransactions(uid: String): Flow<List<CardTransactionEntity>> =
        repository.observeTransactions(uid)

    fun updateCardAliasAndNotes(uid: String, alias: String, notes: String) {
        viewModelScope.launch {
            repository.updateAliasAndNotes(uid, alias, notes)
            val current = _scanUiState.value
            if (current is ScanUiState.Scanned && current.card.uid == uid) {
                _scanUiState.value = current.copy(
                    card = current.card.copy(customAlias = alias.trim(), notes = notes.trim())
                )
            }
        }
    }

    fun toggleFavorite(uid: String, currentFavorite: Boolean) {
        viewModelScope.launch {
            repository.toggleFavorite(uid, currentFavorite)
            val current = _scanUiState.value
            if (current is ScanUiState.Scanned && current.card.uid == uid) {
                _scanUiState.value = current.copy(
                    card = current.card.copy(isFavorite = !currentFavorite)
                )
            }
        }
    }

    fun deleteCard(uid: String) {
        viewModelScope.launch {
            repository.deleteCard(uid)
            val current = _scanUiState.value
            if (current is ScanUiState.Scanned && current.card.uid == uid) {
                _scanUiState.value = ScanUiState.Idle
            }
        }
    }

    // Tools tab actions
    fun updateUidConverterInput(input: String) {
        _uidInput.value = input
    }

    fun updateApduCommandInput(input: String) {
        _apduConsoleState.update { it.copy(commandInput = input) }
    }

    fun appendApduPreset(commandHex: String) {
        _apduConsoleState.update { current ->
            val updated = if (current.commandInput.isBlank()) {
                commandHex
            } else {
                "${current.commandInput.trimEnd()}\n$commandHex"
            }
            current.copy(commandInput = updated)
        }
    }

    fun armApduConsole() {
        _writeUiState.update { it.copy(isArmed = false) }
        _mifareUiState.update { it.copy(workMode = MifareWorkMode.IDLE) }
        _apduConsoleState.update { it.copy(isArmed = true) }
        _operationMode.value = NfcOperationMode.APDU_CONSOLE
    }

    fun cancelApduConsole() {
        _apduConsoleState.update { it.copy(isArmed = false) }
        if (_operationMode.value == NfcOperationMode.APDU_CONSOLE) {
            _operationMode.value = NfcOperationMode.READ
        }
    }

    fun clearApduLogs() {
        _apduConsoleState.update { it.copy(logs = emptyList(), lastCardUid = null) }
    }

    // MIFARE Classic Tool (MCT) actions
    fun updateMifareKeysText(text: String) {
        _mifareUiState.update { it.copy(customKeysText = text) }
    }

    fun toggleMifareDefaultKeys(enabled: Boolean) {
        _mifareUiState.update { it.copy(includeDefaultKeys = enabled) }
    }

    fun toggleMifareFastRead(enabled: Boolean) {
        _mifareUiState.update { it.copy(fastReadKeyAOnly = enabled) }
    }

    fun selectMifareDump(dumpId: Long?) {
        _mifareUiState.update {
            it.copy(selectedDumpId = dumpId, lastWriteSummary = null)
        }
    }

    fun setMifareWriteBlock0(enabled: Boolean) {
        _mifareUiState.update { it.copy(writeBlock0Cuid = enabled) }
    }

    fun setMifareWriteTrailers(enabled: Boolean) {
        _mifareUiState.update { it.copy(writeSectorTrailers = enabled) }
    }

    fun dismissMifareStatus() {
        _mifareUiState.update { it.copy(statusMessage = null, lastWriteSummary = null) }
    }

    fun armMifareRead() {
        val state = _mifareUiState.value
        val keys = MifareClassicEngine.parseKeyDictionary(state.customKeysText, state.includeDefaultKeys)
        if (keys.isEmpty()) {
            _mifareUiState.update {
                it.copy(statusMessage = "请至少启用默认密钥或输入一个有效的 12 位十六进制密钥", isStatusError = true)
            }
            return
        }
        _writeUiState.update { it.copy(isArmed = false) }
        _apduConsoleState.update { it.copy(isArmed = false) }
        _mifareUiState.update {
            it.copy(
                workMode = MifareWorkMode.ARMED_READ,
                progressCurrent = 0,
                progressTotal = 0,
                statusMessage = null,
                lastWriteSummary = null
            )
        }
        _operationMode.value = NfcOperationMode.MIFARE_READ_DUMP
    }

    fun armMifareWrite(dumpId: Long) {
        _writeUiState.update { it.copy(isArmed = false) }
        _apduConsoleState.update { it.copy(isArmed = false) }
        _mifareUiState.update {
            it.copy(
                selectedDumpId = dumpId,
                workMode = MifareWorkMode.ARMED_WRITE,
                progressCurrent = 0,
                progressTotal = 0,
                statusMessage = null,
                lastWriteSummary = null
            )
        }
        _operationMode.value = NfcOperationMode.MIFARE_WRITE_DUMP
    }

    fun cancelMifareOperation() {
        _mifareUiState.update {
            it.copy(workMode = MifareWorkMode.IDLE, progressCurrent = 0, progressTotal = 0)
        }
        if (_operationMode.value == NfcOperationMode.MIFARE_READ_DUMP ||
            _operationMode.value == NfcOperationMode.MIFARE_WRITE_DUMP
        ) {
            _operationMode.value = NfcOperationMode.READ
        }
    }

    fun importMctDumpText(title: String, rawText: String, onDone: (Boolean, String) -> Unit) {
        val parsed = MifareClassicEngine.parseMctText(rawText)
        if (parsed == null) {
            onDone(false, "未识别到有效的 MCT 格式（需包含 +Sector: N 及 32 位十六进制数据块）")
            return
        }
        viewModelScope.launch {
            val savedId = withContext(Dispatchers.IO) {
                repository.saveMifareDump(parsed, title)
            }
            _mifareUiState.update {
                it.copy(
                    selectedDumpId = savedId,
                    statusMessage = "已导入 ${parsed.cardTypeLabel}（共 ${parsed.sectorCount} 个扇区）",
                    isStatusError = false
                )
            }
            onDone(true, "导入成功")
        }
    }

    fun renameMifareDump(dumpId: Long, newTitle: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.renameMifareDump(dumpId, newTitle) }
        }
    }

    fun updateMifareBlockHex(
        dumpId: Long,
        sectorIndex: Int,
        blockIndexInSector: Int,
        newHex32: String,
        onResult: (Boolean) -> Unit
    ) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                repository.updateMifareDumpBlock(dumpId, sectorIndex, blockIndexInSector, newHex32)
            }
            onResult(ok)
        }
    }

    fun deleteMifareDump(dumpId: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.deleteMifareDump(dumpId) }
            if (_mifareUiState.value.selectedDumpId == dumpId) {
                _mifareUiState.update { it.copy(selectedDumpId = null, lastWriteSummary = null) }
            }
        }
    }

    private fun handleMifareReadDump(tag: Tag) {
        val snapshot = _mifareUiState.value
        val keys = MifareClassicEngine.parseKeyDictionary(snapshot.customKeysText, snapshot.includeDefaultKeys)

        viewModelScope.launch {
            try {
                _mifareUiState.update {
                    it.copy(workMode = MifareWorkMode.READING, progressCurrent = 0, progressTotal = 16)
                }
                val result = withContext(Dispatchers.IO) {
                    MifareClassicEngine.readAllSectors(
                        tag = tag,
                        keys = keys,
                        fastReadKeyAOnly = snapshot.fastReadKeyAOnly
                    ) { current, total ->
                        _mifareUiState.update {
                            it.copy(progressCurrent = current, progressTotal = total)
                        }
                    }
                }
                result.fold(
                    onSuccess = { dump ->
                        val savedId = withContext(Dispatchers.IO) {
                            repository.saveMifareDump(dump)
                        }
                        _mifareUiState.update {
                            it.copy(
                                workMode = MifareWorkMode.IDLE,
                                selectedDumpId = savedId,
                                statusMessage = "读取完成：${dump.cardTypeLabel}（UID ${dump.uid}），成功解密 ${dump.authenticatedSectors}/${dump.sectorCount} 个扇区并已保存。",
                                isStatusError = false
                            )
                        }
                    },
                    onFailure = { err ->
                        _mifareUiState.update {
                            it.copy(
                                workMode = MifareWorkMode.IDLE,
                                statusMessage = err.message ?: "读取 MIFARE Classic 失败",
                                isStatusError = true
                            )
                        }
                    }
                )
                _operationMode.value = NfcOperationMode.READ
            } finally {
                isTagBusy.set(false)
            }
        }
    }

    private fun handleMifareWriteDump(tag: Tag) {
        val snapshot = _mifareUiState.value
        val dumpId = snapshot.selectedDumpId
        if (dumpId == null) {
            cancelMifareOperation()
            isTagBusy.set(false)
            return
        }
        val keys = MifareClassicEngine.parseKeyDictionary(snapshot.customKeysText, snapshot.includeDefaultKeys)
        val options = MifareWriteOptions(
            writeBlock0Cuid = snapshot.writeBlock0Cuid,
            writeSectorTrailers = snapshot.writeSectorTrailers
        )

        viewModelScope.launch {
            try {
                _mifareUiState.update {
                    it.copy(workMode = MifareWorkMode.WRITING, progressCurrent = 0, progressTotal = 16)
                }
                val entity = withContext(Dispatchers.IO) { repository.getMifareDumpById(dumpId) }
                val parsedDump = entity?.let {
                    MifareClassicEngine.parseMctText(it.mctDumpText, it.sourceUid, it.cardTypeLabel)
                }
                if (parsedDump == null) {
                    _mifareUiState.update {
                        it.copy(
                            workMode = MifareWorkMode.IDLE,
                            statusMessage = "所选 Dump 数据无法解析，请重新读取",
                            isStatusError = true
                        )
                    }
                    _operationMode.value = NfcOperationMode.READ
                    return@launch
                }

                val summary = withContext(Dispatchers.IO) {
                    MifareClassicEngine.writeDumpToTag(tag, parsedDump, keys, options) { current, total ->
                        _mifareUiState.update {
                            it.copy(progressCurrent = current, progressTotal = total)
                        }
                    }
                }
                _mifareUiState.update {
                    it.copy(
                        workMode = MifareWorkMode.IDLE,
                        lastWriteSummary = summary,
                        statusMessage = summary.overallError,
                        isStatusError = summary.overallError != null
                    )
                }
                _operationMode.value = NfcOperationMode.READ
            } finally {
                isTagBusy.set(false)
            }
        }
    }
}
