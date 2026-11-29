package com.example.nfc

import android.nfc.tech.IsoDep
import java.io.IOException
import java.util.Locale

data class ApduLogEntry(
    val label: String,
    val commandHex: String,
    val responseHex: String,
    val swHex: String,
    val isSuccess: Boolean
)

data class ParsedTransaction(
    val sequenceNo: Int,
    val typeLabel: String,
    val amountCents: Long,
    val isCredit: Boolean,
    val timestampText: String,
    val terminalId: String
)

data class Iso7816Result(
    val cardName: String,
    val isTransit: Boolean,
    val isEmvPaymentCard: Boolean = false,
    val cardNumber: String?,
    val balanceCents: Long?,
    val issueDate: String?,
    val expiryDate: String?,
    val transactions: List<ParsedTransaction>,
    val apduLogs: List<ApduLogEntry>,
    val extraChipInfo: String? = null
)

data class ApduPreset(
    val name: String,
    val description: String,
    val commandHex: String
)

object Iso7816Parser {

    private data class TransitAidProfile(
        val name: String,
        val selectApduHex: String,
        val infoFileSfi: Int = 0x15,
        val logFileSfi: Int = 0x18
    )

    private val TRANSIT_PROFILES = listOf(
        TransitAidProfile(
            name = "交通联合一卡通 (T-Union)",
            selectApduHex = "00A4040008A000000632010105"
        ),
        TransitAidProfile(
            name = "深圳通 (Shenzhen Tong)",
            selectApduHex = "00A404000E535A542E57414C4C45542E454E56"
        ),
        TransitAidProfile(
            name = "羊城通 / 岭南通",
            selectApduHex = "00A40400085041592E41505059"
        ),
        TransitAidProfile(
            name = "武汉通 (Wuhan Tong)",
            selectApduHex = "00A404000A4150312E5748432E434E"
        ),
        TransitAidProfile(
            name = "城市公共交通卡 (PBOC 电子钱包)",
            selectApduHex = "00A4040009A00000000386980701"
        ),
        TransitAidProfile(
            name = "北京市政交通一卡通",
            selectApduHex = "00A40000021001"
        ),
        TransitAidProfile(
            name = "上海公共交通卡",
            selectApduHex = "00A40000023F01"
        )
    )

    val APDU_PRESETS = listOf(
        ApduPreset("SELECT PPSE", "选择非接触支付/应用目录 (2PAY.SYS.DDF01)", EmvCardParser.PPSE_SELECT_APDU),
        ApduPreset("SELECT 银联借记卡", "选择中国银联 PBOC 借记应用", "00A4040008A00000033301010100"),
        ApduPreset("SELECT 银联贷记卡", "选择中国银联 PBOC 贷记应用", "00A4040008A00000033301010200"),
        ApduPreset("SELECT 万事网联/万事达", "选择万事达卡 / 万事网联 EMV 应用", "00A4040007A000000004101000"),
        ApduPreset("SELECT Visa 卡", "选择 Visa 非接触 EMV 应用 (payWave)", "00A4040007A000000003101000"),
        ApduPreset("GET 电子现金余额", "读取 PBOC 芯片电子现金余额 (9F79)", "80CA9F7900"),
        ApduPreset("GET 交易计数 ATC", "读取 PBOC 应用交易计数器 (9F36)", "80CA9F3600"),
        ApduPreset("SELECT 交通联合", "选择全国交通一卡通应用 (T-Union)", "00A4040008A000000632010105"),
        ApduPreset("SELECT 深圳通", "选择深圳通电子钱包目录", "00A404000E535A542E57414C4C45542E454E56"),
        ApduPreset("SELECT 北京一卡通", "选择 DF 1001 电子钱包目录", "00A40000021001"),
        ApduPreset("GET BALANCE", "读取交通卡电子钱包余额 (ED/EP)", "805C000204"),
        ApduPreset("READ FILE 0015", "读取交通卡公共基本信息 (卡号/有效期)", "00B0950000"),
        ApduPreset("READ LOG #1", "读取 0018 交易明细第 1 条记录", "00B201C400"),
        ApduPreset("SELECT MF", "选择主文件 3F00", "00A40000023F00")
    )

