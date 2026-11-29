package com.example.nfc

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Calendar
import java.util.Locale

/**
 * 中国银联 PBOC 3.0、万事网联 / 万事达卡 (Mastercard EMV) 与 Visa (payWave / qVSDC) 非接触芯片卡只读解析器。
 *
 * 隐私与合规保护：
 * - 仅离线读取芯片公开数据（应用类型、卡号、有效期、发卡国家/币种、银联电子现金余额及脱机交易日志），不连接任何银行账户或网络。
 * - APDU 调试日志在记录前自动遮蔽 5A(PAN) / 57(二磁道) / 9F6B / 56 等原始敏感磁道报文。
 */
object EmvCardParser {

    const val PPSE_SELECT_APDU = "00A404000E325041592E5359532E444446303100"
    private const val UNIONPAY_RID = "A000000333"
    private const val MASTERCARD_RID = "A000000004"
    private const val VISA_RID = "A000000003"
    // 中国早期城市交通一卡通 PBOC 电子钱包曾借用 A00000000386980701，避免误识别为 Visa
    private const val PBOC_TRANSIT_PSEUDO_VISA_PREFIX = "A0000000038698"
    private const val MAX_SHORT_APDU_PDOL_BYTES = 250

    private val CONTROL_CHARS_REGEX = Regex("[\\p{Cntrl}]")

    private val KNOWN_UNIONPAY_AIDS = linkedMapOf(
        "A000000333010101" to "中国银联 借记卡 (PBOC)",
        "A000000333010102" to "中国银联 贷记卡 (PBOC)",
        "A000000333010103" to "中国银联 准贷记卡 (PBOC)",
        "A000000333010106" to "中国银联 电子现金 (EC)",
        "A000000333010108" to "中国银联 闪付卡 (QuickPass)"
    )

    private val KNOWN_MASTERCARD_AIDS = linkedMapOf(
        "A0000000041010" to "万事达卡 (Mastercard)",
        "A0000000043060" to "万事达 Maestro 借记卡",
        "A0000000042203" to "万事达借记卡 (Mastercard Debit)",
        "A0000000049999" to "万事达 PayPass"
    )

    private val KNOWN_VISA_AIDS = linkedMapOf(
        "A0000000031010" to "Visa 芯片卡 (Visa)",
        "A0000000032010" to "Visa Electron",
        "A0000000032020" to "Visa V PAY",
        "A0000000033010" to "Visa Interlink",
        "A0000000038010" to "Visa Plus"
    )

    fun isVisaAid(aid: String): Boolean {
        val upper = aid.uppercase(Locale.US)
        return upper.startsWith(VISA_RID) && !upper.startsWith(PBOC_TRANSIT_PSEUDO_VISA_PREFIX)
    }

