package com.example.nfc

import java.util.Locale

data class BerTlvNode(
    val tagHex: String,
    val value: ByteArray,
    val children: List<BerTlvNode> = emptyList()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BerTlvNode) return false
        return tagHex == other.tagHex &&
            value.contentEquals(other.value) &&
            children == other.children
    }

    override fun hashCode(): Int {
        var result = tagHex.hashCode()
        result = 31 * result + value.contentHashCode()
        result = 31 * result + children.hashCode()
        return result
    }
}

/**
 * 通用 EMV / PBOC BER-TLV 与 DOL 编解码及敏感字段日志脱敏工具。
 */
object BerTlvCodec {

    // 需要从 APDU 调试日志中遮蔽的敏感标签：
    // 5A(PAN), 57(二磁道), 9F6B(Mastercard PayPass Track 2), 56(Track 1),
    // 9F1F/9F20(磁道自定义数据), 5F20(持卡人姓名)
    private val SENSITIVE_REDACT_TAGS = setOf(
        "5A",
        "57",
        "9F6B",
        "56",
        "9F1F",
        "9F20",
        "5F20"
    )

    fun parseBerTlv(bytes: ByteArray): List<BerTlvNode> = parseBerTlvRange(bytes, 0, bytes.size)

    private fun parseBerTlvRange(bytes: ByteArray, start: Int, end: Int): List<BerTlvNode> {
        val result = mutableListOf<BerTlvNode>()
        var idx = start
        while (idx < end) {
            val b = bytes[idx].toInt() and 0xFF
            if (b == 0x00 || b == 0xFF) {
                idx++
                continue
            }
            val parsedTag = readTag(bytes, idx, end) ?: break
            val (tagHex, isConstructed, nextAfterTag) = parsedTag
            val parsedLen = readLength(bytes, nextAfterTag, end) ?: break
            val (length, valueStart) = parsedLen
            val valueEnd = valueStart + length
            if (valueEnd > end) break

            val value = bytes.copyOfRange(valueStart, valueEnd)
            val children = if (isConstructed && length > 0) {
                parseBerTlvRange(bytes, valueStart, valueEnd)
            } else {
                emptyList()
            }
            result.add(BerTlvNode(tagHex, value, children))
            idx = valueEnd
        }
        return result
    }

    fun findFirstTagValue(nodes: List<BerTlvNode>, targetTagHex: String): ByteArray? {
        val target = targetTagHex.uppercase(Locale.US)
        for (node in nodes) {
            if (node.tagHex == target) return node.value
            if (node.children.isNotEmpty()) {
                findFirstTagValue(node.children, target)?.let { return it }
            }
        }
        return null
    }

    fun findAllTagValues(nodes: List<BerTlvNode>, targetTagHex: String): List<ByteArray> {
        val target = targetTagHex.uppercase(Locale.US)
        val matches = mutableListOf<ByteArray>()
        for (node in nodes) {
            if (node.tagHex == target) matches.add(node.value)
            if (node.children.isNotEmpty()) {
                matches.addAll(findAllTagValues(node.children, target))
            }
        }
        return matches
    }

    fun parseDol(dolBytes: ByteArray): List<Pair<String, Int>> {
        val entries = mutableListOf<Pair<String, Int>>()
        var idx = 0
        while (idx < dolBytes.size) {
            val parsedTag = readTag(dolBytes, idx, dolBytes.size) ?: break
            val (tagHex, _, nextAfterTag) = parsedTag
            val parsedLen = readLength(dolBytes, nextAfterTag, dolBytes.size) ?: break
            val (len, nextIdx) = parsedLen
            entries.add(tagHex to len)
            idx = nextIdx
        }
        return entries
    }

    /**
     * 按 BER-TLV 规范编码长度字段（支持短格式 <= 0x7F 及长格式 0x81 / 0x82）。
     */
    fun encodeBerLength(length: Int): ByteArray {
        require(length in 0..0xFFFF) { "BER length out of range: $length" }
        return when {
            length <= 0x7F -> byteArrayOf(length.toByte())
            length <= 0xFF -> byteArrayOf(0x81.toByte(), length.toByte())
            else -> byteArrayOf(
                0x82.toByte(),
                ((length ushr 8) and 0xFF).toByte(),
                (length and 0xFF).toByte()
            )
        }
    }

    /**
     * 将 APDU 响应体中的敏感 TLV 字段（5A PAN / 57 二磁道 / 9F6B / 56 / 5F20 持卡人姓名等）
     * 遮蔽为 ** 后再输出十六进制日志。
     */
    fun formatRedactedApduResponseHex(bodyBytes: ByteArray): String {
        if (bodyBytes.isEmpty()) return "(无数据体)"
        val maskedPositions = BooleanArray(bodyBytes.size)
        markSensitiveRanges(bodyBytes, 0, bodyBytes.size, maskedPositions)

        val sb = StringBuilder(bodyBytes.size * 3)
        for (i in bodyBytes.indices) {
            if (i > 0) sb.append(' ')
            if (maskedPositions[i]) {
                sb.append("**")
            } else {
                sb.append(String.format(Locale.US, "%02X", bodyBytes[i].toInt() and 0xFF))
            }
        }
        return sb.toString()
    }

    private fun markSensitiveRanges(
        data: ByteArray,
        start: Int,
        end: Int,
        maskedPositions: BooleanArray
    ) {
        var idx = start
        while (idx < end) {
            val b = data[idx].toInt() and 0xFF
            if (b == 0x00 || b == 0xFF) {
                idx++
                continue
            }
            val parsedTag = readTag(data, idx, end) ?: break
            val (tagHex, isConstructed, nextAfterTag) = parsedTag
            val parsedLen = readLength(data, nextAfterTag, end) ?: break
            val (length, valueStart) = parsedLen
            val valueEnd = (valueStart + length).coerceAtMost(end)

            if (tagHex in SENSITIVE_REDACT_TAGS) {
                for (p in valueStart until valueEnd) {
                    maskedPositions[p] = true
                }
            } else if (isConstructed && valueEnd > valueStart) {
                markSensitiveRanges(data, valueStart, valueEnd, maskedPositions)
            }
            idx = valueEnd
        }
    }

    private fun readTag(bytes: ByteArray, start: Int, end: Int): Triple<String, Boolean, Int>? {
        if (start >= end) return null
        val first = bytes[start].toInt() and 0xFF
        val isConstructed = (first and 0x20) != 0
        var idx = start + 1
        if ((first and 0x1F) == 0x1F) {
            while (idx < end) {
                val next = bytes[idx].toInt() and 0xFF
                idx++
                if ((next and 0x80) == 0) break
            }
        }
        val tagHex = HexUtils.toHex(bytes.copyOfRange(start, idx)).uppercase(Locale.US)
        return Triple(tagHex, isConstructed, idx)
    }

    private fun readLength(bytes: ByteArray, start: Int, end: Int): Pair<Int, Int>? {
        if (start >= end) return null
        val first = bytes[start].toInt() and 0xFF
        if (first <= 0x7F) {
            return first to (start + 1)
        }
        val numBytes = first and 0x7F
        if (numBytes == 0 || numBytes > 3 || start + 1 + numBytes > end) return null
        var len = 0
        for (i in 0 until numBytes) {
            len = (len shl 8) or (bytes[start + 1 + i].toInt() and 0xFF)
        }
        return len to (start + 1 + numBytes)
    }
}
