package com.example.nfc

import android.nfc.FormatException
import android.nfc.NdefMessage
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import android.nfc.tech.NfcB
import android.nfc.tech.NfcF
import android.nfc.tech.NfcV
import java.io.IOException
import java.util.Locale

enum class CardCategory(val label: String) {
    TRANSIT("交通卡"),
    NDEF_TAG("NDEF 标签"),
    ACCESS_CHIP("门禁/芯片"),
    SMART_CARD("智能卡")
}

data class ScannedTagResult(
    val uid: String,
    val defaultName: String,
    val category: CardCategory,
    val cardNumber: String?,
    val balanceCents: Long?,
    val issueDate: String?,
    val expiryDate: String?,
    val techList: List<String>,
    val atqaHex: String?,
    val sakHex: String?,
    val chipInfo: String,
    val ndefRecords: List<ParsedNdefRecord>,
    val ndefCapacityInfo: String?,
    val transactions: List<ParsedTransaction>,
    val apduLogs: List<ApduLogEntry>
)

sealed interface NfcWriteResult {
    data class Success(val uid: String, val bytesWritten: Int) : NfcWriteResult
    data class Failure(val reason: String) : NfcWriteResult
}

object NfcTagReader {

    fun readTag(tag: Tag): ScannedTagResult {
        val uidBytes = tag.id ?: ByteArray(0)
        val uid = if (uidBytes.isNotEmpty()) HexUtils.toColonHex(uidBytes) else "UNKNOWN-UID"
        val techList = tag.techList.map { it.substringAfterLast('.') }

        var atqaHex: String? = null
        var sakHex: String? = null
        val chipDetails = mutableListOf<String>()

        // 1. Inspect NfcA (ISO 14443-3A)
        NfcA.get(tag)?.let { nfcA ->
            atqaHex = HexUtils.toSpaceHex(nfcA.atqa)
            sakHex = String.format(Locale.US, "0x%02X", nfcA.sak.toInt() and 0xFF)
            chipDetails.add("ISO 14443-3A · ATQA=$atqaHex · SAK=$sakHex")
            chipDetails.add("最大传输帧: ${nfcA.maxTransceiveLength} Bytes")
        }

        // 2. Inspect NfcB (ISO 14443-3B)
        NfcB.get(tag)?.let { nfcB ->
            val appData = HexUtils.toHex(nfcB.applicationData)
            val proto = HexUtils.toHex(nfcB.protocolInfo)
            chipDetails.add("ISO 14443-3B · AppData=$appData · Proto=$proto")
        }

        // 3. Inspect NfcF (FeliCa / JIS X 6319-4)
        var felicaName: String? = null
        NfcF.get(tag)?.let { nfcF ->
            val sysCode = HexUtils.toHex(nfcF.systemCode)
            val pmm = HexUtils.toHex(nfcF.manufacturer)
            chipDetails.add("FeliCa (NFC-F) · SystemCode=0x$sysCode · PMm=$pmm")
            felicaName = when (sysCode.uppercase(Locale.US)) {
                "0003" -> "Suica / PASMO / ICOCA 交通卡"
                "8008" -> "八达通 (Octopus)"
                "FE00" -> "FeliCa 通用智能卡"
                else -> "FeliCa 卡片 (0x$sysCode)"
            }
        }

        // 4. Inspect NfcV (ISO 15693)
        NfcV.get(tag)?.let { nfcV ->
            chipDetails.add(String.format(Locale.US, "ISO 15693 (NFC-V) · DSF=0x%02X", nfcV.dsfId.toInt() and 0xFF))
        }

        // 5. Inspect MIFARE Classic / Ultralight metadata
        var mifareLabel: String? = null
        MifareClassic.get(tag)?.let { mc ->
            val typeStr = when (mc.type) {
                MifareClassic.TYPE_CLASSIC -> "MIFARE Classic"
                MifareClassic.TYPE_PLUS -> "MIFARE Plus"
                MifareClassic.TYPE_PRO -> "MIFARE Pro"
                else -> "MIFARE 兼容卡"
            }
            mifareLabel = "$typeStr (${mc.size}B)"
            chipDetails.add("$typeStr · ${mc.size} Bytes · ${mc.sectorCount} 扇区 / ${mc.blockCount} 块")
        }

        MifareUltralight.get(tag)?.let { mu ->
            val typeStr = when (mu.type) {
                MifareUltralight.TYPE_ULTRALIGHT -> "MIFARE Ultralight"
                MifareUltralight.TYPE_ULTRALIGHT_C -> "MIFARE Ultralight C"
                else -> "NTAG / Ultralight 标签"
            }
            mifareLabel = typeStr
            chipDetails.add("$typeStr · 最大帧 ${mu.maxTransceiveLength} Bytes")
        }

        // 6. Inspect NDEF records
        var ndefRecords = emptyList<ParsedNdefRecord>()
        var ndefCapacityInfo: String? = null
        Ndef.get(tag)?.let { ndef ->
            try {
                ndef.connect()
                val msg = ndef.ndefMessage ?: ndef.cachedNdefMessage
                ndefRecords = NdefCodec.parseMessage(msg)
                val usedBytes = msg?.toByteArray()?.size ?: 0
                val writableText = if (ndef.isWritable) "可复写" else "只读锁定"
                ndefCapacityInfo = "${ndef.type} · $usedBytes / ${ndef.maxSize} Bytes · $writableText"
                chipDetails.add("NDEF: $ndefCapacityInfo")
            } catch (_: Exception) {
                val cached = ndef.cachedNdefMessage
                if (cached != null) {
                    ndefRecords = NdefCodec.parseMessage(cached)
                }
            } finally {
                try {
                    if (ndef.isConnected) ndef.close()
                } catch (_: IOException) {
                }
            }
        }

        // 7. Probe ISO-DEP (ISO 7816-4 / PBOC / Transit smart cards)
        var isoResult: Iso7816Result? = null
        IsoDep.get(tag)?.let { isoDep ->
            val histBytes = isoDep.historicalBytes ?: isoDep.hiLayerResponse
            if (histBytes != null && histBytes.isNotEmpty()) {
                chipDetails.add("ISO-DEP Historical: ${HexUtils.toSpaceHex(histBytes)}")
            }
            isoResult = Iso7816Parser.readIsoDep(isoDep)
            isoResult?.extraChipInfo?.takeIf { it.isNotBlank() }?.let { extra ->
                chipDetails.add(extra)
            }
        }

        // 8. Determine best category & display name
        val category: CardCategory
        val defaultName: String

        when {
            isoResult?.isEmvPaymentCard == true -> {
                category = CardCategory.SMART_CARD
                defaultName = isoResult!!.cardName
            }
            isoResult?.isTransit == true -> {
                category = CardCategory.TRANSIT
                defaultName = isoResult!!.cardName
            }
            felicaName != null -> {
                category = CardCategory.TRANSIT
                defaultName = felicaName!!
            }
            ndefRecords.isNotEmpty() -> {
                category = CardCategory.NDEF_TAG
                defaultName = mifareLabel ?: "NFC NDEF 标签"
            }
            isoResult != null -> {
                category = CardCategory.SMART_CARD
                defaultName = isoResult!!.cardName
            }
            mifareLabel != null -> {
                category = CardCategory.ACCESS_CHIP
                defaultName = mifareLabel!!
            }
            else -> {
                category = CardCategory.ACCESS_CHIP
                defaultName = "NFC 芯片卡 (${techList.firstOrNull() ?: "Tag"})"
            }
        }

        return ScannedTagResult(
            uid = uid,
            defaultName = defaultName,
            category = category,
            cardNumber = isoResult?.cardNumber,
            balanceCents = isoResult?.balanceCents,
            issueDate = isoResult?.issueDate,
            expiryDate = isoResult?.expiryDate,
            techList = techList,
            atqaHex = atqaHex,
            sakHex = sakHex,
            chipInfo = chipDetails.joinToString("\n").ifBlank { "基础 NFC 标签" },
            ndefRecords = ndefRecords,
            ndefCapacityInfo = ndefCapacityInfo,
            transactions = isoResult?.transactions ?: emptyList(),
            apduLogs = isoResult?.apduLogs ?: emptyList()
        )
    }