    fun extractAllAidsFromPpse(ppseResponseWithoutSw: ByteArray): List<String> {
        val nodes = BerTlvCodec.parseBerTlv(ppseResponseWithoutSw)
        return BerTlvCodec.findAllTagValues(nodes, "4F")
            .map { HexUtils.toHex(it).uppercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun extractUnionPayAidsFromPpse(ppseResponseWithoutSw: ByteArray): List<String> {
        return extractAllAidsFromPpse(ppseResponseWithoutSw)
            .filter { it.startsWith(UNIONPAY_RID) }
    }

    fun extractSupportedEmvAidsFromPpse(ppseResponseWithoutSw: ByteArray): List<String> {
        return extractAllAidsFromPpse(ppseResponseWithoutSw)
            .filter { it.startsWith(UNIONPAY_RID) || it.startsWith(MASTERCARD_RID) || isVisaAid(it) }
    }

    fun tryReadEmvCard(
        ppseResp: ByteArray?,
        logs: MutableList<ApduLogEntry>,
        transceive: (label: String, apduHex: String, redactSensitive: Boolean) -> ByteArray?
    ): Iso7816Result? {
        val ppseAids = if (ppseResp != null && isSwOk(ppseResp) && ppseResp.size > 2) {
            extractSupportedEmvAidsFromPpse(ppseResp.copyOfRange(0, ppseResp.size - 2))
        } else {
            emptyList()
        }

        val candidateAids = LinkedHashSet<String>().apply {
            addAll(ppseAids)
            if (isEmpty()) {
                addAll(KNOWN_UNIONPAY_AIDS.keys)
                addAll(KNOWN_MASTERCARD_AIDS.keys)
                addAll(KNOWN_VISA_AIDS.keys)
            }
        }

        var selectedAid: String? = null
        var fciData: ByteArray? = null

        for (aid in candidateAids) {
            val aidBytesLen = aid.length / 2
            val selectCmd = String.format(Locale.US, "00A40400%02X%s00", aidBytesLen, aid)
            val schemeTag = when {
                aid.startsWith(MASTERCARD_RID) -> "万事达/万事网联"
                isVisaAid(aid) -> "Visa"
                else -> "银联"
            }
            val resp = transceive("SELECT ${schemeTag}应用 ($aid)", selectCmd, false)
            if (resp != null && isSwOk(resp) && resp.size > 2) {
                selectedAid = aid
                fciData = resp.copyOfRange(0, resp.size - 2)
                break
            }
        }

        if (selectedAid == null || fciData == null) return null

        val isMastercard = selectedAid.startsWith(MASTERCARD_RID)
        val isVisa = isVisaAid(selectedAid)
        val isUnionPay = selectedAid.startsWith(UNIONPAY_RID)
        val fciNodes = BerTlvCodec.parseBerTlv(fciData)
        val appLabelRaw = BerTlvCodec.findFirstTagValue(fciNodes, "9F12")
            ?: BerTlvCodec.findFirstTagValue(fciNodes, "50")
        val appLabel = appLabelRaw?.let { decodeSafeText(it) }?.takeIf { it.isNotBlank() }

        var cardNumber: String? = null
        var issueDate: String? = null
        var expiryDate: String? = null
        var issuerCountryCode: String? = null
        var appCurrencyCode: String? = null
        var aflBytes: ByteArray? = null

        fun mergeCardInfo(info: ExtractedCardInfo?) {
            if (info == null) return
            if (cardNumber == null) cardNumber = info.cardNumber
            if (issueDate == null) issueDate = info.issueDate
            if (expiryDate == null) expiryDate = info.expiryDate
            if (issuerCountryCode == null) issuerCountryCode = info.issuerCountryCode
            if (appCurrencyCode == null) appCurrencyCode = info.appCurrencyCode
        }

        // 先从 FCI 提取发卡国家/币种等元数据（部分发卡行将 5F28/9F42 置于 FCI 中）
        mergeCardInfo(extractCardInfoFromNodes(fciNodes))

        var ecBalanceCents: Long? = null
        var ecLimitCents: Long? = null
        var ecSingleLimitCents: Long? = null
        var atcCount: Long? = null
        val transactions = mutableListOf<ParsedTransaction>()

        // 一旦选定目标应用，若后续读写中途卡片移开，及时中止剩余 APDU 并保留已解析的卡片元数据
        try {
            // 1. 构建 PDOL 并发送 GPO (80 A8) 获取 AFL 与基础应用数据
            val pdolRaw = BerTlvCodec.findFirstTagValue(fciNodes, "9F38")
            val primaryGpoCmd = buildGpoCommandHex(pdolRaw)
            var gpoResp = transceive("GPO (获取处理选项)", primaryGpoCmd, true)
            // 部分 Visa payWave (qVSDC/MSD) 卡在默认 TTQ 下可能返回 6985，使用兼容 MSD+qVSDC 的 TTQ 重试一次
            if (isVisa && pdolRaw != null && (gpoResp == null || !isSwOk(gpoResp))) {
                val visaRetryCmd = buildGpoCommandHex(
                    pdolRaw,
                    ttqOverride = byteArrayOf(0xB6.toByte(), 0x20, 0xC0.toByte(), 0x00)
                )
                if (visaRetryCmd != primaryGpoCmd) {
                    gpoResp = transceive("GPO (Visa 兼容重试)", visaRetryCmd, true)
                }
            }
            if (gpoResp != null && isSwOk(gpoResp) && gpoResp.size > 2) {
                val gpoBody = gpoResp.copyOfRange(0, gpoResp.size - 2)
                val gpoNodes = BerTlvCodec.parseBerTlv(gpoBody)
                val fmt1 = BerTlvCodec.findFirstTagValue(gpoNodes, "80")
                if (fmt1 != null && fmt1.size > 2) {
                    aflBytes = fmt1.copyOfRange(2, fmt1.size)
                } else {
                    aflBytes = BerTlvCodec.findFirstTagValue(gpoNodes, "94")
                    mergeCardInfo(extractCardInfoFromNodes(gpoNodes))
                }
            }

            // 2. 按 AFL（或默认 SFI 1..2）读取应用记录以提取完整卡号、有效期、发卡国家/币种
            val recordTargets = buildRecordTargets(aflBytes)
            for ((sfi, rec) in recordTargets) {
                if (cardNumber != null && expiryDate != null && issuerCountryCode != null && appCurrencyCode != null) {
                    break
                }
                val p2 = (sfi shl 3) or 0x04
                val cmdHex = String.format(Locale.US, "00B2%02X%02X00", rec, p2)
                val recResp = transceive("READ RECORD (SFI $sfi #$rec)", cmdHex, true)
                if (recResp != null && isSwOk(recResp) && recResp.size > 2) {
                    val recNodes = BerTlvCodec.parseBerTlv(recResp.copyOfRange(0, recResp.size - 2))
                    mergeCardInfo(extractCardInfoFromNodes(recNodes))
                }
            }

            // 3. 查询电子现金（仅银联 PBOC）及应用交易计数器 ATC (9F36)
            if (isUnionPay) {
                ecBalanceCents = queryBcdAmountTag(transceive, "9F79", "GET DATA 电子现金余额 (9F79)")
                ecLimitCents = queryBcdAmountTag(transceive, "9F77", "GET DATA 电子现金上限 (9F77)")
                ecSingleLimitCents = queryBcdAmountTag(transceive, "9F78", "GET DATA 单笔限额 (9F78)")
            }
            atcCount = queryUnsignedIntTag(transceive, "9F36", "GET DATA 交易计数器 ATC (9F36)")

            // 4. 读取芯片脱机交易日志（9F4D 指示 SFI 与最大条数；万事达与 Visa 仅在卡片声明 9F4D 时读取）
            val logEntry = BerTlvCodec.findFirstTagValue(fciNodes, "9F4D")
            if (isUnionPay || logEntry != null) {
                val logSfi = if (logEntry != null && logEntry.isNotEmpty()) logEntry[0].toInt() and 0xFF else 0x0B
                val maxLogRecords = if (logEntry != null && logEntry.size >= 2) {
                    (logEntry[1].toInt() and 0xFF).coerceIn(1, 10)
                } else {
                    10
                }

                val logFormatResp = transceive("GET DATA 日志格式 (9F4F)", "80CA9F4F00", false)
                val logFormatDol = if (logFormatResp != null && isSwOk(logFormatResp) && logFormatResp.size > 2) {
                    val fmtNodes = BerTlvCodec.parseBerTlv(logFormatResp.copyOfRange(0, logFormatResp.size - 2))
                    BerTlvCodec.findFirstTagValue(fmtNodes, "9F4F")
                } else {
                    null
                }

                val logP2 = (logSfi shl 3) or 0x04
                for (rec in 1..maxLogRecords) {
                    val recHex = String.format(Locale.US, "00B2%02X%02X00", rec, logP2)
                    val recResp = transceive("READ EMV LOG #$rec (SFI $logSfi)", recHex, false)
                    if (recResp == null || !isSwOk(recResp) || recResp.size <= 2) break
                    val body = recResp.copyOfRange(0, recResp.size - 2)
                    val parsed = parsePbocLogRecord(rec, body, logFormatDol)
                    if (parsed != null) {
                        transactions.add(parsed)
                    }
                }
            }
        } catch (_: IOException) {
            // 卡片中途移开或通信中断：立即停止后续 APDU，保留已读取的数据返回
        }

        val isChinaIssued = issuerCountryCode == "0156" || appCurrencyCode == "0156"
        val cardName = resolveEmvCardName(selectedAid, appLabel, isChinaIssued)

        val extraLines = buildList {
            when {
                isMastercard -> {
                    val labelPrefix = if (isChinaIssued) "万事网联 / 万事达中国 (EMV)" else "万事达卡 (Mastercard EMV)"
                    add("$labelPrefix · AID=$selectedAid")
                }
                isVisa -> {
                    val labelPrefix = if (isChinaIssued) "Visa 芯片卡 (中国发行 · EMV)" else "Visa 非接触芯片卡 (payWave / EMV)"
                    add("$labelPrefix · AID=$selectedAid")
                }
                else -> {
                    add("银联 PBOC 3.0 芯片卡 · AID=$selectedAid")
                }
            }
            if (ppseAids.size > 1) {
                add("多应用卡 (PPSE 共 ${ppseAids.size} 个 AID): ${ppseAids.joinToString(", ")}")
            }
            if (appLabel != null) add("应用标签: $appLabel")
            if (issuerCountryCode != null) {
                add("发卡地区代码 (5F28): ${describeIsoCountry(issuerCountryCode!!)}")
            }
            if (appCurrencyCode != null) {
                add("应用币种 (9F42): ${describeIsoCurrency(appCurrencyCode!!)}")
            }
            if (atcCount != null) add("芯片交易计数 (ATC): $atcCount 次")
            if (ecLimitCents != null) add("电子现金上限: ${HexUtils.formatCurrencyYuan(ecLimitCents)}")
            if (ecSingleLimitCents != null) add("电子现金单笔限额: ${HexUtils.formatCurrencyYuan(ecSingleLimitCents)}")
            when {
                isMastercard -> add("提示：万事网联/万事达卡采用联机授权，NFC 仅本地离线读取芯片公开元数据（卡号、有效期、发卡地区与可选日志），不读取银行账户余额")
                isVisa -> add("提示：Visa 芯片卡采用联机授权，NFC 仅本地离线读取芯片公开元数据（卡号、有效期、发卡地区与可选日志），不读取银行账户余额")
                else -> add("提示：NFC 仅本地离线读取芯片卡号与脱机电子现金余额（非主账户银行余额），APDU 原始磁道日志已自动脱敏")
            }
        }

        return Iso7816Result(
            cardName = cardName,
            isTransit = false,
            isEmvPaymentCard = true,
            cardNumber = cardNumber,
            balanceCents = ecBalanceCents,
            issueDate = issueDate,
            expiryDate = expiryDate,
            transactions = transactions,
            apduLogs = logs,
            extraChipInfo = extraLines.joinToString("\n")
        )
    }

    fun resolveEmvCardName(
        aid: String,
        appLabel: String?,
        isMastercardChina: Boolean = false
    ): String {
        val upperAid = aid.uppercase(Locale.US)
        if (upperAid.startsWith(MASTERCARD_RID)) {
            val base = if (isMastercardChina) {
                when {
                    upperAid == "A0000000043060" || appLabel?.contains("DEBIT", ignoreCase = true) == true ->
                        "万事网联 借记卡 (Mastercard CN)"
                    appLabel?.contains("CREDIT", ignoreCase = true) == true ->
                        "万事网联 贷记卡 (Mastercard CN)"
                    else -> "万事网联 万事达卡 (Mastercard CN)"
                }
            } else {
                KNOWN_MASTERCARD_AIDS[upperAid] ?: "万事达卡 (Mastercard EMV)"
            }
            return if (!appLabel.isNullOrBlank() &&
                !appLabel.equals("MASTERCARD", ignoreCase = true) &&
                !appLabel.equals("Mastercard Debit", ignoreCase = true) &&
                !appLabel.equals("Mastercard Credit", ignoreCase = true)
            ) {
                "$base · $appLabel"
            } else {
                base
            }
        }

        if (isVisaAid(upperAid)) {
            val base = when {
                upperAid != "A0000000031010" -> KNOWN_VISA_AIDS[upperAid] ?: "Visa 芯片卡 (EMV)"
                appLabel?.contains("DEBIT", ignoreCase = true) == true -> "Visa 借记卡"
                appLabel?.contains("CREDIT", ignoreCase = true) == true -> "Visa 信用卡"
                else -> KNOWN_VISA_AIDS[upperAid] ?: "Visa 芯片卡 (EMV)"
            }
            return if (!appLabel.isNullOrBlank() &&
                !appLabel.equals("VISA", ignoreCase = true) &&
                !appLabel.equals("VISA DEBIT", ignoreCase = true) &&
                !appLabel.equals("VISA CREDIT", ignoreCase = true)
            ) {
                "$base · $appLabel"
            } else {
                base
            }
        }

        val base = KNOWN_UNIONPAY_AIDS[upperAid] ?: "中国银联 芯片卡 (PBOC)"
        return if (!appLabel.isNullOrBlank() &&
            !appLabel.equals("PBOC DEBIT", ignoreCase = true) &&
            !appLabel.equals("PBOC CREDIT", ignoreCase = true)
        ) {
            "$base · $appLabel"
        } else {
            base
        }
    }

    private fun describeIsoCountry(code: String): String = when (code) {
        "0156" -> "中国 (0156)"
        "0840" -> "美国 (0840)"
        "0344" -> "中国香港 (0344)"
        "0446" -> "中国澳门 (0446)"
        "0158" -> "中国台湾 (0158)"
        "0826" -> "英国 (0826)"
        "0392" -> "日本 (0392)"
        "0702" -> "新加坡 (0702)"
        else -> code
    }

    private fun describeIsoCurrency(code: String): String = when (code) {
        "0156" -> "人民币 CNY (0156)"
        "0840" -> "美元 USD (0840)"
        "0978" -> "欧元 EUR (0978)"
        "0344" -> "港币 HKD (0344)"
        "0826" -> "英镑 GBP (0826)"
        "0392" -> "日元 JPY (0392)"
        "0702" -> "新加坡元 SGD (0702)"
        else -> code
    }

    internal data class ExtractedCardInfo(
        val cardNumber: String?,
        val issueDate: String?,
        val expiryDate: String?,
        val issuerCountryCode: String?,
        val appCurrencyCode: String?
    )

    internal fun extractCardInfoFromNodes(nodes: List<BerTlvNode>): ExtractedCardInfo? {
        var panRaw: String? = null
        var expiry: String? = null
        var issue: String? = null
        var country: String? = null
        var currency: String? = null

        BerTlvCodec.findFirstTagValue(nodes, "5A")?.let { panBytes ->
            panRaw = HexUtils.toHex(panBytes).trimEnd('F', 'f')
        }

        val track2Bytes = BerTlvCodec.findFirstTagValue(nodes, "57")
            ?: BerTlvCodec.findFirstTagValue(nodes, "9F6B")
        track2Bytes?.let { track2 ->
            val trackHex = HexUtils.toHex(track2).uppercase(Locale.US)
            val sepIdx = trackHex.indexOf('D')
            if (sepIdx > 0) {
                if (panRaw == null) {
                    panRaw = trackHex.substring(0, sepIdx)
                }
                if (expiry == null && sepIdx + 5 <= trackHex.length) {
                    val yymm = trackHex.substring(sepIdx + 1, sepIdx + 5)
                    expiry = formatEmvYyMm(yymm)
                }
            }
        }

        BerTlvCodec.findFirstTagValue(nodes, "5F24")?.let { expBytes ->
            val hex = HexUtils.toHex(expBytes)
            expiry = formatEmvYyMmDd(hex) ?: expiry
        }

        BerTlvCodec.findFirstTagValue(nodes, "5F25")?.let { effBytes ->
            val hex = HexUtils.toHex(effBytes)
            issue = formatEmvYyMmDd(hex)
        }

        BerTlvCodec.findFirstTagValue(nodes, "5F28")?.let { countryBytes ->
            country = HexUtils.toHex(countryBytes).uppercase(Locale.US)
        }

        BerTlvCodec.findFirstTagValue(nodes, "9F42")?.let { currencyBytes ->
            currency = HexUtils.toHex(currencyBytes).uppercase(Locale.US)
        }

        val formattedPan = panRaw?.let { formatPan(it) }
        if (formattedPan == null && expiry == null && issue == null && country == null && currency == null) return null
        return ExtractedCardInfo(
            cardNumber = formattedPan,
            issueDate = issue,
            expiryDate = expiry,
            issuerCountryCode = country,
            appCurrencyCode = currency
        )
    }

    /**
     * 格式化完整银行卡主账号 (PAN)，按每 4 位空格分组便于阅读。
     */
    fun formatPan(rawPanDigits: String): String? {
        val digits = rawPanDigits.filter { it.isDigit() }
        if (digits.length < 12 || digits.length > 19) return null
        return digits.chunked(4).joinToString(" ")
    }

    /**
     * 对银行卡主账号 (PAN) 进行脱敏处理，仅保留前 6 位发卡行 BIN 与后 4 位尾号。
     */
    fun maskPan(rawPanDigits: String): String? {
        val digits = rawPanDigits.filter { it.isDigit() }
        if (digits.length < 12 || digits.length > 19) return null
        val bin = digits.take(6)
        val last4 = digits.takeLast(4)
        val maskedMid = "*".repeat((digits.length - 10).coerceAtLeast(4))
        val full = bin + maskedMid + last4
        return full.chunked(4).joinToString(" ")
    }

    fun buildGpoCommandHex(
        pdolBytes: ByteArray?,
        ttqOverride: ByteArray? = null
    ): String {
        val pdolPayload = ByteArrayOutputStream()
        if (pdolBytes != null && pdolBytes.isNotEmpty()) {
            val entries = BerTlvCodec.parseDol(pdolBytes)
            val now = Calendar.getInstance()
            val yy = now.get(Calendar.YEAR) % 100
            val mm = now.get(Calendar.MONTH) + 1
            val dd = now.get(Calendar.DAY_OF_MONTH)
            val todayBcd = HexUtils.fromHex(String.format(Locale.US, "%02d%02d%02d", yy, mm, dd))
                ?: byteArrayOf(0x26, 0x01, 0x01)

            for ((tag, requestedLen) in entries) {
                val remaining = MAX_SHORT_APDU_PDOL_BYTES - pdolPayload.size()
                if (remaining <= 0) break
                val safeLen = requestedLen.coerceIn(0, remaining)
                if (safeLen == 0) continue

                val value = when (tag) {
                    "9F66" -> ttqOverride ?: byteArrayOf(0x26, 0x00, 0x00, 0x00) // TTQ (qPBOC / qVSDC)
                    "9F02" -> byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x01) // Amount
                    "9F03" -> byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00) // Other amount
                    "9F1A" -> byteArrayOf(0x01, 0x56) // Country code
                    "5F2A" -> byteArrayOf(0x01, 0x56) // Currency code
                    "9A" -> todayBcd // Transaction date
                    "9C" -> byteArrayOf(0x00) // Purchase
                    "9F37" -> byteArrayOf(0x12, 0x34, 0x56, 0x78) // Unpredictable number
                    "9F35" -> byteArrayOf(0x22) // Terminal type
                    "9F33" -> byteArrayOf(0xE0.toByte(), 0xF8.toByte(), 0xC8.toByte()) // Terminal capabilities
                    else -> ByteArray(safeLen)
                }
                pdolPayload.write(fitLength(value, safeLen))
            }
        }

        val dataBytes = pdolPayload.toByteArray()
        val lenBytes = BerTlvCodec.encodeBerLength(dataBytes.size)
        val tlv83 = ByteArray(1 + lenBytes.size + dataBytes.size)
        tlv83[0] = 0x83.toByte()
        System.arraycopy(lenBytes, 0, tlv83, 1, lenBytes.size)
        System.arraycopy(dataBytes, 0, tlv83, 1 + lenBytes.size, dataBytes.size)

        val apdu = ByteArrayOutputStream()
        apdu.write(0x80)
        apdu.write(0xA8)
        apdu.write(0x00)
        apdu.write(0x00)
        apdu.write(tlv83.size and 0xFF)
        apdu.write(tlv83)
        apdu.write(0x00)
        return HexUtils.toHex(apdu.toByteArray())
    }

