package com.example.nfc

import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.MifareClassic
import java.io.IOException

data class MifareBlockData(
    val blockIndexInSector: Int,
    val absoluteBlockIndex: Int,
    val hexData: String?, // 32 hex chars (16 bytes), null if unreadable
    val isManufacturerBlock: Boolean,
    val isTrailerBlock: Boolean
)

data class MifareSectorData(
    val sectorIndex: Int,
    val blocks: List<MifareBlockData>,
    val keyAHex: String?,
    val keyBHex: String?,
    val authenticated: Boolean
)

data class MifareDumpData(
    val uid: String,
    val cardTypeLabel: String,
    val sizeBytes: Int,
    val sectorCount: Int,
    val blockCount: Int,
    val sectors: List<MifareSectorData>,
    val authenticatedSectors: Int
)

data class MifareWriteOptions(
    val writeBlock0Cuid: Boolean = false,
    val writeSectorTrailers: Boolean = false
)

data class MifareWriteSectorReport(
    val sectorIndex: Int,
    val blocksWritten: Int,
    val blocksSkipped: Int,
    val error: String? = null
)

data class MifareWriteSummary(
    val targetUid: String,
    val totalBlocksWritten: Int,
    val totalBlocksSkipped: Int,
    val block0Written: Boolean,
    val sectorReports: List<MifareWriteSectorReport>,
    val overallError: String? = null
)

object MifareClassicEngine {

    /**
     * 常用公开/出厂标准 6 字节测试密钥（仅用于已知密钥认证，不涉及加密破解）
     */
    val DEFAULT_STANDARD_KEYS: List<String> = listOf(
        "FFFFFFFFFFFF", // 出厂默认密钥
        "A0A1A2A3A4A5", // MAD 目录密钥
        "D3F7D3F7D3F7", // NFC Forum NDEF 密钥
        "000000000000", // 全零密钥
        "B0B1B2B3B4B5",
        "4D3A99C351DD",
        "1A982C7E459A",
        "AABBCCDDEEFF",
        "714C5C886E97",
        "587EE5F9350F",
        "A0478CC39091",
        "533CB6C723F6",
        "8FD0A4F256E9"
    )

    const val UNKNOWN_BLOCK_HEX = "--------------------------------"
    const val UNKNOWN_KEY_HEX = "------------"

    private fun collectUniqueKeyHexes(customKeysText: String, includeDefaults: Boolean): LinkedHashSet<String> {
        val uniqueHex = LinkedHashSet<String>()
        customKeysText.lineSequence().forEach { rawLine ->
            val cleaned = HexUtils.stripNonHex(
                rawLine.substringBefore("#").substringBefore("//")
            ).uppercase()
            if (cleaned.length == 12) {
                uniqueHex.add(cleaned)
            }
        }
        if (includeDefaults) {
            uniqueHex.addAll(DEFAULT_STANDARD_KEYS)
        }
        return uniqueHex
    }

    fun parseKeyDictionary(customKeysText: String, includeDefaults: Boolean): List<ByteArray> {
        return collectUniqueKeyHexes(customKeysText, includeDefaults)
            .mapNotNull { HexUtils.fromHex(it) }
            .filter { it.size == 6 }
    }

    /**
     * 轻量统计生效的 6 字节密钥总数，避免输入时在 UI 线程频繁分配 ByteArray。
     */
    fun countEffectiveKeys(customKeysText: String, includeDefaults: Boolean): Int {
        return collectUniqueKeyHexes(customKeysText, includeDefaults).size
    }

    fun countValidCustomKeys(customKeysText: String): Int {
        return customKeysText.lineSequence().count { rawLine ->
            val cleaned = HexUtils.stripNonHex(
                rawLine.substringBefore("#").substringBefore("//")
            )
            cleaned.length == 12
        }
    }

