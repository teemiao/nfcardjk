package com.example.nfc

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

data class ParsedNdefRecord(
    val typeLabel: String,
    val content: String,
    val rawType: String,
    val byteSize: Int,
    val isUri: Boolean = false
)

enum class NdefWriteType(val title: String) {
    URL("网址链接"),
    TEXT("纯文本"),
    WIFI("Wi-Fi 配网"),
    VCARD("电子名片"),
    APP("启动应用")
}

enum class WifiAuthMode(val label: String, val wscAuthCode: Int, val wscEncCode: Int) {
    WPA2_PSK("WPA2-Personal", 0x0020, 0x0008),
    WPA_WPA2("WPA/WPA2 混合", 0x0022, 0x000C),
    OPEN("开放网络 (无密码)", 0x0001, 0x0001)
}

object NdefCodec {

    private val URI_PREFIXES = arrayOf(
        "",
        "http://www.",
        "https://www.",
        "http://",
        "https://",
        "tel:",
        "mailto:",
        "ftp://anonymous:anonymous@",
        "ftp://ftp.",
        "ftps://",
        "sftp://",
        "smb://",
        "nfs://",
        "ftp://",
        "dav://",
        "news:",
        "telnet://",
        "imap:",
        "rtsp://",
        "urn:",
        "pop:",
        "sip:",
        "sips:",
        "tftp:",
        "btspp://",
        "btl2cap://",
        "btgoep://",
        "tcpobex://",
        "irdaobex://",
        "file://",
        "urn:epc:id:",
        "urn:epc:tag:",
        "urn:epc:pat:",
        "urn:epc:raw:",
        "urn:epc:",
        "urn:nfc:"
    )

    fun parseMessage(message: NdefMessage?): List<ParsedNdefRecord> {
        if (message == null) return emptyList()
        return message.records.map { parseRecord(it) }
    }

    private fun parseRecord(record: NdefRecord): ParsedNdefRecord {
        val payload = record.payload ?: ByteArray(0)
        val typeStr = String(record.type ?: ByteArray(0), StandardCharsets.US_ASCII)
        val byteSize = record.toByteArray().size

        return when (record.tnf) {
            NdefRecord.TNF_WELL_KNOWN -> {
                when {
                    record.type.contentEquals(NdefRecord.RTD_TEXT) -> {
                        val decoded = decodeTextPayload(payload)
                        ParsedNdefRecord("文本 (Text)", decoded, "RTD_TEXT", byteSize)
                    }
                    record.type.contentEquals(NdefRecord.RTD_URI) -> {
                        val uri = decodeUriPayload(payload)
                        ParsedNdefRecord("网址/URI", uri, "RTD_URI", byteSize, isUri = true)
                    }
                    else -> {
                        ParsedNdefRecord(
                            "Well-Known ($typeStr)",
                            HexUtils.toAsciiSafe(payload),
                            typeStr,
                            byteSize
                        )
                    }
                }
            }
            NdefRecord.TNF_MIME_MEDIA -> {
                when (typeStr.lowercase()) {
                    "application/vnd.wfa.wsc" -> {
                        ParsedNdefRecord("Wi-Fi 配网配置", decodeWifiWsc(payload), typeStr, byteSize)
                    }
                    "text/vcard", "text/x-vcard" -> {
                        ParsedNdefRecord(
                            "电子名片 (vCard)",
                            String(payload, StandardCharsets.UTF_8),
                            typeStr,
                            byteSize
                        )
                    }
                    else -> {
                        val content = if (typeStr.startsWith("text/")) {
                            String(payload, StandardCharsets.UTF_8)
                        } else {
                            HexUtils.toSpaceHex(payload)
                        }
                        ParsedNdefRecord("MIME ($typeStr)", content, typeStr, byteSize)
                    }
                }
            }
            NdefRecord.TNF_EXTERNAL_TYPE -> {
                if (typeStr == "android.com:pkg") {
                    ParsedNdefRecord(
                        "Android 应用包名",
                        String(payload, StandardCharsets.UTF_8),
                        typeStr,
                        byteSize
                    )
                } else {
                    ParsedNdefRecord(
                        "外部类型 ($typeStr)",
                        String(payload, StandardCharsets.UTF_8),
                        typeStr,
                        byteSize
                    )
                }
            }
            NdefRecord.TNF_ABSOLUTE_URI -> {
                val uri = String(record.type ?: payload, StandardCharsets.UTF_8)
                ParsedNdefRecord("绝对 URI", uri, "ABSOLUTE_URI", byteSize, isUri = true)
            }
            NdefRecord.TNF_EMPTY -> {
                ParsedNdefRecord("空记录", "(Empty NDEF)", "EMPTY", byteSize)
            }
            else -> {
                ParsedNdefRecord(
                    "未知记录 (TNF=${record.tnf})",
                    HexUtils.toSpaceHex(payload),
                    typeStr.ifEmpty { "UNKNOWN" },
                    byteSize
                )
            }
        }
    }