    private fun fitLength(src: ByteArray, targetLen: Int): ByteArray {
        if (targetLen <= 0) return ByteArray(0)
        if (src.size == targetLen) return src
        val dst = ByteArray(targetLen)
        if (src.size > targetLen) {
            System.arraycopy(src, 0, dst, 0, targetLen)
        } else {
            System.arraycopy(src, 0, dst, targetLen - src.size, src.size)
        }
        return dst
    }

    private fun buildRecordTargets(aflBytes: ByteArray?): List<Pair<Int, Int>> {
        val targets = mutableListOf<Pair<Int, Int>>()
        if (aflBytes != null && aflBytes.size >= 4) {
            var i = 0
            while (i + 3 < aflBytes.size && targets.size < 12) {
                val sfi = (aflBytes[i].toInt() and 0xFF) ushr 3
                val firstRec = aflBytes[i + 1].toInt() and 0xFF
                val lastRec = aflBytes[i + 2].toInt() and 0xFF
                if (sfi in 1..30 && firstRec >= 1 && lastRec >= firstRec) {
                    for (rec in firstRec..lastRec) {
                        if (targets.size >= 12) break
                        targets.add(sfi to rec)
                    }
                }
                i += 4
            }
        }
        if (targets.isEmpty()) {
            // 常规 PBOC / EMV 应用记录位于 SFI 1..2 的第 1~2 条记录
            targets.add(1 to 1)
            targets.add(1 to 2)
            targets.add(2 to 1)
            targets.add(2 to 2)
        }
        return targets
    }