    fun readIsoDep(isoDep: IsoDep): Iso7816Result {
        val logs = mutableListOf<ApduLogEntry>()
        var detectedName = "ISO 7816-4 智能卡"
        var isTransit = false
        var cardNumber: String? = null
        var balanceCents: Long? = null
        var issueDate: String? = null
        var expiryDate: String? = null
        val transactions = mutableListOf<ParsedTransaction>()

        try {
            if (!isoDep.isConnected) {
                isoDep.connect()
            }
            isoDep.timeout = 4000

            // 0. 优先探测 PPSE，若是中国银联 PBOC 3.0 或万事网联/万事达卡直接走 EMV 解析流程
            val ppseResp = transceiveLogged(
                isoDep,
                "SELECT PPSE (2PAY.SYS.DDF01)",
                EmvCardParser.PPSE_SELECT_APDU,
                logs
            )
            var ppseHasNonTargetAidsOnly = false
            if (ppseResp != null && isSwOk(ppseResp) && ppseResp.size > 2) {
                val ppseBody = ppseResp.copyOfRange(0, ppseResp.size - 2)
                val allPpseAids = EmvCardParser.extractAllAidsFromPpse(ppseBody)
                val supportedEmvAids = EmvCardParser.extractSupportedEmvAidsFromPpse(ppseBody)
                if (supportedEmvAids.isNotEmpty()) {
                    val emvResult = EmvCardParser.tryReadEmvCard(ppseResp, logs) { label, cmd, redact ->
                        transceiveLogged(isoDep, label, cmd, logs, redact)
                    }
                    if (emvResult != null) {
                        return emvResult
                    }
                } else if (allPpseAids.isNotEmpty()) {
                    // PPSE 已明确返回应用列表且无银联/万事达 AID，后续跳过 9 次兜底探测以缩短刷卡耗时
                    ppseHasNonTargetAidsOnly = true
                }
            }

            // 1. Probe known transit AIDs/DFs
            var matchedProfile: TransitAidProfile? = null
            var mfSelectedForDf = false
            for (profile in TRANSIT_PROFILES) {
                val isDfSelect = profile.selectApduHex.startsWith("00A40000", ignoreCase = true)
                if (isDfSelect && !mfSelectedForDf) {
                    // 严格型卡片在尝试多个 AID 失败后需先回到主目录 3F00 再选 DF
                    transceiveLogged(isoDep, "SELECT MF (3F00)", "00A40000023F00", logs)
                    mfSelectedForDf = true
                }
                val resp = transceiveLogged(isoDep, "SELECT ${profile.name}", profile.selectApduHex, logs)
                if (resp != null && isSwOk(resp)) {
                    matchedProfile = profile
                    detectedName = profile.name
                    isTransit = true
                    break
                }
            }

            // 2. 未匹配交通卡时，仅在 PPSE 未返回有效其他 AID 列表时尝试直连银联/万事达 AID 兜底
            if (matchedProfile == null) {
                if (!ppseHasNonTargetAidsOnly) {
                    val emvFallback = EmvCardParser.tryReadEmvCard(null, logs) { label, cmd, redact ->
                        transceiveLogged(isoDep, label, cmd, logs, redact)
                    }
                    if (emvFallback != null) {
                        return emvFallback
                    }
                }

                if (ppseResp != null && isSwOk(ppseResp)) {
                    detectedName = "ISO-DEP 智能芯片卡 (PPSE)"
                } else {
                    val mfResp = transceiveLogged(isoDep, "SELECT MF (3F00)", "00A40000023F00", logs)
                    if (mfResp != null && isSwOk(mfResp)) {
                        detectedName = "ISO 7816-4 CPU 智能卡"
                    }
                }
            }

            // 3. Read public info file 0015 (SFI 0x15 -> P1 = 0x80 | 0x15 = 0x95)
            val infoResp = transceiveLogged(isoDep, "READ BINARY 0015 (卡面信息)", "00B0950000", logs)
            if (infoResp != null && isSwOk(infoResp) && infoResp.size >= 26) {
                val data = infoResp.copyOfRange(0, infoResp.size - 2)
                // Standard China PBOC transit 0015 structure:
                // Bytes 12..19 (8 bytes BCD) or 10..19 (10 bytes BCD) often carry card serial number
                if (data.size >= 20) {
                    val candidate = HexUtils.toHex(data.copyOfRange(10, 20)).trimStart('0')
                    if (candidate.length in 8..20 && candidate.all { it.isDigit() }) {
                        cardNumber = candidate
                    }
                }
                if (data.size >= 28) {
                    val issueRaw = HexUtils.toHex(data.copyOfRange(20, 24))
                    val expiryRaw = HexUtils.toHex(data.copyOfRange(24, 28))
                    if (isPlausibleBcdDate(issueRaw)) {
                        issueDate = formatBcdDate(issueRaw)
                    }
                    if (isPlausibleBcdDate(expiryRaw)) {
                        expiryDate = formatBcdDate(expiryRaw)
                    }
                }
            }

            // 4. Read balance (EP = 0x02, fallback ED = 0x01)
            val epBalanceResp = transceiveLogged(isoDep, "GET BALANCE (电子钱包 EP)", "805C000204", logs)
            val balanceResp = if (epBalanceResp != null && isSwOk(epBalanceResp) && epBalanceResp.size >= 6) {
                epBalanceResp
            } else {
                transceiveLogged(isoDep, "GET BALANCE (电子存折 ED)", "805C000104", logs)
            }
            if (balanceResp != null && isSwOk(balanceResp) && balanceResp.size >= 6) {
                balanceCents = HexUtils.toUnsignedInt(balanceResp, 0, 4)
                isTransit = true
            }

            // 5. Read transaction records from SFI 0x18 (P2 = (0x18 shl 3) | 0x04 = 0xC4)
            if (isTransit) {
                for (rec in 1..10) {
                    val recHex = String.format(Locale.US, "00B2%02XC400", rec)
                    val recResp = transceiveLogged(isoDep, "READ RECORD 0018 #$rec", recHex, logs)
                    if (recResp == null || !isSwOk(recResp) || recResp.size < 25) {
                        break
                    }
                    val parsed = parsePbocTransactionRecord(rec, recResp.copyOfRange(0, recResp.size - 2))
                    if (parsed != null) {
                        transactions.add(parsed)
                    }
                }
            }
        } catch (_: IOException) {
            // Card moved away or communication error; return whatever we collected cleanly
        } catch (_: SecurityException) {
            // Tag expired
        } finally {
            try {
                if (isoDep.isConnected) isoDep.close()
            } catch (_: IOException) {
            }
        }

        return Iso7816Result(
            cardName = detectedName,
            isTransit = isTransit,
            cardNumber = cardNumber,
            balanceCents = balanceCents,
            issueDate = issueDate,
            expiryDate = expiryDate,
            transactions = transactions,
            apduLogs = logs
        )
    }