    private fun decodeTextPayload(payload: ByteArray): String {
        if (payload.isEmpty()) return ""
        val status = payload[0].toInt() and 0xFF
        val isUtf16 = (status and 0x80) != 0
        val langLength = status and 0x3F
        if (1 + langLength > payload.size) return HexUtils.toAsciiSafe(payload)
        val lang = String(payload, 1, langLength, StandardCharsets.US_ASCII)
        val charset: Charset = if (isUtf16) StandardCharsets.UTF_16 else StandardCharsets.UTF_8
        val text = String(payload, 1 + langLength, payload.size - 1 - langLength, charset)
        return if (lang.isNotEmpty()) "[$lang] $text" else text
    }

    private fun decodeUriPayload(payload: ByteArray): String {
        if (payload.isEmpty()) return ""
        val prefixCode = payload[0].toInt() and 0xFF
        val prefix = if (prefixCode in URI_PREFIXES.indices) URI_PREFIXES[prefixCode] else ""
        val body = String(payload, 1, payload.size - 1, StandardCharsets.UTF_8)
        return prefix + body
    }

    private fun decodeWifiWsc(payload: ByteArray): String {
        var ssid = ""
        var key = ""
        var auth = ""
        var i = 0
        while (i + 4 <= payload.size) {
            val tag = ((payload[i].toInt() and 0xFF) shl 8) or (payload[i + 1].toInt() and 0xFF)
            val len = ((payload[i + 2].toInt() and 0xFF) shl 8) or (payload[i + 3].toInt() and 0xFF)
            i += 4
            if (i + len > payload.size) break
            if (tag == 0x100E) {
                // Credential container - descend inside its bytes
                continue
            }
            when (tag) {
                0x1045 -> ssid = String(payload, i, len, StandardCharsets.UTF_8)
                0x1027 -> key = String(payload, i, len, StandardCharsets.UTF_8)
                0x1003 -> if (len == 2) {
                    val code = ((payload[i].toInt() and 0xFF) shl 8) or (payload[i + 1].toInt() and 0xFF)
                    auth = when (code) {
                        0x0001 -> "Open"
                        0x0020 -> "WPA2-PSK"
                        0x0022 -> "WPA/WPA2"
                        else -> "0x%04X".format(code)
                    }
                }
            }
            i += len
        }
        return if (ssid.isNotEmpty()) {
            buildString {
                append("SSID: ").append(ssid)
                if (auth.isNotEmpty()) append("\n加密方式: ").append(auth)
                if (key.isNotEmpty()) append("\n密码: ").append(key)
            }
        } else {
            "WSC 二进制 (${payload.size} 字节)"
        }
    }

    fun buildUrlMessage(url: String): NdefMessage? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val normalized = if (trimmed.contains("://") ||
            trimmed.startsWith("tel:", ignoreCase = true) ||
            trimmed.startsWith("mailto:", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }

        // 拦截仅有协议前缀而缺少域名或号码的空地址（如默认输入的 "https://"）
        val schemeEnd = normalized.indexOf("://")
        if (schemeEnd >= 0) {
            val body = normalized.substring(schemeEnd + 3).trim()
            if (body.isEmpty() || body.any { it.isWhitespace() }) return null
        } else {
            val colonIdx = normalized.indexOf(':')
            if (colonIdx <= 0 || normalized.substring(colonIdx + 1).isBlank()) return null
        }

        return NdefMessage(arrayOf(NdefRecord.createUri(normalized)))
    }