    private fun queryBcdAmountTag(
        transceive: (label: String, apduHex: String, redactSensitive: Boolean) -> ByteArray?,
        tagHex: String,
        label: String
    ): Long? {
        val resp = transceive(label, "80CA${tagHex}00", false) ?: return null
        if (!isSwOk(resp) || resp.size <= 2) return null
        val nodes = BerTlvCodec.parseBerTlv(resp.copyOfRange(0, resp.size - 2))
        val value = BerTlvCodec.findFirstTagValue(nodes, tagHex) ?: return null
        return parseBcdAmountCents(value)
    }

    private fun queryUnsignedIntTag(
        transceive: (label: String, apduHex: String, redactSensitive: Boolean) -> ByteArray?,
        tagHex: String,
        label: String
    ): Long? {
        val resp = transceive(label, "80CA${tagHex}00", false) ?: return null
        if (!isSwOk(resp) || resp.size <= 2) return null
        val nodes = BerTlvCodec.parseBerTlv(resp.copyOfRange(0, resp.size - 2))
        val value = BerTlvCodec.findFirstTagValue(nodes, tagHex) ?: return null
        return HexUtils.toUnsignedInt(value, 0, value.size.coerceAtMost(8))
    }

    fun parseBcdAmountCents(bcdBytes: ByteArray): Long? {
        val hex = HexUtils.toHex(bcdBytes)
        if (hex.isEmpty() || !hex.all { it.isDigit() }) return null
        return hex.toLongOrNull()
    }

