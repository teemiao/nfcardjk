package com.example.nfc

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object HexUtils {

    private val hexChars = "0123456789ABCDEF".toCharArray()
    private val NON_HEX_REGEX = Regex("[^0-9A-Fa-f]")
    private val SAFE_URI_SCHEMES = setOf("http", "https", "tel", "mailto")

    private val shortDateFormatter = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    }

    fun stripNonHex(input: String): String = NON_HEX_REGEX.replace(input, "")

    fun formatShortTimestamp(timestampMs: Long): String {
        return shortDateFormatter.get()?.format(Date(timestampMs)).orEmpty()
    }

    /**
     * 仅允许打开安全的外部链接协议，防止未知 NFC 标签触发非常规 URI Scheme 跳转。
     */
    fun isSafeExternalUri(uriString: String): Boolean {
        val trimmed = uriString.trim()
        val colonIndex = trimmed.indexOf(':')
        if (colonIndex <= 0) return false
        val scheme = trimmed.substring(0, colonIndex).lowercase(Locale.US)
        if (scheme !in SAFE_URI_SCHEMES) return false
        val remainder = trimmed.substring(colonIndex + 1)
        return when (scheme) {
            "http", "https" -> remainder.startsWith("//") && remainder.length > 2 && !remainder.substring(2).isBlank()
            "tel", "mailto" -> remainder.isNotBlank()
            else -> false
        }
    }

    fun toHex(bytes: ByteArray, separator: String = ""): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder(bytes.size * (2 + separator.length))
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            sb.append(hexChars[v ushr 4])
            sb.append(hexChars[v and 0x0F])
            if (separator.isNotEmpty() && i < bytes.lastIndex) {
                sb.append(separator)
            }
        }
        return sb.toString()
    }

    fun toColonHex(bytes: ByteArray): String = toHex(bytes, ":")

    fun toSpaceHex(bytes: ByteArray): String = toHex(bytes, " ")

    fun fromHex(input: String): ByteArray? {
        val cleaned = stripNonHex(input)
        if (cleaned.isEmpty() || cleaned.length % 2 != 0) return null
        val result = ByteArray(cleaned.length / 2)
        for (i in result.indices) {
            val hi = Character.digit(cleaned[i * 2], 16)
            val lo = Character.digit(cleaned[i * 2 + 1], 16)
            if (hi == -1 || lo == -1) return null
            result[i] = ((hi shl 4) or lo).toByte()
        }
        return result
    }

    fun toUnsignedInt(bytes: ByteArray, offset: Int, length: Int): Long {
        if (offset < 0 || offset + length > bytes.size || length <= 0 || length > 8) return 0L
        var result = 0L
        for (i in 0 until length) {
            result = (result shl 8) or (bytes[offset + i].toLong() and 0xFFL)
        }
        return result
    }

    fun toAsciiSafe(bytes: ByteArray): String {
        val sb = StringBuilder()
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            sb.append(if (c in 0x20..0x7E) c.toChar() else '.')
        }
        return sb.toString()
    }

    fun formatCurrencyYuan(cents: Long): String {
        val negative = cents < 0
        val absCents = kotlin.math.abs(cents)
        val yuan = absCents / 100
        val rem = absCents % 100
        return String.format(Locale.US, "%s¥ %d.%02d", if (negative) "-" else "", yuan, rem)
    }

    fun describeStatusWord(swHex: String): String {
        val upper = swHex.uppercase(Locale.US)
        return when {
            upper == "9000" -> "执行成功 (OK)"
            upper.startsWith("61") -> "有更多响应数据可读 (${upper.substring(2)} 字节)"
            upper.startsWith("6C") -> "期望长度不匹配，需以 Le=${upper.substring(2)} 重发"
            upper == "6283" -> "选定文件已失效"
            upper == "6300" -> "验证失败"
            upper == "6700" -> "长度错误 (Wrong Length)"
            upper == "6982" -> "安全状态不满足 (需密钥认证)"
            upper == "6985" -> "使用条件不满足"
            upper == "6A81" -> "不支持该功能"
            upper == "6A82" -> "未找到文件或应用 (AID 不匹配)"
            upper == "6A83" -> "未找到记录 (记录已读完)"
            upper == "6A86" -> "P1/P2 参数错误"
            upper == "6D00" -> "指令 INS 不支持"
            upper == "6E00" -> "类别 CLA 不支持"
            upper == "6F00" -> "芯片内部异常"
            else -> "状态字 0x$upper"
        }
    }

    data class UidConversionResult(
        val normalizedColonHex: String,
        val reversedColonHex: String,
        val byteLength: Int,
        val bigEndianDec: String,
        val littleEndianDec: String,
        val wiegand26: String?,
        val wiegand34: String?
    )

    fun convertUid(rawHexInput: String): UidConversionResult? {
        val bytes = fromHex(rawHexInput) ?: return null
        if (bytes.isEmpty() || bytes.size > 10) return null

        val reversed = bytes.reversedArray()
        val bigEndian = bytes.fold(java.math.BigInteger.ZERO) { acc, b ->
            acc.shiftLeft(8).or(java.math.BigInteger.valueOf((b.toInt() and 0xFF).toLong()))
        }
        val littleEndian = reversed.fold(java.math.BigInteger.ZERO) { acc, b ->
            acc.shiftLeft(8).or(java.math.BigInteger.valueOf((b.toInt() and 0xFF).toLong()))
        }

        // Standard 4-byte access card Wiegand calculations (facility code + card number)
        val wg26 = if (bytes.size >= 3) {
            val b0 = bytes[bytes.size - 3].toInt() and 0xFF
            val b1 = bytes[bytes.size - 2].toInt() and 0xFF
            val b2 = bytes[bytes.size - 1].toInt() and 0xFF
            val cardNo = (b1 shl 8) or b2
            String.format(Locale.US, "%03d,%05d", b0, cardNo)
        } else null

        val wg34 = if (bytes.size >= 4) {
            val hi = ((bytes[bytes.size - 4].toInt() and 0xFF) shl 8) or
                (bytes[bytes.size - 3].toInt() and 0xFF)
            val lo = ((bytes[bytes.size - 2].toInt() and 0xFF) shl 8) or
                (bytes[bytes.size - 1].toInt() and 0xFF)
            String.format(Locale.US, "%05d,%05d", hi, lo)
        } else null

        return UidConversionResult(
            normalizedColonHex = toColonHex(bytes),
            reversedColonHex = toColonHex(reversed),
            byteLength = bytes.size,
            bigEndianDec = bigEndian.toString().padStart(10, '0'),
            littleEndianDec = littleEndian.toString().padStart(10, '0'),
            wiegand26 = wg26,
            wiegand34 = wg34
        )
    }
}