    /**
     * 校验 16 字节扇区控制块（Sector Trailer）中的第 6、7、8 字节访问控制位（Access Bits）
     * 是否符合 MIFARE Classic 补码规则，防止非法 Access Bits 永久锁死扇区。
     */
    fun isValidAccessBits(trailer16Bytes: ByteArray): Boolean {
        if (trailer16Bytes.size != 16) return false
        val b6 = trailer16Bytes[6].toInt() and 0xFF
        val b7 = trailer16Bytes[7].toInt() and 0xFF
        val b8 = trailer16Bytes[8].toInt() and 0xFF

        val c1Inv = b6 and 0x0F
        val c2Inv = (b6 ushr 4) and 0x0F
        val c3Inv = b7 and 0x0F
        val c1 = (b7 ushr 4) and 0x0F
        val c2 = b8 and 0x0F
        val c3 = (b8 ushr 4) and 0x0F

        return ((c1 xor c1Inv) == 0x0F) &&
            ((c2 xor c2Inv) == 0x0F) &&
            ((c3 xor c3Inv) == 0x0F)
    }

    /**
     * 校验 Block 0 厂商块合法性：
     * - 4 字节 UID 卡：校验 bytes[0..3] XOR == bytes[4] (BCC)，防止写入错误 BCC 导致卡片无法寻卡。
     * - 7 字节 UID 卡：Block 0 前 7 字节为 UID0..UID6（无内嵌 BCC 字节），校验非全零。
     */
    fun isValidBlock0(block0: ByteArray, uidByteLength: Int = 4): Boolean {
        if (block0.size != 16) return false
        if (uidByteLength == 7) {
            return (0 until 7).any { block0[it].toInt() != 0 }
        }
        val bcc = (block0[0].toInt() xor block0[1].toInt() xor block0[2].toInt() xor block0[3].toInt()) and 0xFF
        return bcc == (block0[4].toInt() and 0xFF)
    }

    private fun promoteKeyToFront(keys: MutableList<ByteArray>, hitKey: ByteArray) {
        val idx = keys.indexOfFirst { it.contentEquals(hitKey) }
        if (idx > 0) {
            keys.removeAt(idx)
            keys.add(0, hitKey)
        }
    }