    fun writeNdefMessage(tag: Tag, message: NdefMessage): NfcWriteResult {
        val uid = tag.id?.let { HexUtils.toColonHex(it) } ?: "TAG"
        val size = message.toByteArray().size

        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return try {
                ndef.connect()
                if (!ndef.isWritable) {
                    NfcWriteResult.Failure("该标签已被锁定为只读，无法写入数据")
                } else if (ndef.maxSize < size) {
                    NfcWriteResult.Failure("标签容量不足：需 $size 字节，当前仅支持 ${ndef.maxSize} 字节")
                } else {
                    ndef.writeNdefMessage(message)
                    NfcWriteResult.Success(uid, size)
                }
            } catch (e: FormatException) {
                NfcWriteResult.Failure("NDEF 报文格式错误：${e.message}")
            } catch (e: IOException) {
                NfcWriteResult.Failure("写入中断，请保持标签贴近感应区：${e.message ?: "I/O 错误"}")
            } catch (e: Exception) {
                NfcWriteResult.Failure("写入失败：${e.message ?: "未知错误"}")
            } finally {
                try {
                    if (ndef.isConnected) ndef.close()
                } catch (_: IOException) {
                }
            }
        }

        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            return try {
                formatable.connect()
                formatable.format(message)
                NfcWriteResult.Success(uid, size)
            } catch (e: Exception) {
                NfcWriteResult.Failure("格式化并写入失败：${e.message ?: "标签不支持 NDEF"}")
            } finally {
                try {
                    if (formatable.isConnected) formatable.close()
                } catch (_: IOException) {
                }
            }
        }

        return NfcWriteResult.Failure("当前卡片不支持标准 NDEF 写入（请使用 NTAG213/215/216 或 Ultralight 标签）")
    }

    fun executeCustomApdus(tag: Tag, hexCommands: List<String>): Pair<String, List<ApduLogEntry>> {
        val uid = tag.id?.let { HexUtils.toColonHex(it) } ?: "UNKNOWN"
        val isoDep = IsoDep.get(tag)
            ?: return uid to listOf(
                ApduLogEntry(
                    label = "协议不匹配",
                    commandHex = "",
                    responseHex = "当前卡片不支持 ISO-DEP (ISO 7816-4) APDU 指令集",
                    swHex = "N/A",
                    isSuccess = false
                )
            )
        return uid to Iso7816Parser.executeCustomCommands(isoDep, hexCommands)
    }
}