    fun executeCustomCommands(isoDep: IsoDep, hexCommands: List<String>): List<ApduLogEntry> {
        val logs = mutableListOf<ApduLogEntry>()
        try {
            if (!isoDep.isConnected) isoDep.connect()
            isoDep.timeout = 4000
            hexCommands.forEachIndexed { idx, hex ->
                transceiveLogged(isoDep, "CMD #${idx + 1}", hex, logs)
            }
        } catch (e: IOException) {
            if (logs.lastOrNull()?.swHex != "IOER") {
                logs.add(
                    ApduLogEntry(
                        label = "通信中断",
                        commandHex = "",
                        responseHex = e.message ?: "连接失败",
                        swHex = "IOER",
                        isSuccess = false
                    )
                )
            }
        } catch (e: Exception) {
            logs.add(
                ApduLogEntry(
                    label = "通信中断",
                    commandHex = "",
                    responseHex = e.message ?: "连接失败",
                    swHex = "ERR",
                    isSuccess = false
                )
            )
        } finally {
            try {
                if (isoDep.isConnected) isoDep.close()
            } catch (_: IOException) {
            }
        }
        return logs
    }

    private fun transceiveLogged(
        isoDep: IsoDep,
        label: String,
        commandHex: String,
        logs: MutableList<ApduLogEntry>,
        redactSensitiveTlv: Boolean = false
    ): ByteArray? {
        val cmdBytes = HexUtils.fromHex(commandHex) ?: return null
        if (!isoDep.isConnected) {
            throw IOException("卡片连接已断开")
        }
        return try {
            var actualCmd = cmdBytes
            var resp = isoDep.transceive(actualCmd)

            // ISO 7816-4: 6C XX 表示 Le 长度不匹配，用卡片返回的精确长度 XX 重发一次
            if (resp.size >= 2 && (resp[resp.size - 2].toInt() and 0xFF) == 0x6C && actualCmd.size >= 5) {
                val exactLe = resp[resp.size - 1]
                val retryCmd = actualCmd.copyOf()
                retryCmd[retryCmd.lastIndex] = exactLe
                actualCmd = retryCmd
                resp = isoDep.transceive(actualCmd)
            }

            // ISO 7816-4: 61 XX 表示仍有 XX 字节待读取，自动串联 GET RESPONSE (00 C0 00 00 XX)
            if (resp.size >= 2 && (resp[resp.size - 2].toInt() and 0xFF) == 0x61) {
                val combined = java.io.ByteArrayOutputStream()
                var currentResp = resp
                var guard = 0
                while (currentResp.size >= 2 &&
                    (currentResp[currentResp.size - 2].toInt() and 0xFF) == 0x61 &&
                    guard < 8
                ) {
                    if (currentResp.size > 2) {
                        combined.write(currentResp, 0, currentResp.size - 2)
                    }
                    val remaining = currentResp[currentResp.size - 1]
                    currentResp = isoDep.transceive(
                        byteArrayOf(0x00, 0xC0.toByte(), 0x00, 0x00, remaining)
                    )
                    guard++
                }
                if (currentResp.size > 2) {
                    combined.write(currentResp, 0, currentResp.size - 2)
                }
                if (currentResp.size >= 2) {
                    combined.write(currentResp, currentResp.size - 2, 2)
                }
                resp = combined.toByteArray()
            }

            val swHex = if (resp.size >= 2) {
                HexUtils.toHex(resp.copyOfRange(resp.size - 2, resp.size))
            } else {
                "----"
            }
            val dataHex = if (resp.size > 2) {
                val body = resp.copyOfRange(0, resp.size - 2)
                if (redactSensitiveTlv) {
                    BerTlvCodec.formatRedactedApduResponseHex(body)
                } else {
                    HexUtils.toSpaceHex(body)
                }
            } else {
                "(无数据体)"
            }
            logs.add(
                ApduLogEntry(
                    label = label,
                    commandHex = HexUtils.toSpaceHex(actualCmd),
                    responseHex = dataHex,
                    swHex = swHex,
                    isSuccess = swHex == "9000"
                )
            )
            resp
        } catch (e: IOException) {
            logs.add(
                ApduLogEntry(
                    label = label,
                    commandHex = HexUtils.toSpaceHex(cmdBytes),
                    responseHex = "I/O 错误: ${e.message ?: "卡片移开"}",
                    swHex = "IOER",
                    isSuccess = false
                )
            )
            throw e
        }
    }