    fun readAllSectors(
        tag: Tag,
        keys: List<ByteArray>,
        fastReadKeyAOnly: Boolean = true,
        onProgress: (currentSector: Int, totalSectors: Int) -> Unit = { _, _ -> }
    ): Result<MifareDumpData> {
        val mc = MifareClassic.get(tag)
            ?: return Result.failure(
                IllegalStateException("该卡片不是 MIFARE Classic，或当前手机 NFC 芯片不支持 MIFARE Classic 协议")
            )

        val uid = tag.id?.let { HexUtils.toColonHex(it) } ?: "UNKNOWN"
        val sectors = mutableListOf<MifareSectorData>()
        var authCount = 0
        var activeSector = 0
        var totalSectors = 0
        val prioritizedKeys = keys.toMutableList()

        try {
            mc.connect()
            mc.timeout = 3000

            val sectorCount = mc.sectorCount
            totalSectors = sectorCount
            val cardTypeLabel = when (mc.size) {
                MifareClassic.SIZE_MINI -> "MIFARE Classic Mini (320B)"
                MifareClassic.SIZE_1K -> "MIFARE Classic 1K"
                MifareClassic.SIZE_2K -> "MIFARE Classic 2K"
                MifareClassic.SIZE_4K -> "MIFARE Classic 4K"
                else -> "MIFARE Classic (${mc.size}B)"
            }

            for (sector in 0 until sectorCount) {
                activeSector = sector + 1
                onProgress(activeSector, sectorCount)

                if (!mc.isConnected) {
                    throw TagLostException("卡片连接已断开")
                }

                var foundKeyA: ByteArray? = null
                var foundKeyB: ByteArray? = null

                // 先用动态置顶的高命中率密钥列表尝试认证
                val keysSnapshot = prioritizedKeys.toList()
                for (key in keysSnapshot) {
                    if (foundKeyA == null) {
                        try {
                            if (mc.authenticateSectorWithKeyA(sector, key)) {
                                foundKeyA = key
                                promoteKeyToFront(prioritizedKeys, key)
                                if (fastReadKeyAOnly) break
                            }
                        } catch (e: IOException) {
                            if (e is TagLostException || !mc.isConnected) throw e
                            break
                        }
                    }
                    if (foundKeyB == null && (!fastReadKeyAOnly || foundKeyA == null)) {
                        try {
                            if (mc.authenticateSectorWithKeyB(sector, key)) {
                                foundKeyB = key
                                promoteKeyToFront(prioritizedKeys, key)
                                if (fastReadKeyAOnly) break
                            }
                        } catch (e: IOException) {
                            if (e is TagLostException || !mc.isConnected) throw e
                            break
                        }
                    }
                    if (foundKeyA != null && foundKeyB != null) break
                }

                val firstBlock = mc.sectorToBlock(sector)
                val blockCountInSector = mc.getBlockCountInSector(sector)
                val blocks = mutableListOf<MifareBlockData>()

                val isAuth = foundKeyA != null || foundKeyB != null
                if (isAuth) {
                    val ready = try {
                        if (foundKeyA != null) {
                            mc.authenticateSectorWithKeyA(sector, foundKeyA)
                        } else {
                            mc.authenticateSectorWithKeyB(sector, foundKeyB!!)
                        }
                    } catch (e: IOException) {
                        if (e is TagLostException || !mc.isConnected) throw e
                        false
                    }

                    if (ready) {
                        authCount++
                        for (i in 0 until blockCountInSector) {
                            val absBlock = firstBlock + i
                            val isTrailer = i == blockCountInSector - 1
                            val isMfg = sector == 0 && i == 0
                            val rawBytes = try {
                                mc.readBlock(absBlock)
                            } catch (e: IOException) {
                                if (e is TagLostException || !mc.isConnected) throw e
                                null
                            }

                            val hexString = if (rawBytes != null && rawBytes.size == 16) {
                                if (isTrailer) {
                                    // MIFARE 硬件读控制块时 Key A 恒返回全 0；未认证到的未知密钥保留 MCT 标准的 "------------" 占位，避免写入时误覆盖为全 0
                                    val keyAHexPart = foundKeyA?.let { HexUtils.toHex(it) } ?: UNKNOWN_KEY_HEX
                                    val accessHexPart = HexUtils.toHex(rawBytes.copyOfRange(6, 10))
                                    val rawKeyBBytes = rawBytes.copyOfRange(10, 16)
                                    val rawKeyBReadable = rawKeyBBytes.any { it.toInt() != 0 }
                                    val keyBHexPart = when {
                                        foundKeyB != null -> HexUtils.toHex(foundKeyB)
                                        rawKeyBReadable -> {
                                            foundKeyB = rawKeyBBytes
                                            HexUtils.toHex(rawKeyBBytes)
                                        }
                                        else -> UNKNOWN_KEY_HEX
                                    }
                                    keyAHexPart + accessHexPart + keyBHexPart
                                } else {
                                    HexUtils.toHex(rawBytes)
                                }
                            } else {
                                null
                            }

                            blocks.add(
                                MifareBlockData(
                                    blockIndexInSector = i,
                                    absoluteBlockIndex = absBlock,
                                    hexData = hexString,
                                    isManufacturerBlock = isMfg,
                                    isTrailerBlock = isTrailer
                                )
                            )
                        }
                    } else {
                        for (i in 0 until blockCountInSector) {
                            blocks.add(
                                MifareBlockData(
                                    blockIndexInSector = i,
                                    absoluteBlockIndex = firstBlock + i,
                                    hexData = null,
                                    isManufacturerBlock = sector == 0 && i == 0,
                                    isTrailerBlock = i == blockCountInSector - 1
                                )
                            )
                        }
                    }
                } else {
                    for (i in 0 until blockCountInSector) {
                        blocks.add(
                            MifareBlockData(
                                blockIndexInSector = i,
                                absoluteBlockIndex = firstBlock + i,
                                hexData = null,
                                isManufacturerBlock = sector == 0 && i == 0,
                                isTrailerBlock = i == blockCountInSector - 1
                            )
                        )
                    }
                }

                sectors.add(
                    MifareSectorData(
                        sectorIndex = sector,
                        blocks = blocks,
                        keyAHex = foundKeyA?.let { HexUtils.toHex(it) },
                        keyBHex = foundKeyB?.let { HexUtils.toHex(it) },
                        authenticated = isAuth
                    )
                )
            }

            return Result.success(
                MifareDumpData(
                    uid = uid,
                    cardTypeLabel = cardTypeLabel,
                    sizeBytes = mc.size,
                    sectorCount = sectorCount,
                    blockCount = mc.blockCount,
                    sectors = sectors,
                    authenticatedSectors = authCount
                )
            )
        } catch (_: TagLostException) {
            val progressHint = if (totalSectors > 0) "（第 $activeSector/$totalSectors 扇区）" else ""
            return Result.failure(IOException("卡片移开导致读取中断$progressHint，请保持芯片紧贴 NFC 感应区重试"))
        } catch (e: IOException) {
            return Result.failure(IOException("读取中途通信中断，请保持卡片紧贴 NFC 感应区重试：${e.message ?: "I/O 错误"}"))
        } catch (e: Exception) {
            return Result.failure(e)
        } finally {
            try {
                if (mc.isConnected) mc.close()
            } catch (_: IOException) {
            }
        }
    }