    fun parsePbocLogRecord(
        seq: Int,
        recordBytes: ByteArray,
        logFormatDol: ByteArray?
    ): ParsedTransaction? {
        if (recordBytes.isEmpty() || recordBytes.all { it.toInt() == 0 }) return null

        val fields = linkedMapOf<String, ByteArray>()
        if (logFormatDol != null && logFormatDol.isNotEmpty()) {
            val dolEntries = BerTlvCodec.parseDol(logFormatDol)
            var offset = 0
            for ((tag, len) in dolEntries) {
                if (offset + len > recordBytes.size) break
                fields[tag] = recordBytes.copyOfRange(offset, offset + len)
                offset += len
            }
        }

        // 标准 PBOC 45 字节日志兜底结构：
        // 9A(3B) 9F21(3B) 9F02(6B) 9F03(6B) 9F1A(2B) 5F2A(2B) 9F4E(20B) 9C(1B) 9F36(2B)
        if (fields.isEmpty() && recordBytes.size >= 45) {
            fields["9A"] = recordBytes.copyOfRange(0, 3)
            fields["9F21"] = recordBytes.copyOfRange(3, 6)
            fields["9F02"] = recordBytes.copyOfRange(6, 12)
            fields["5F2A"] = recordBytes.copyOfRange(20, 22)
            fields["9F4E"] = recordBytes.copyOfRange(22, 42)
            fields["9C"] = recordBytes.copyOfRange(42, 43)
            fields["9F36"] = recordBytes.copyOfRange(43, 45)
        }

        val amountBytes = fields["9F02"] ?: return null
        val amountCents = parseBcdAmountCents(amountBytes) ?: return null

        val dateStr = fields["9A"]?.let { formatEmvYyMmDd(HexUtils.toHex(it)) } ?: "未知日期"
        val timeHex = fields["9F21"]?.let { HexUtils.toHex(it) }
        val timeStr = if (timeHex != null && timeHex.length == 6 && timeHex.all { it.isDigit() }) {
            "${timeHex.substring(0, 2)}:${timeHex.substring(2, 4)}:${timeHex.substring(4, 6)}"
        } else {
            ""
        }

        val txTypeByte = fields["9C"]?.firstOrNull()?.let { it.toInt() and 0xFF } ?: 0x00
        val isCredit = txTypeByte == 0x20 || txTypeByte == 0x60 || txTypeByte == 0x63
        val typeLabel = when (txTypeByte) {
            0x00 -> "消费 / 闪付"
            0x01 -> "取现"
            0x09 -> "消费返现"
            0x20 -> "退货 / 退款"
            0x60, 0x63 -> "电子现金圈存"
            else -> String.format(Locale.US, "EMV 交易 (0x%02X)", txTypeByte)
        }

        val merchantName = fields["9F4E"]?.let { decodeMerchantName(it) }?.takeIf { it.isNotBlank() }
        val atcStr = fields["9F36"]?.let { "ATC#${HexUtils.toUnsignedInt(it, 0, it.size)}" }
        val terminalText = listOfNotNull(merchantName, atcStr).joinToString(" · ").ifBlank { "EMV" }

        return ParsedTransaction(
            sequenceNo = seq,
            typeLabel = typeLabel,
            amountCents = amountCents,
            isCredit = isCredit,
            timestampText = listOf(dateStr, timeStr).filter { it.isNotBlank() }.joinToString(" "),
            terminalId = terminalText
        )
    }