    private fun isSwOk(resp: ByteArray): Boolean {
        return resp.size >= 2 &&
            (resp[resp.size - 2].toInt() and 0xFF) == 0x90 &&
            (resp[resp.size - 1].toInt() and 0xFF) == 0x00
    }

    private fun isPlausibleBcdDate(bcd8: String): Boolean {
        if (bcd8.length != 8 || !bcd8.all { it.isDigit() }) return false
        val year = bcd8.substring(0, 4).toIntOrNull() ?: return false
        val month = bcd8.substring(4, 6).toIntOrNull() ?: return false
        val day = bcd8.substring(6, 8).toIntOrNull() ?: return false
        return year in 1995..2099 && month in 1..12 && day in 1..31
    }

    private fun formatBcdDate(bcd8: String): String {
        return "${bcd8.substring(0, 4)}-${bcd8.substring(4, 6)}-${bcd8.substring(6, 8)}"
    }

    private fun parsePbocTransactionRecord(seq: Int, data: ByteArray): ParsedTransaction? {
        if (data.size < 23) return null
        // Check if record is all zeros (unused slot)
        if (data.all { it.toInt() == 0 }) return null

        // Standard PBOC 0018 record layout (23 bytes):
        // [0..1] Transaction sequence counter
        // [2..4] Overdraft limit
        // [5..8] Transaction amount (4 bytes, unsigned big-endian, fen)
        // [9] Transaction type (0x02 = 充值, 0x06/0x09 = 消费)
        // [10..15] Terminal ID (6 bytes)
        // [16..19] Date YYYYMMDD (4 bytes BCD)
        // [20..22] Time HHMMSS (3 bytes BCD)
        val amountCents = HexUtils.toUnsignedInt(data, 5, 4)
        val typeByte = data[9].toInt() and 0xFF
        val isCredit = typeByte == 0x02
        val typeLabel = when (typeByte) {
            0x02 -> "充值"
            0x06 -> "普通消费"
            0x09 -> "复合消费"
            0x01 -> "圈存"
            else -> String.format(Locale.US, "交易 (0x%02X)", typeByte)
        }
        val terminalId = HexUtils.toHex(data.copyOfRange(10, 16))
        val dateHex = HexUtils.toHex(data.copyOfRange(16, 20))
        val timeHex = HexUtils.toHex(data.copyOfRange(20, 23))

        val timestampText = if (isPlausibleBcdDate(dateHex) && timeHex.length == 6 && timeHex.all { it.isDigit() }) {
            "${formatBcdDate(dateHex)} ${timeHex.substring(0, 2)}:${timeHex.substring(2, 4)}:${timeHex.substring(4, 6)}"
        } else {
            "$dateHex $timeHex"
        }

        return ParsedTransaction(
            sequenceNo = seq,
            typeLabel = typeLabel,
            amountCents = amountCents,
            isCredit = isCredit,
            timestampText = timestampText,
            terminalId = terminalId
        )
    }

    fun serializeLogs(logs: List<ApduLogEntry>): String {
        if (logs.isEmpty()) return ""
        return logs.joinToString("\n") { log ->
            val statusMark = if (log.isSuccess) "OK" else "SW:${log.swHex}"
            "[${log.label}] ($statusMark)\n>> ${log.commandHex}\n<< ${log.responseHex} [${log.swHex}]"
        }
    }
}