    fun writeDumpToTag(
        tag: Tag,
        dump: MifareDumpData,
        targetKeyDictionary: List<ByteArray>,
        options: MifareWriteOptions,
        onProgress: (currentSector: Int, totalSectors: Int) -> Unit = { _, _ -> }
    ): MifareWriteSummary {
        val targetUidBytes = tag.id
        val targetUid = targetUidBytes?.let { HexUtils.toColonHex(it) } ?: "UNKNOWN"
        val targetUidLength = targetUidBytes?.size ?: 4
        val mc = MifareClassic.get(tag)
            ?: return MifareWriteSummary(
                targetUid = targetUid,
                totalBlocksWritten = 0,
                totalBlocksSkipped = 0,
                block0Written = false,
                sectorReports = emptyList(),
                overallError = "目标卡片不支持 MIFARE Classic 写入（请使用 MIFARE Classic 1K/4K 或 CUID 空白卡）"
            )

        val reports = mutableListOf<MifareWriteSectorReport>()
        var totalWritten = 0
        var totalSkipped = 0
        var block0Written = false
        var activeSector = 0
        val prioritizedKeys = targetKeyDictionary.toMutableList()

        try {
            mc.connect()
            mc.timeout = 3500

            val targetSectorCount = mc.sectorCount
            val sectorsToProcess = dump.sectors.filter { it.sectorIndex < targetSectorCount }

            for ((idx, sectorData) in sectorsToProcess.withIndex()) {
                val sector = sectorData.sectorIndex
                activeSector = sector
                onProgress(idx + 1, sectorsToProcess.size)

                if (!mc.isConnected) {
                    throw TagLostException("目标卡连接已断开")
                }

                val candidateKeys = buildList {
                    addAll(prioritizedKeys)
                    sectorData.keyAHex?.let { HexUtils.fromHex(it) }?.takeIf { it.size == 6 }?.let { add(it) }
                    sectorData.keyBHex?.let { HexUtils.fromHex(it) }?.takeIf { it.size == 6 }?.let { add(it) }
                }

                var authed = false
                for (key in candidateKeys) {
                    try {
                        if (mc.authenticateSectorWithKeyA(sector, key) ||
                            mc.authenticateSectorWithKeyB(sector, key)
                        ) {
                            authed = true
                            promoteKeyToFront(prioritizedKeys, key)
                            break
                        }
                    } catch (e: IOException) {
                        if (e is TagLostException || !mc.isConnected) throw e
                    }
                }

                if (!authed) {
                    val skipCount = sectorData.blocks.size
                    totalSkipped += skipCount
                    reports.add(
                        MifareWriteSectorReport(
                            sectorIndex = sector,
                            blocksWritten = 0,
                            blocksSkipped = skipCount,
                            error = "目标卡扇区 $sector 密钥认证失败"
                        )
                    )
                    continue
                }

                val firstBlock = mc.sectorToBlock(sector)
                val targetBlockCount = mc.getBlockCountInSector(sector)
                var sectorWritten = 0
                var sectorSkipped = 0
                var sectorError: String? = null

                for (block in sectorData.blocks) {
                    if (block.blockIndexInSector >= targetBlockCount) continue
                    val hex = block.hexData
                    if (hex == null) {
                        sectorSkipped++
                        continue
                    }

                    // 拦截含未知密钥占位（----）的控制块，防止把未知 Key A/B 误覆盖为全 0
                    if (block.isTrailerBlock && hex.contains('-')) {
                        sectorSkipped++
                        if (options.writeSectorTrailers) {
                            sectorError = "控制块含未知密钥占位 (----)，已保护性跳过防止覆盖原密钥"
                        }
                        continue
                    }

                    val bytes = HexUtils.fromHex(hex)
                    if (bytes == null || bytes.size != 16) {
                        sectorSkipped++
                        continue
                    }

                    val targetAbsBlock = firstBlock + block.blockIndexInSector

                    if (block.isManufacturerBlock) {
                        if (!options.writeBlock0Cuid) {
                            sectorSkipped++
                            continue
                        }
                        if (!isValidBlock0(bytes, targetUidLength)) {
                            sectorSkipped++
                            sectorError = "Block 0 校验不合法，已保护性跳过"
                            continue
                        }
                        try {
                            mc.writeBlock(targetAbsBlock, bytes)
                            sectorWritten++
                            block0Written = true
                        } catch (e: IOException) {
                            if (e is TagLostException || !mc.isConnected) throw e
                            sectorSkipped++
                            sectorError = "Block 0 拒绝写入（普通卡 0 块只读，需 CUID/Gen2 卡）"
                        }
                        continue
                    }

                    if (block.isTrailerBlock) {
                        if (!options.writeSectorTrailers) {
                            sectorSkipped++
                            continue
                        }
                        if (!isValidAccessBits(bytes)) {
                            sectorSkipped++
                            sectorError = "控制块 Access Bits 校验失败，已阻止写入防锁卡"
                            continue
                        }
                        try {
                            mc.writeBlock(targetAbsBlock, bytes)
                            sectorWritten++
                        } catch (e: IOException) {
                            if (e is TagLostException || !mc.isConnected) throw e
                            sectorSkipped++
                            sectorError = "控制块写入被拒绝"
                        }
                        continue
                    }

                    // Normal data block
                    try {
                        mc.writeBlock(targetAbsBlock, bytes)
                        sectorWritten++
                    } catch (e: IOException) {
                        if (e is TagLostException || !mc.isConnected) throw e
                        sectorSkipped++
                        sectorError = "数据块 #${block.blockIndexInSector} 写入失败"
                    }
                }

                totalWritten += sectorWritten
                totalSkipped += sectorSkipped
                reports.add(
                    MifareWriteSectorReport(
                        sectorIndex = sector,
                        blocksWritten = sectorWritten,
                        blocksSkipped = sectorSkipped,
                        error = sectorError
                    )
                )
            }

            return MifareWriteSummary(
                targetUid = targetUid,
                totalBlocksWritten = totalWritten,
                totalBlocksSkipped = totalSkipped,
                block0Written = block0Written,
                sectorReports = reports
            )
        } catch (_: TagLostException) {
            return MifareWriteSummary(
                targetUid = targetUid,
                totalBlocksWritten = totalWritten,
                totalBlocksSkipped = totalSkipped,
                block0Written = block0Written,
                sectorReports = reports,
                overallError = "写入扇区 $activeSector 时卡片移开导致连接断开，已中止剩余扇区写入"
            )
        } catch (e: IOException) {
            return MifareWriteSummary(
                targetUid = targetUid,
                totalBlocksWritten = totalWritten,
                totalBlocksSkipped = totalSkipped,
                block0Written = block0Written,
                sectorReports = reports,
                overallError = "写入过程中卡片移开或连接断开：${e.message ?: "I/O 错误"}"
            )
        } finally {
            try {
                if (mc.isConnected) mc.close()
            } catch (_: IOException) {
            }
        }
    }