    fun buildTextMessage(text: String, languageCode: String = "zh"): NdefMessage? {
        if (text.isEmpty()) return null
        val langBytes = languageCode.ifBlank { "zh" }.toByteArray(StandardCharsets.US_ASCII)
        val textBytes = text.toByteArray(StandardCharsets.UTF_8)
        val payload = ByteArray(1 + langBytes.size + textBytes.size)
        payload[0] = (langBytes.size and 0x3F).toByte()
        System.arraycopy(langBytes, 0, payload, 1, langBytes.size)
        System.arraycopy(textBytes, 0, payload, 1 + langBytes.size, textBytes.size)
        val record = NdefRecord(
            NdefRecord.TNF_WELL_KNOWN,
            NdefRecord.RTD_TEXT,
            ByteArray(0),
            payload
        )
        return NdefMessage(arrayOf(record))
    }

    fun buildWifiMessage(ssid: String, password: String, authMode: WifiAuthMode): NdefMessage? {
        val trimmedSsid = ssid.trim()
        if (trimmedSsid.isEmpty()) return null

        val credBody = ByteArrayOutputStream()
        fun writeTlv(type: Int, data: ByteArray) {
            credBody.write((type shr 8) and 0xFF)
            credBody.write(type and 0xFF)
            credBody.write((data.size shr 8) and 0xFF)
            credBody.write(data.size and 0xFF)
            credBody.write(data)
        }
        fun writeU16Tlv(type: Int, value: Int) {
            writeTlv(type, byteArrayOf(((value shr 8) and 0xFF).toByte(), (value and 0xFF).toByte()))
        }

        // Network Index = 1
        writeTlv(0x1026, byteArrayOf(0x01))
        // SSID
        writeTlv(0x1045, trimmedSsid.toByteArray(StandardCharsets.UTF_8))
        // Authentication Type
        writeU16Tlv(0x1003, authMode.wscAuthCode)
        // Encryption Type
        writeU16Tlv(0x100F, authMode.wscEncCode)
        // Network Key
        if (authMode != WifiAuthMode.OPEN && password.isNotEmpty()) {
            writeTlv(0x1027, password.toByteArray(StandardCharsets.UTF_8))
        }
        // MAC Address (wildcard)
        writeTlv(0x1020, byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))

        val inner = credBody.toByteArray()
        val outer = ByteArrayOutputStream()
        // Credential container tag 0x100E
        outer.write(0x10)
        outer.write(0x0E)
        outer.write((inner.size shr 8) and 0xFF)
        outer.write(inner.size and 0xFF)
        outer.write(inner)

        val record = NdefRecord.createMime("application/vnd.wfa.wsc", outer.toByteArray())
        return NdefMessage(arrayOf(record))
    }

    fun buildVCardMessage(name: String, phone: String, email: String, org: String): NdefMessage? {
        if (name.isBlank() && phone.isBlank()) return null
        val vcard = buildString {
            appendLine("BEGIN:VCARD")
            appendLine("VERSION:3.0")
            if (name.isNotBlank()) appendLine("FN:${name.trim()}")
            if (org.isNotBlank()) appendLine("ORG:${org.trim()}")
            if (phone.isNotBlank()) appendLine("TEL;TYPE=CELL:${phone.trim()}")
            if (email.isNotBlank()) appendLine("EMAIL:${email.trim()}")
            append("END:VCARD")
        }
        val record = NdefRecord.createMime("text/vcard", vcard.toByteArray(StandardCharsets.UTF_8))
        return NdefMessage(arrayOf(record))
    }

    fun buildAppLaunchMessage(packageName: String): NdefMessage? {
        val trimmed = packageName.trim()
        if (trimmed.isEmpty() || !trimmed.contains(".")) return null
        return NdefMessage(arrayOf(NdefRecord.createApplicationRecord(trimmed)))
    }

    fun serializeRecords(records: List<ParsedNdefRecord>): String {
        if (records.isEmpty()) return ""
        return records.joinToString("\u001E") { r ->
            listOf(
                r.typeLabel.replace("\u001F", " "),
                r.rawType.replace("\u001F", " "),
                r.byteSize.toString(),
                if (r.isUri) "1" else "0",
                r.content.replace("\u001E", "\n").replace("\u001F", " ")
            ).joinToString("\u001F")
        }
    }

    fun deserializeRecords(serialized: String): List<ParsedNdefRecord> {
        if (serialized.isBlank()) return emptyList()
        return serialized.split("\u001E").mapNotNull { chunk ->
            val parts = chunk.split("\u001F")
            if (parts.size >= 5) {
                ParsedNdefRecord(
                    typeLabel = parts[0],
                    rawType = parts[1],
                    byteSize = parts[2].toIntOrNull() ?: 0,
                    isUri = parts[3] == "1",
                    content = parts[4]
                )
            } else null
        }
    }
}