    private fun formatEmvYyMmDd(hex6: String): String? {
        if (hex6.length < 6 || !hex6.take(6).all { it.isDigit() }) return null
        val yy = hex6.substring(0, 2)
        val mm = hex6.substring(2, 4).toIntOrNull() ?: return null
        val dd = hex6.substring(4, 6).toIntOrNull() ?: return null
        if (mm !in 1..12 || dd !in 1..31) return null
        return String.format(Locale.US, "20%s-%02d-%02d", yy, mm, dd)
    }

    private fun formatEmvYyMm(hex4: String): String? {
        if (hex4.length < 4 || !hex4.take(4).all { it.isDigit() }) return null
        val yy = hex4.substring(0, 2)
        val mm = hex4.substring(2, 4).toIntOrNull() ?: return null
        if (mm !in 1..12) return null
        return String.format(Locale.US, "20%s-%02d", yy, mm)
    }

    private fun decodeMerchantName(bytes: ByteArray): String {
        val trimmed = bytes.dropLastWhile { it.toInt() == 0 || it.toInt() == 0x20 }.toByteArray()
        if (trimmed.isEmpty()) return ""
        return try {
            val gbk = Charset.forName("GBK")
            String(trimmed, gbk).trim().replace(CONTROL_CHARS_REGEX, "")
        } catch (_: Exception) {
            decodeSafeText(trimmed)
        }
    }

    private fun decodeSafeText(bytes: ByteArray): String {
        val trimmed = bytes.dropLastWhile { it.toInt() == 0 || it.toInt() == 0x20 }.toByteArray()
        if (trimmed.isEmpty()) return ""
        return String(trimmed, StandardCharsets.UTF_8).trim().replace(CONTROL_CHARS_REGEX, "")
    }

    private fun isSwOk(resp: ByteArray): Boolean {
        return resp.size >= 2 &&
            (resp[resp.size - 2].toInt() and 0xFF) == 0x90 &&
            (resp[resp.size - 1].toInt() and 0xFF) == 0x00
    }
}