    /**
     * 序列化为 MIFARE Classic Tool (MCT) 标准纯文本 Dump 格式
     */
    fun toMctText(dump: MifareDumpData): String {
        return buildString {
            dump.sectors.forEachIndexed { idx, sector ->
                if (idx > 0) appendLine()
                append("+Sector: ").append(sector.sectorIndex)
                sector.blocks.forEach { block ->
                    appendLine()
                    append(block.hexData?.uppercase() ?: UNKNOWN_BLOCK_HEX)
                }
            }
        }
    }

    /**
     * 从标准 MCT 纯文本（`+Sector: N` + 每行 32 位 HEX）解析出 [MifareDumpData]
     */
    fun parseMctText(
        mctText: String,
        sourceUid: String = "IMPORTED",
        cardTypeLabel: String? = null
    ): MifareDumpData? {
        val sectorMap = linkedMapOf<Int, MutableList<String?>>()
        var currentSector = -1

        mctText.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("+Sector:", ignoreCase = true)) {
                currentSector = line.substringAfter(":").trim().toIntOrNull() ?: -1
                if (currentSector >= 0 && !sectorMap.containsKey(currentSector)) {
                    sectorMap[currentSector] = mutableListOf()
                }
            } else if (currentSector >= 0) {
                val cleaned = line.replace(" ", "").uppercase()
                if (cleaned.length == 32) {
                    val allUnknown = cleaned.all { it == '-' || it == '?' }
                    val validHexOrDash = cleaned.all { it in '0'..'9' || it in 'A'..'F' || it == '-' }
                    if (allUnknown) {
                        sectorMap[currentSector]?.add(null)
                    } else if (validHexOrDash) {
                        sectorMap[currentSector]?.add(cleaned)
                    }
                }
            }
        }

        if (sectorMap.isEmpty()) return null

        val sectors = mutableListOf<MifareSectorData>()
        var runningAbsBlock = 0
        var authCount = 0

        sectorMap.toSortedMap().forEach { (sectorIdx, blockHexList) ->
            if (blockHexList.isEmpty()) return@forEach
            val blocks = blockHexList.mapIndexed { idxInSector, hex ->
                val isTrailer = idxInSector == blockHexList.lastIndex
                val isMfg = sectorIdx == 0 && idxInSector == 0
                MifareBlockData(
                    blockIndexInSector = idxInSector,
                    absoluteBlockIndex = runningAbsBlock + idxInSector,
                    hexData = hex,
                    isManufacturerBlock = isMfg,
                    isTrailerBlock = isTrailer
                )
            }
            runningAbsBlock += blockHexList.size

            val hasReadable = blocks.any { it.hexData != null }
            if (hasReadable) authCount++

            val trailerHex = blocks.lastOrNull()?.hexData
            val keyA = trailerHex?.take(12)?.takeIf { !it.contains('-') }
            val keyB = trailerHex?.takeLast(12)?.takeIf { !it.contains('-') }

            sectors.add(
                MifareSectorData(
                    sectorIndex = sectorIdx,
                    blocks = blocks,
                    keyAHex = keyA,
                    keyBHex = keyB,
                    authenticated = hasReadable
                )
            )
        }

        if (sectors.isEmpty()) return null

        val detectedUid = if (sourceUid == "IMPORTED") {
            val block0 = sectors.firstOrNull { it.sectorIndex == 0 }?.blocks?.firstOrNull()?.hexData
            if (block0 != null && block0.length >= 8 && !block0.take(8).contains('-')) {
                HexUtils.fromHex(block0.take(8))?.let { HexUtils.toColonHex(it) } ?: sourceUid
            } else {
                sourceUid
            }
        } else {
            sourceUid
        }

        val totalBlocks = sectors.sumOf { it.blocks.size }
        val sizeBytes = totalBlocks * 16
        val resolvedType = cardTypeLabel ?: when (sizeBytes) {
            320 -> "MIFARE Classic Mini (320B)"
            1024 -> "MIFARE Classic 1K"
            2048 -> "MIFARE Classic 2K"
            4096 -> "MIFARE Classic 4K"
            else -> "MIFARE Classic (${sizeBytes}B)"
        }

        return MifareDumpData(
            uid = detectedUid,
            cardTypeLabel = resolvedType,
            sizeBytes = sizeBytes,
            sectorCount = sectors.size,
            blockCount = totalBlocks,
            sectors = sectors,
            authenticatedSectors = authCount
        )
    }

    /**
     * 修改 Dump 中指定扇区与块的 16 字节 HEX 内容，并返回更新后的 MCT 文本。
     */
    fun updateBlockInMctText(
        mctText: String,
        targetSector: Int,
        targetBlockInSector: Int,
        newHex32: String
    ): String? {
        val normalized = HexUtils.stripNonHex(newHex32).uppercase()
        if (normalized.length != 32) return null
        val parsed = parseMctText(mctText) ?: return null
        val updatedSectors = parsed.sectors.map { sec ->
            if (sec.sectorIndex != targetSector) {
                sec
            } else {
                sec.copy(
                    blocks = sec.blocks.map { blk ->
                        if (blk.blockIndexInSector == targetBlockInSector) {
                            blk.copy(hexData = normalized)
                        } else {
                            blk
                        }
                    }
                )
            }
        }
        return toMctText(parsed.copy(sectors = updatedSectors))
    }
}
